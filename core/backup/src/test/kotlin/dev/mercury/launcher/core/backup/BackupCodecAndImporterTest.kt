package dev.mercury.launcher.core.backup

import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.Handedness
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupCodecAndImporterTest {

    private fun sampleBackup(): MercuryBackupV1 = MercuryBackupV1(
        createdAtEpochMs = 1_760_000_000_000L,
        handedness = Handedness.LEFT,
        favorites = listOf("com.mail/Main#PERSONAL", "com.maps/Main#PERSONAL"),
        folders = listOf(
            BackupFolder("f1", "Commute", listOf("com.maps/Main#PERSONAL"), hideMembersFromAllApps = true),
        ),
        hiddenApps = listOf("com.bloat/Main#PERSONAL"),
        renamedApps = mapOf("com.mail/Main#PERSONAL" to "Inbox"),
        profiles = listOf(
            BackupProfile("p1", "Cover", DisplayPosture.FOLDABLE_COVER, listOf("com.mail/Main#PERSONAL")),
        ),
        notificationRules = BackupNotificationRules(
            digestIntervalMinutes = 120,
            whitelistMode = true,
            whitelistedPackages = listOf("com.signal"),
            mutedPackages = listOf("com.promo"),
        ),
        wellbeingConfig = BackupWellbeingConfig(
            enabled = true,
            gentleNudgeMinutes = 20,
            strictLaunchDelaySeconds = 10,
            strictPackages = listOf("com.social"),
        ),
        searchBangs = listOf(
            BackupSearchBang("!gh", "GitHub", "https://github.com/search?q={q}"),
        ),
    )

    @Test
    fun `proves lossless JSON and ZIP round-trip invariant across randomized backups`() = runTest {
        val sample = sampleBackup()
        MercuryBackupCodec.decodeJson(MercuryBackupCodec.encodeJson(sample)) shouldBe sample
        MercuryBackupCodec.decodeZip(MercuryBackupCodec.encodeZip(sample)) shouldBe sample

        checkAll(
            iterations = 50,
            Arb.long(0L..9_999_999_999L),
            Arb.enum<Handedness>(),
            Arb.list(Arb.string(1..12), 0..4),
            Arb.boolean(),
            Arb.int(15..1440),
        ) { epoch, hand, favs, wl, interval ->
            val b = sample.copy(
                createdAtEpochMs = epoch,
                handedness = hand,
                favorites = favs,
                notificationRules = sample.notificationRules.copy(
                    whitelistMode = wl,
                    digestIntervalMinutes = interval,
                ),
            )
            MercuryBackupCodec.decodeZip(MercuryBackupCodec.encodeZip(b)) shouldBe b
        }
    }

    @Test
    fun `defaults missing optional handedness and validates schema bounds and zip entries`() {
        val minimalJson = """
            {
              "schemaVersion": 1,
              "createdAtEpochMs": 0,
              "favorites": [],
              "folders": [],
              "hiddenApps": [],
              "renamedApps": {},
              "profiles": [],
              "notificationRules": {"digestIntervalMinutes": 60, "whitelistMode": false, "whitelistedPackages": [], "mutedPackages": []},
              "wellbeingConfig": {"enabled": false, "gentleNudgeMinutes": 15, "strictLaunchDelaySeconds": 0, "strictPackages": []},
              "searchBangs": []
            }
        """.trimIndent()
        val decoded = MercuryBackupCodec.decodeJson(minimalJson)
        decoded.handedness shouldBe Handedness.RIGHT

        val wrongZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("other.txt"))
                zos.write("hello".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()
        shouldThrow<IllegalArgumentException> { MercuryBackupCodec.decodeZip(wrongZip) }

        val sample = sampleBackup()
        shouldThrow<IllegalArgumentException> { sample.copy(schemaVersion = 2) }
        shouldThrow<IllegalArgumentException> { sample.copy(createdAtEpochMs = -1L) }
        shouldThrow<IllegalArgumentException> { sample.copy(notificationRules = sample.notificationRules.copy(digestIntervalMinutes = 5)) }
        shouldThrow<IllegalArgumentException> { sample.copy(notificationRules = sample.notificationRules.copy(digestIntervalMinutes = 2000)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(gentleNudgeMinutes = 0)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(gentleNudgeMinutes = 999)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(strictLaunchDelaySeconds = -1)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(strictLaunchDelaySeconds = 999)) }
    }

    @Test
    fun `imports Nova JSON and Niagara nlb backup formats cleanly`() {
        val nova = """{"dockApps":["com.a/Main#PERSONAL"],"folders":[{"title":"Tools","apps":["com.b/Main#PERSONAL"]}]}"""
        val fromNova = LauncherMigrationImporter.importNovaJson(nova, 1000L)
        fromNova.favorites shouldBe listOf("com.a/Main#PERSONAL")
        fromNova.folders.single().name shouldBe "Tools"

        val emptyNova = LauncherMigrationImporter.importNovaJson("{}", 1000L)
        emptyNova.favorites shouldBe emptyList()
        emptyNova.folders shouldBe emptyList()

        val nlb = """
            # Niagara backup export
            favorite=com.mail/Main#PERSONAL
            hidden=com.carrier/Main#PERSONAL
            rename=com.mail/Main#PERSONAL->Inbox
            rename=malformed_without_arrow
        """.trimIndent()
        val fromNlb = LauncherMigrationImporter.importNiagaraNlb(nlb, 2000L)
        fromNlb.favorites shouldBe listOf("com.mail/Main#PERSONAL")
        fromNlb.hiddenApps shouldBe listOf("com.carrier/Main#PERSONAL")
        fromNlb.renamedApps shouldBe mapOf("com.mail/Main#PERSONAL" to "Inbox")
    }
}
