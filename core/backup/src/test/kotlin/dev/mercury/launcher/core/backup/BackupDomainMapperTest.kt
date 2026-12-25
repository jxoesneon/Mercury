package dev.mercury.launcher.core.backup

import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.Handedness
import dev.mercury.launcher.domain.model.IconOverridePreference
import dev.mercury.launcher.domain.model.IconPackPreference
import dev.mercury.launcher.domain.model.LauncherPreferences
import dev.mercury.launcher.domain.model.PopupFolder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BackupDomainMapperTest {

    private fun backup(): MercuryBackupV1 = MercuryBackupV1(
        createdAtEpochMs = 1_700_000_000_000L,
        handedness = Handedness.LEFT,
        favorites = listOf("com.mail/Main#PERSONAL"),
        folders = listOf(
            BackupFolder("f1", "Commute", listOf("com.maps/Main#PERSONAL"), hideMembersFromAllApps = true),
        ),
        hiddenApps = listOf("com.bloat/Main#PERSONAL"),
        renamedApps = mapOf("com.mail/Main#PERSONAL" to "Inbox"),
        profiles = listOf(
            BackupProfile("work", "Work", DisplayPosture.FOLDABLE_COVER, listOf("com.mail/Main#PERSONAL")),
        ),
        notificationRules = BackupNotificationRules(120, true, listOf("com.signal"), listOf("com.promo")),
        wellbeingConfig = BackupWellbeingConfig(true, 20, 10, listOf("com.social")),
        searchBangs = listOf(BackupSearchBang("!gh", "GitHub", "https://github.com/search?q={q}")),
    )

    @Test
    fun `folder mapping round-trips and drops widget ids that schema v1 lacks`() {
        val domain = PopupFolder("f1", "Work", listOf("a/b#PERSONAL"), hideMembersFromAllApps = true, widgetIds = listOf(7))
        val backupFolder = BackupDomainMapper.toBackupFolder(domain)
        backupFolder shouldBe BackupFolder("f1", "Work", listOf("a/b#PERSONAL"), true)
        BackupDomainMapper.toDomainFolder(backupFolder) shouldBe domain.copy(widgetIds = emptyList())
    }

    @Test
    fun `toPreferences maps every schema slice including active profile and posture`() {
        val prefs = BackupDomainMapper.toPreferences(backup())

        prefs.handedness shouldBe Handedness.LEFT
        prefs.home.favoriteKeys shouldBe listOf("com.mail/Main#PERSONAL")
        prefs.home.folders shouldBe listOf(
            PopupFolder("f1", "Commute", listOf("com.maps/Main#PERSONAL"), hideMembersFromAllApps = true),
        )
        prefs.home.hiddenAppKeys shouldBe setOf("com.bloat/Main#PERSONAL")
        prefs.home.renamedApps shouldBe mapOf("com.mail/Main#PERSONAL" to "Inbox")
        prefs.notificationRules.whitelistedPackages shouldBe setOf("com.signal")
        prefs.notificationRules.digestIntervalMinutes shouldBe 120
        prefs.wellbeing.strictPackages shouldBe setOf("com.social")
        prefs.wellbeing.strictLaunchDelaySeconds shouldBe 10
        prefs.searchBangs.single().trigger shouldBe "!gh"
        prefs.activeProfileId shouldBe "work"
        prefs.activePosture shouldBe DisplayPosture.FOLDABLE_COVER
    }

    @Test
    fun `toPreferences falls back to defaults when backup has no profiles`() {
        val prefs = BackupDomainMapper.toPreferences(backup().copy(profiles = emptyList()))
        prefs.activeProfileId shouldBe "default"
        prefs.activePosture shouldBe DisplayPosture.PHONE_PORTRAIT
    }

    @Test
    fun `fromPreferences re-encodes through the v1 codec losslessly`() {
        val source = backup()
        val prefs = BackupDomainMapper.toPreferences(source).copy(
            iconPack = IconPackPreference(
                activePackPackage = "com.pack",
                perAppOverrides = mapOf(
                    "com.mail/Main#PERSONAL" to IconOverridePreference("com.pack", "ic_mail"),
                ),
            ),
        )
        val reExported = BackupDomainMapper.fromPreferences(
            preferences = prefs,
            createdAtEpochMs = source.createdAtEpochMs,
            profiles = source.profiles,
        )
        reExported shouldBe source.copy(
            hiddenApps = prefs.home.hiddenAppKeys.toList(),
        )
        // the mapped model still round-trips through the v1 codec
        MercuryBackupCodec.decodeJson(MercuryBackupCodec.encodeJson(reExported)) shouldBe reExported
    }

    @Test
    fun `fromPreferences defaults to no profiles when none are supplied`() {
        val prefs = BackupDomainMapper.toPreferences(backup())
        val exported = BackupDomainMapper.fromPreferences(prefs, createdAtEpochMs = 5L)
        exported.profiles shouldBe emptyList()
        exported.createdAtEpochMs shouldBe 5L
        exported.favorites shouldBe prefs.home.favoriteKeys
    }
}
