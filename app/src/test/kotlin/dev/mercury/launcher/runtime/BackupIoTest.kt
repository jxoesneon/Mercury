package dev.mercury.launcher.runtime

import dev.mercury.launcher.core.backup.MercuryBackupV1
import dev.mercury.launcher.runtime.BackupIo.decodeBackup
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * @MER-BKP-01 regression: the `.nlb`/`.nlt` and Nova import branches must not
 * accept payloads that decode to an *empty* backup — `applyBackup` would use
 * that empty result to wipe favorites/folders/hidden/renames.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupIoTest {

    private val now = 1_700_000_000_000L

    @Test
    fun rejectsArbitraryTextAsNlb() {
        val bytes = "this is just a text file\nwith no backup markers\n".toByteArray()
        shouldThrow<IllegalArgumentException> {
            decodeBackup(bytes, "notes.nlb", now)
        }
        // Same payload without the extension hint must also fail.
        shouldThrow<IllegalArgumentException> {
            decodeBackup(bytes, "notes.txt", now)
        }
    }

    @Test
    fun rejectsBinaryPayloadAsNlb() {
        val bytes = byteArrayOf(
            0x00, 0x01, 0x02, 0xFF.toByte(), 0x10, 0x7F, 0x00, 0x42, 0xDE.toByte(), 0xAD.toByte(),
        )
        shouldThrow<IllegalArgumentException> {
            decodeBackup(bytes, "dump.nlb", now)
        }
        shouldThrow<IllegalArgumentException> {
            decodeBackup(bytes, "dump.nlt", now)
        }
    }

    @Test
    fun rejectsEmptyNlb() {
        // An nlb file with no favorite/hidden/rename/folder lines carries no
        // payload; importing it would erase the current setup.
        shouldThrow<IllegalArgumentException> {
            decodeBackup("# niagara backup header only\n".toByteArray(), "empty.nlb", now)
        }
    }

    @Test
    fun rejectsUnrelatedJson() {
        val json = """{"foo": 1, "bar": ["a", "b"], "baz": {"nested": true}}"""
        shouldThrow<IllegalArgumentException> {
            decodeBackup(json.toByteArray(), "data.json", now)
        }
        shouldThrow<IllegalArgumentException> {
            decodeBackup(json.toByteArray(), null, now)
        }
    }

    @Test
    fun acceptsValidNlbWithPayload() {
        val nlb = """
            favorite=com.foo/.Main#PERSONAL
            favorite=com.bar/.Main#WORK
            hidden=com.baz/.Main#PERSONAL
            rename=com.qux/.Main#PERSONAL->Custom Name
        """.trimIndent()
        val backup = decodeBackup(nlb.toByteArray(), "layout.nlb", now) as MercuryBackupV1
        backup.favorites shouldContainExactly
            listOf("com.foo/.Main#PERSONAL", "com.bar/.Main#WORK")
        backup.hiddenApps shouldContainExactly listOf("com.baz/.Main#PERSONAL")
        backup.renamedApps["com.qux/.Main#PERSONAL"] shouldBe "Custom Name"
    }

    @Test
    fun acceptsNlbPayloadWithoutExtensionHint() {
        // Line-based format is still recognized by content markers.
        val nlb = "favorite=com.foo/.Main#PERSONAL\n"
        val backup = decodeBackup(nlb.toByteArray(), "export.bin", now) as MercuryBackupV1
        backup.favorites shouldContainExactly listOf("com.foo/.Main#PERSONAL")
    }

    @Test
    fun acceptsNovaJsonWithDockApps() {
        val nova = """{"dockApps": ["com.a/.Main", "com.b/.Main"], "folders": []}"""
        val backup = decodeBackup(nova.toByteArray(), "nova.json", now) as MercuryBackupV1
        // Lane-3 canonicalization: profile-less component names gain #PERSONAL.
        backup.favorites shouldContainExactly listOf("com.a/.Main#PERSONAL", "com.b/.Main#PERSONAL")
    }

    @Test
    fun rejectsNovaJsonWithoutPayload() {
        val nova = """{"dockApps": [], "folders": []}"""
        shouldThrow<IllegalArgumentException> {
            decodeBackup(nova.toByteArray(), "empty.json", now)
        }
    }

    @Test
    fun importsRealEncryptedNlbBinaryEndToEnd() {
        // Genuine wire format: "nlb" + ivLen + iv + AES-256-CBC(zip) with
        // Niagara's static key; zip carries a SQLite launcher.db read through
        // the real framework SQLite engine (Robolectric).
        val bytes = requireNotNull(javaClass.getResourceAsStream("/sample.nlb")) {
            "sample.nlb missing"
        }.readBytes()
        val backup = decodeBackup(bytes, "NiagaraLauncherBackup-test.nlb", now) as MercuryBackupV1
        backup.favorites shouldContainExactly listOf(
            "com.whatsapp/com.whatsapp.Main#PERSONAL",
            "com.zhiliaoapp.musically/com.ss.android.ugc.aweme.splash.SplashActivity#PERSONAL",
            "com.android.chrome/com.google.android.apps.chrome.Main#PERSONAL",
        )
        backup.hiddenApps shouldContainExactly
            listOf("com.slugdisco.pathogenic/com.slugdisco.pathogenic.MainActivity#PERSONAL")
    }
}
