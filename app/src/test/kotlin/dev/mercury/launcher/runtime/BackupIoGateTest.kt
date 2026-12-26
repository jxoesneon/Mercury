package dev.mercury.launcher.runtime

import dev.mercury.launcher.core.backup.BackupNotificationRules
import dev.mercury.launcher.core.backup.BackupWellbeingConfig
import dev.mercury.launcher.core.backup.MercuryBackupCodec
import dev.mercury.launcher.core.backup.MercuryBackupV2
import dev.mercury.launcher.core.backup.MercuryBackupV1
import dev.mercury.launcher.runtime.BackupIo.decodeBackup
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * @MER-BKP-01: the Mercury-JSON decode path must enforce the same
 * payload-presence gate as the migration formats so a structurally valid but
 * content-empty foreign JSON document cannot wipe launcher state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupIoGateTest {

    private val now = 1_700_000_000_000L

    private fun backup(favorites: List<String>) = MercuryBackupV1(
        createdAtEpochMs = now,
        favorites = favorites,
        folders = emptyList(),
        hiddenApps = emptyList(),
        renamedApps = emptyMap(),
        profiles = emptyList(),
        notificationRules = BackupNotificationRules(
            digestIntervalMinutes = 360,
            whitelistMode = false,
            whitelistedPackages = emptyList(),
            mutedPackages = emptyList(),
        ),
        wellbeingConfig = BackupWellbeingConfig(
            enabled = false,
            gentleNudgeMinutes = 30,
            strictLaunchDelaySeconds = 0,
            strictPackages = emptyList(),
        ),
        searchBangs = emptyList(),
    )

    @Test
    fun `empty mercury json is rejected`() {
        val json = MercuryBackupCodec.encodeJson(backup(emptyList()))
        shouldThrow<IllegalArgumentException> {
            decodeBackup(json.toByteArray(), "backup.json", now)
        }
    }

    @Test
    fun `mercury json with payload decodes`() {
        val json = MercuryBackupCodec.encodeJson(backup(listOf("com.a/.Main#PERSONAL")))
        val decoded = decodeBackup(json.toByteArray(), "backup.json", now)
        (decoded as MercuryBackupV2).favorites shouldContainExactly listOf("com.a/.Main#PERSONAL")
    }
}
