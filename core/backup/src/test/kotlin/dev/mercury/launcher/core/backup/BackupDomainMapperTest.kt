package dev.mercury.launcher.core.backup

import dev.mercury.launcher.domain.model.ContextMode
import dev.mercury.launcher.domain.model.ContextProfileConfig
import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.Handedness
import dev.mercury.launcher.domain.model.HomeConfiguration
import dev.mercury.launcher.domain.model.IconOverridePreference
import dev.mercury.launcher.domain.model.IconPackPreference
import dev.mercury.launcher.domain.model.LauncherPreferences
import dev.mercury.launcher.domain.model.NotificationRulesPreference
import dev.mercury.launcher.domain.model.PopupFolder
import dev.mercury.launcher.domain.model.PostureLayoutConfig
import dev.mercury.launcher.domain.model.PrivateSpacePreference
import dev.mercury.launcher.domain.model.SearchBangPreference
import dev.mercury.launcher.domain.model.WellbeingPreference
import dev.mercury.launcher.domain.model.WidgetSlot
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BackupDomainMapperTest {

    private val widget = WidgetSlot(
        appWidgetId = 42,
        providerComponent = "com.weather/WeatherProvider",
        minWidthDp = 240,
        minHeightDp = 120,
        pageIndex = 1,
        columnSpan = 2,
        rowSpan = 1,
    )

    private fun preferences(): LauncherPreferences {
        val profile = ContextProfileConfig(
            id = "work",
            name = "Work",
            mode = ContextMode.WORK,
            triggerTag = "tasker:work",
            postureLayouts = mapOf(
                DisplayPosture.PHONE_PORTRAIT to PostureLayoutConfig(
                    posture = DisplayPosture.PHONE_PORTRAIT,
                    favoriteKeys = listOf("com.mail/Main#PERSONAL"),
                    columnCount = 1,
                    handedness = Handedness.RIGHT,
                ),
                DisplayPosture.FOLDABLE_COVER to PostureLayoutConfig(
                    posture = DisplayPosture.FOLDABLE_COVER,
                    favoriteKeys = listOf("com.maps/Main#PERSONAL"),
                    columnCount = 2,
                    handedness = Handedness.LEFT,
                    widgetSlots = listOf(widget),
                ),
            ),
        )
        return LauncherPreferences(
            handedness = Handedness.LEFT,
            home = HomeConfiguration(
                favoriteKeys = listOf("com.mail/Main#PERSONAL", "com.maps/Main#PERSONAL"),
                folders = listOf(
                    PopupFolder(
                        id = "f1",
                        name = "Commute",
                        appKeys = listOf("com.maps/Main#PERSONAL"),
                        hideMembersFromAllApps = true,
                        widgetIds = listOf(7),
                    ),
                ),
                hiddenAppKeys = setOf("z.hidden/Main#PERSONAL", "a.bloat/Main#PERSONAL"),
                renamedApps = mapOf("com.mail/Main#PERSONAL" to "Inbox"),
                widgetSlots = listOf(widget),
            ),
            notificationRules = NotificationRulesPreference(
                digestIntervalMinutes = 120,
                whitelistMode = true,
                whitelistedPackages = setOf("z.signal", "a.signal"),
                mutedPackages = setOf("z.promo", "a.promo"),
                showMinimalBadgesOnly = true,
            ),
            wellbeing = WellbeingPreference(
                enabled = true,
                gentleNudgeMinutes = 20,
                strictLaunchDelaySeconds = 10,
                strictPackages = setOf("z.social", "a.social"),
                quietStartHour = 22,
                quietEndHour = 7,
            ),
            searchBangs = listOf(SearchBangPreference("!gh", "GitHub", "https://github.com/search?q={q}")),
            iconPack = IconPackPreference(
                activePackPackage = "com.pack",
                perAppOverrides = mapOf(
                    "com.mail/Main#PERSONAL" to IconOverridePreference("com.pack", "ic_mail"),
                ),
                monochromeEnabled = true,
                monochromeOptOutPackages = setOf("z.camera", "a.camera"),
            ),
            activeProfileId = "work",
            activePosture = DisplayPosture.FOLDABLE_INNER,
            privateSpace = PrivateSpacePreference(
                hasPrivateProfile = true,
                isLocked = true,
                entryPointHiddenWhenLocked = false,
            ),
            profiles = listOf(profile),
        )
    }

    @Test
    fun `v2 preferences round-trip every field including actual active markers and profile layouts`() {
        val source = preferences()
        val exported = BackupDomainMapper.fromPreferencesV2(source, createdAtEpochMs = 123L)

        exported.format shouldBe MERCURY_BACKUP_V2_FORMAT
        exported.activeProfileId shouldBe "work"
        exported.activePosture shouldBe DisplayPosture.FOLDABLE_INNER
        exported.hiddenApps shouldBe listOf("a.bloat/Main#PERSONAL", "z.hidden/Main#PERSONAL")
        exported.notificationRules.whitelistedPackages shouldBe listOf("a.signal", "z.signal")
        exported.notificationRules.mutedPackages shouldBe listOf("a.promo", "z.promo")
        exported.notificationRules.showMinimalBadgesOnly shouldBe true
        exported.wellbeingConfig.strictPackages shouldBe listOf("a.social", "z.social")
        exported.wellbeingConfig.quietStartHour shouldBe 22
        exported.iconPack.monochromeOptOutPackages shouldBe listOf("a.camera", "z.camera")
        exported.widgetSlots.single().providerPackageName shouldBe "com.weather"
        exported.widgetSlots.single().providerClassName shouldBe "WeatherProvider"
        exported.widgetSlots.single().columnSpan shouldBe 2
        exported.widgetSlots.single().sourceAppWidgetId shouldBe 42
        exported.folders.single().hostLocalWidgetIds shouldBe listOf(7)
        exported.profiles.single().mode shouldBe ContextMode.WORK
        exported.profiles.single().triggerTag shouldBe "tasker:work"
        exported.profiles.single().postureLayouts.map { it.columnCount } shouldBe listOf(2, 1)

        val decoded = MercuryBackupCodec.decodeJson(MercuryBackupCodec.encodeJson(exported)) as MercuryBackupV2
        decoded shouldBe exported
        BackupDomainMapper.toPreferences(decoded) shouldBe source
    }

    @Test
    fun `set-derived v2 export bytes are deterministic`() {
        val source = preferences()
        val first = MercuryBackupCodec.encodeJson(BackupDomainMapper.fromPreferencesV2(source, 99L))
        val second = MercuryBackupCodec.encodeJson(BackupDomainMapper.fromPreferencesV2(source, 99L))
        first shouldBe second
        first.indexOf("a.bloat") shouldBeLessThanInReport first.indexOf("z.hidden")
        first.indexOf("a.signal") shouldBeLessThanInReport first.indexOf("z.signal")
    }

    @Test
    fun `widget structure conversion supports explicit host allocation and package-only archival components`() {
        val structure = BackupDomainMapper.toBackupWidgetSlot(widget)
        BackupDomainMapper.toDomainWidgetSlot(structure, hostWidgetId = 900) shouldBe widget.copy(appWidgetId = 900)
        BackupDomainMapper.toDomainWidgetSlot(structure) shouldBe widget

        val packageOnly = structure.copy(providerClassName = "", sourceAppWidgetId = null)
        val restored = BackupDomainMapper.toDomainWidgetSlot(packageOnly, hostWidgetId = 5)
        restored.providerComponent shouldBe "com.weather"
        restored.appWidgetId shouldBe 5
        BackupDomainMapper.toDomainWidgetSlot(packageOnly).appWidgetId shouldBe 0
    }

    @Test
    fun `legacy v1 mapping keeps compatibility and moves actual active profile first on export`() {
        val legacyProfiles = listOf(
            BackupProfile("personal", "Personal", DisplayPosture.PHONE_PORTRAIT, listOf("a/b#PERSONAL")),
            BackupProfile("work", "Work", DisplayPosture.FOLDABLE_COVER, listOf("c/d#PERSONAL")),
        )
        val source = preferences().copy(activeProfileId = "work", profiles = emptyList())
        val exported = BackupDomainMapper.fromPreferences(source, createdAtEpochMs = 5L, profiles = legacyProfiles)

        exported.profiles.map { it.id } shouldBe listOf("work", "personal")
        exported.createdAtEpochMs shouldBe 5L
        exported.hiddenApps shouldBe listOf("a.bloat/Main#PERSONAL", "z.hidden/Main#PERSONAL")
        exported.notificationRules.showMinimalBadgesOnly shouldBe true
        exported.wellbeingConfig.quietStartHour shouldBe 22

        val defaultProfilesExport = BackupDomainMapper.fromPreferences(source, createdAtEpochMs = 6L)
        defaultProfilesExport.profiles shouldBe emptyList()

        val mappedBack = BackupDomainMapper.toPreferences(exported)
        mappedBack.activeProfileId shouldBe "work"
        mappedBack.activePosture shouldBe DisplayPosture.FOLDABLE_COVER
        mappedBack.home.folders.single().widgetIds shouldBe emptyList()
    }

    @Test
    fun `legacy v1 mapping falls back to defaults without profiles`() {
        val legacy = MercuryBackupV1(
            createdAtEpochMs = 1L,
            favorites = emptyList(),
            folders = emptyList(),
            hiddenApps = emptyList(),
            renamedApps = emptyMap(),
            profiles = emptyList(),
            notificationRules = BackupNotificationRules(60, false, emptyList(), emptyList()),
            wellbeingConfig = BackupWellbeingConfig(false, 15, 0, emptyList()),
            searchBangs = emptyList(),
        )
        val prefs = BackupDomainMapper.toPreferences(legacy)
        prefs.activeProfileId shouldBe "default"
        prefs.activePosture shouldBe DisplayPosture.PHONE_PORTRAIT
        prefs.iconPack shouldBe IconPackPreference()
        prefs.privateSpace shouldBe PrivateSpacePreference()
    }


    @Test
    fun `placeholder-free static bookmark bangs survive export import round-trip`() {
        val source = preferences().copy(
            searchBangs = listOf(
                SearchBangPreference("!gh", "GitHub", "https://github.com/search?q={q}"),
                SearchBangPreference("!hn", "Hacker News", "https://news.ycombinator.com"),
            ),
        )
        val exported = BackupDomainMapper.fromPreferencesV2(source, createdAtEpochMs = 5L)
        exported.searchBangs.map { it.urlTemplate } shouldBe listOf(
            "https://github.com/search?q={q}",
            "https://news.ycombinator.com",
        )

        val decoded = MercuryBackupCodec.decodeJson(MercuryBackupCodec.encodeJson(exported)) as MercuryBackupV2
        decoded.searchBangs.map { it.trigger } shouldBe listOf("!gh", "!hn")
        BackupDomainMapper.toPreferences(decoded).searchBangs shouldBe source.searchBangs
    }

    private infix fun Int.shouldBeLessThanInReport(other: Int) {
        require(this >= 0 && this < other) { "Expected $this to be before $other" }
    }
}
