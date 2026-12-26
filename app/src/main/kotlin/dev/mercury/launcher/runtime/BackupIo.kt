package dev.mercury.launcher.runtime

import android.annotation.SuppressLint
import android.database.sqlite.SQLiteDatabase
import dev.mercury.launcher.core.backup.LauncherMigrationImporter
import dev.mercury.launcher.core.backup.MercuryBackupCodec
import dev.mercury.launcher.core.backup.MercuryBackup
import dev.mercury.launcher.core.backup.MercuryBackupV1
import dev.mercury.launcher.core.backup.MercuryBackupV2
import dev.mercury.launcher.core.backup.NiagaraNlbContainer
import dev.mercury.launcher.core.backup.NlbAppRow
import dev.mercury.launcher.core.backup.NlbFeedRow
import dev.mercury.launcher.core.backup.NlbLauncherDbReader
import java.io.File

/**
 * Import/export plumbing for Mercury backup files (@MER-BKP-01). Accepts:
 *  - `.mercury` / `.mbk` — Mercury ZIP or raw JSON archives
 *  - `.nlb` — real encrypted Niagara backups (binary container)
 *  - `.nlt` / line-based legacy Niagara-style text backups
 *  - Nova-style JSON payloads
 *
 * Everything runs purely on bytes in memory; no network, no telemetry.
 */
object BackupIo {

    /** Reads rows out of Niagara's launcher.db with the framework SQLite engine. */
    private object AndroidNlbDbReader : NlbLauncherDbReader {
        private fun <T> withDatabase(dbBytes: ByteArray, block: (SQLiteDatabase) -> T): T {
            val tmp = File.createTempFile("nlb", ".db")
            try {
                tmp.writeBytes(dbBytes)
                val db = SQLiteDatabase.openDatabase(tmp.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                try {
                    return block(db)
                } finally {
                    db.close()
                }
            } finally {
                tmp.delete()
            }
        }

        @SuppressLint("Range")
        override fun readApps(dbBytes: ByteArray): List<NlbAppRow> = withDatabase(dbBytes) { db ->
            val rows = mutableListOf<NlbAppRow>()
            db.rawQuery("SELECT id, package_name, class_name, flags FROM App", null).use { c ->
                while (c.moveToNext()) {
                    rows += NlbAppRow(
                        id = c.getInt(0),
                        packageName = c.getString(1) ?: "",
                        className = c.getString(2),
                        flags = c.getInt(3),
                    )
                }
            }
            rows
        }

        override fun readFeed(dbBytes: ByteArray): List<NlbFeedRow> = withDatabase(dbBytes) { db ->
            val rows = mutableListOf<NlbFeedRow>()
            db.rawQuery("SELECT id, item_index, item_id, item_type FROM Feed WHERE type = 0", null).use { c ->
                while (c.moveToNext()) {
                    rows += NlbFeedRow(
                        feedType = c.getInt(0),
                        itemIndex = c.getInt(1),
                        itemId = c.getInt(2),
                        itemType = c.getInt(3),
                    )
                }
            }
            rows
        }
    }

    fun decodeBackup(bytes: ByteArray, displayName: String?, nowEpochMs: Long): MercuryBackup {
        return decodeBackup(bytes, displayName, nowEpochMs, AndroidNlbDbReader)
    }

    /** Test-visible variant with an injectable db reader. */
    fun decodeBackup(
        bytes: ByteArray,
        displayName: String?,
        nowEpochMs: Long,
        nlbDbReader: NlbLauncherDbReader,
    ): MercuryBackup {
        val text = runCatching { bytes.toString(Charsets.UTF_8) }.getOrNull()
        val lower = displayName?.lowercase().orEmpty()

        // 1) Mercury zip archive.
        runCatching { MercuryBackupCodec.decodeZip(bytes) }.getOrNull()?.let { return it }

        // 2) Real encrypted Niagara .nlb binary container.
        if (NiagaraNlbContainer.isNlbContainer(bytes)) {
            runCatching { LauncherMigrationImporter.importNiagaraNlbBinary(bytes, nlbDbReader, nowEpochMs) }
                .getOrNull()
                ?.takeIf(::hasMigrationPayload)
                ?.let { return it }
        }

        if (text != null) {
            // 2) Niagara .nlb/.nlt hinted by file name.
            if (lower.endsWith(".nlb") || lower.endsWith(".nlt")) {
                runCatching { LauncherMigrationImporter.importNiagaraNlb(text, nowEpochMs) }
                    .getOrNull()
                    ?.takeIf(::hasMigrationPayload)
                    ?.let { return it }
            }

            // 3) Mercury JSON payload — same payload gate as the migration formats:
            // a structurally-valid-but-empty foreign JSON document must not decode
            // to an empty backup that applyBackup would use to wipe launcher state.
            // (Mercury's own export writes the ZIP container decoded in step 1,
            // which is not gated, so genuine empty-state Mercury backups still
            // round-trip through the zip path.)
            runCatching { MercuryBackupCodec.decodeJson(text) }.getOrNull()
                ?.takeIf(::hasMigrationPayload)
                ?.let { return it }
            // 4) Nova JSON payload — same payload gate as .nlb, so arbitrary JSON
            // can't wipe favorites/folders via an empty decode.
            runCatching { LauncherMigrationImporter.importNovaJson(text, nowEpochMs) }
                .getOrNull()
                ?.takeIf(::hasMigrationPayload)
                ?.let { return it }
            // 5) Line-based Niagara format regardless of extension — only when the
            // payload actually carries nlb markers, so arbitrary text files can't
            // wipe favorites/folders via an empty decode.
            if (text.contains("favorite=") || text.contains("hidden=") || text.contains("rename=")) {
                runCatching { LauncherMigrationImporter.importNiagaraNlb(text, nowEpochMs) }
                    .getOrNull()
                    ?.takeIf(::hasMigrationPayload)
                    ?.let { return it }
            }
        }

        throw IllegalArgumentException("Unrecognized backup file format")
    }

    private fun hasMigrationPayload(backup: MercuryBackup): Boolean = when (backup) {
        is MercuryBackupV1 -> backup.favorites.isNotEmpty() ||
            backup.folders.isNotEmpty() ||
            backup.hiddenApps.isNotEmpty() ||
            backup.renamedApps.isNotEmpty()
        is MercuryBackupV2 -> backup.favorites.isNotEmpty() ||
            backup.folders.isNotEmpty() ||
            backup.hiddenApps.isNotEmpty() ||
            backup.renamedApps.isNotEmpty() ||
            backup.widgetSlots.isNotEmpty() ||
            backup.profiles.isNotEmpty() ||
            backup.searchBangs.isNotEmpty() ||
            backup.iconPack.activePackPackage != null ||
            backup.iconPack.perAppOverrides.isNotEmpty()
    }

    fun encodeBackup(backup: MercuryBackupV2): ByteArray = MercuryBackupCodec.encodeZip(backup)
}
