package dev.mercury.launcher.core.backup

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.assertions.throwables.shouldThrow
import org.junit.jupiter.api.Test

/**
 * Tests the real `.nlb` binary container pipeline against a fixture generated
 * with the genuine wire format: `"nlb"` + ivLen + iv + AES-256-CBC(zip) with
 * Niagara's static key, wrapping a SQLite launcher.db. The fixture mirrors a
 * subset of a real export (favorites WhatsApp/TikTok/Chrome, one hidden app).
 */
class NiagaraNlbImportTest {

    private fun fixtureBytes(): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/sample.nlb")) { "sample.nlb missing" }.readBytes()

    @Test
    fun `decrypts container and unzips launcher db`() {
        val bytes = fixtureBytes()
        NiagaraNlbContainer.isNlbContainer(bytes) shouldBe true
        val zipBytes = NiagaraNlbContainer.decrypt(bytes)
        // ZIP local file header magic
        zipBytes[0] shouldBe 'P'.code.toByte()
        zipBytes[1] shouldBe 'K'.code.toByte()
        val entries = NiagaraNlbContainer.unzip(zipBytes)
        entries.keys shouldBe setOf("backup_info.json", "launcher.db", "preferences.xml")
        // launcher.db is a real SQLite file
        val dbBytes = entries.getValue("launcher.db")
        String(dbBytes.copyOfRange(0, 16)) shouldBe "SQLite format 3\u0000"
    }

    @Test
    fun `rejects malformed containers`() {
        NiagaraNlbContainer.isNlbContainer("nlb".toByteArray()) shouldBe false
        NiagaraNlbContainer.isNlbContainer(ByteArray(100)) shouldBe false
        shouldThrow<Exception> { NiagaraNlbContainer.decrypt(ByteArray(100) { 1 }) }
        // correct magic but garbage ciphertext must not yield a zip
        val garbage = "nlb".toByteArray() + byteArrayOf(16) + ByteArray(16) + ByteArray(32) { 7 }
        runCatching { NiagaraNlbContainer.decrypt(garbage) }.isFailure shouldBe true
    }

    @Test
    fun `maps favorites in feed order and hidden apps from flags`() {
        val apps = listOf(
            NlbAppRow(133, "com.whatsapp", "com.whatsapp.Main", 0),
            NlbAppRow(135, "com.zhiliaoapp.musically", "com.ss.android.ugc.aweme.splash.SplashActivity", 0),
            NlbAppRow(1, "com.android.chrome", "com.google.android.apps.chrome.Main", 8),
            NlbAppRow(157, "com.slugdisco.pathogenic", "com.slugdisco.pathogenic.MainActivity", 512),
        )
        val feed = listOf(
            NlbFeedRow(4, 0, 133, 0),
            NlbFeedRow(4, 1, 135, 0),
            NlbFeedRow(4, 2, 1, 0),
            NlbFeedRow(5, 0, 1, 1), // widget — must be ignored
        )
        val backup = LauncherMigrationImporter.importNiagaraDb(apps, feed, 5000L)
        backup.favorites shouldBe listOf(
            "com.whatsapp/com.whatsapp.Main#PERSONAL",
            "com.zhiliaoapp.musically/com.ss.android.ugc.aweme.splash.SplashActivity#PERSONAL",
            "com.android.chrome/com.google.android.apps.chrome.Main#PERSONAL",
        )
        backup.hiddenApps shouldBe listOf("com.slugdisco.pathogenic/com.slugdisco.pathogenic.MainActivity#PERSONAL")
    }

    @Test
    fun `mapping tolerates dangling references and missing classes`() {
        val apps = listOf(
            NlbAppRow(1, "com.a", null, 0), // no class — cannot canonicalize
            NlbAppRow(2, "", "com.b.Main", 512), // blank package
        )
        val feed = listOf(
            NlbFeedRow(4, 0, 1, 0),
            NlbFeedRow(4, 1, 999, 0), // dangling app reference
            NlbFeedRow(6, 0, 2, 0), // wrong feed — ignored
        )
        val backup = LauncherMigrationImporter.importNiagaraDb(apps, feed, 1L)
        backup.favorites shouldBe emptyList()
        backup.hiddenApps shouldBe emptyList()
    }

    @Test
    fun `end-to-end binary import with reader over the fixture`() {
        val bytes = fixtureBytes()
        val reader = object : NlbLauncherDbReader {
            override fun readApps(dbBytes: ByteArray): List<NlbAppRow> {
                // reader receives genuine SQLite bytes from the container
                String(dbBytes.copyOfRange(0, 16)) shouldBe "SQLite format 3\u0000"
                return listOf(
                    NlbAppRow(133, "com.whatsapp", "com.whatsapp.Main", 0),
                    NlbAppRow(135, "com.zhiliaoapp.musically", "com.ss.android.ugc.aweme.splash.SplashActivity", 0),
                    NlbAppRow(1, "com.android.chrome", "com.google.android.apps.chrome.Main", 8),
                )
            }

            override fun readFeed(dbBytes: ByteArray): List<NlbFeedRow> = listOf(
                NlbFeedRow(4, 0, 133, 0),
                NlbFeedRow(4, 1, 135, 0),
                NlbFeedRow(4, 2, 1, 0),
                NlbFeedRow(5, 0, 1, 1),
            )
        }
        val backup = LauncherMigrationImporter.importNiagaraNlbBinary(bytes, reader, 9000L)
        backup.createdAtEpochMs shouldBe 9000L
        backup.favorites.size shouldBe 3
        backup.favorites.first() shouldBe "com.whatsapp/com.whatsapp.Main#PERSONAL"
        backup.favorites[1].startsWith("com.zhiliaoapp.musically/") shouldBe true
    }
}
