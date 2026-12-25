package dev.mercury.launcher.runtime

import dev.mercury.launcher.core.backup.LauncherMigrationImporter
import dev.mercury.launcher.core.backup.MercuryBackupCodec
import dev.mercury.launcher.core.backup.MercuryBackupV1

/**
 * Import/export plumbing for Mercury backup files (@MER-BKP-01). Accepts:
 *  - `.mercury` / `.mbk` — Mercury ZIP or raw JSON archives
 *  - `.nlb` / `.nlt` — Niagara-style line-based backups
 *  - Nova-style JSON payloads
 *
 * Everything runs purely on bytes in memory; no network, no telemetry.
 */
object BackupIo {

    fun decodeBackup(bytes: ByteArray, displayName: String?, nowEpochMs: Long): MercuryBackupV1 {
        val text = runCatching { bytes.toString(Charsets.UTF_8) }.getOrNull()
        val lower = displayName?.lowercase().orEmpty()

        // 1) Mercury zip archive.
        runCatching { MercuryBackupCodec.decodeZip(bytes) }.getOrNull()?.let { return it }

        if (text != null) {
            // 2) Niagara .nlb/.nlt hinted by file name.
            if (lower.endsWith(".nlb") || lower.endsWith(".nlt")) {
                runCatching { LauncherMigrationImporter.importNiagaraNlb(text, nowEpochMs) }
                    .getOrNull()
                    ?.takeIf(::hasMigrationPayload)
                    ?.let { return it }
            }

            // 3) Mercury JSON payload.
            runCatching { MercuryBackupCodec.decodeJson(text) }.getOrNull()?.let { return it }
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

    private fun hasMigrationPayload(backup: MercuryBackupV1): Boolean =
        backup.favorites.isNotEmpty() ||
            backup.folders.isNotEmpty() ||
            backup.hiddenApps.isNotEmpty() ||
            backup.renamedApps.isNotEmpty()

    fun encodeBackup(backup: MercuryBackupV1): ByteArray = MercuryBackupCodec.encodeZip(backup)
}
