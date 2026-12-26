package dev.mercury.launcher.core.backup

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Row of the `App` table inside Niagara's launcher.db. */
data class NlbAppRow(
    val id: Int,
    val packageName: String,
    val className: String?,
    val flags: Int,
)

/** Row of the `Feed` table inside Niagara's launcher.db (feedType is the `id` column). */
data class NlbFeedRow(
    val feedType: Int,
    val itemIndex: Int,
    val itemId: Int,
    val itemType: Int,
)

/**
 * Reader abstraction over Niagara's `launcher.db` SQLite file. Implemented on
 * Android with the framework SQLiteDatabase (which requires a real file); the
 * mapping logic in [LauncherMigrationImporter.importNiagaraDb] stays pure and
 * unit-testable.
 */
interface NlbLauncherDbReader {
    fun readApps(dbBytes: ByteArray): List<NlbAppRow>
    fun readFeed(dbBytes: ByteArray): List<NlbFeedRow>
}

/**
 * Real Niagara `.nlb` container support, reverse-engineered from Niagara
 * Launcher 1.16.x for interoperability with the user's own backup data.
 *
 * Wire format: `"nlb"` magic, one byte IV length, the IV, then the
 * AES-256-CBC/PKCS5 ciphertext of a ZIP archive. The archive carries:
 *  - `backup_info.json` — version/date/launcherVersionCode metadata
 *  - `launcher.db` — SQLite database with the full launcher state
 *  - `preferences.xml` — shared preferences dump
 *  - `fonts/`, `user_wallpapers/` — media assets
 *
 * The key is static inside the launcher binary (backups must restore on any
 * device without a password, so it cannot be device-bound); it is obfuscation,
 * not access control.
 */
object NiagaraNlbContainer {
    private val STATIC_KEY = byteArrayOf(
        0x55, 0xfb.toByte(), 0x6d, 0xd2.toByte(), 0x68, 0x2f, 0x03, 0x07,
        0x5b, 0xfe.toByte(), 0x7c, 0xfa.toByte(), 0xf0.toByte(), 0x9e.toByte(), 0x87.toByte(), 0x03,
        0xa0.toByte(), 0x5e, 0x23, 0x56, 0xae.toByte(), 0x5a, 0x5c, 0x77,
        0x55, 0x84.toByte(), 0x13, 0x65, 0x37, 0x00, 0x36, 0x62,
    )

    fun isNlbContainer(bytes: ByteArray): Boolean =
        bytes.size > 20 && bytes[0] == 'n'.code.toByte() && bytes[1] == 'l'.code.toByte() && bytes[2] == 'b'.code.toByte()

    /** Decrypts the container and returns the inner ZIP bytes. Throws on malformed input. */
    fun decrypt(bytes: ByteArray): ByteArray {
        require(isNlbContainer(bytes)) { "Not an nlb container" }
        val ivLength = bytes[3].toInt() and 0xFF
        require(ivLength in 1..64 && bytes.size > 4 + ivLength + 16) { "Malformed nlb header" }
        val iv = bytes.copyOfRange(4, 4 + ivLength)
        val ciphertext = bytes.copyOfRange(4 + ivLength, bytes.size)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(STATIC_KEY, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(ciphertext)
    }

    /** Extracts all entries of a ZIP archive into memory, capped against zip bombs. */
    fun unzip(zipBytes: ByteArray, maxTotalBytes: Int = 256 * 1024 * 1024): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var total = 0
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) continue
                val data = zis.readBytes()
                total += data.size
                require(total <= maxTotalBytes) { "Zip bomb guard tripped" }
                entries[entry.name] = data
            }
        }
        return entries
    }
}
