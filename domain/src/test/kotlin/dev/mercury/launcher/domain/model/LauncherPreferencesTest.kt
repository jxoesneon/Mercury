package dev.mercury.launcher.domain.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LauncherPreferencesTest {

    @Test
    fun `LauncherPreferences defaults are sane and aggregate all policy slices`() {
        val prefs = LauncherPreferences()
        prefs.handedness shouldBe Handedness.RIGHT
        prefs.home.favoriteKeys shouldBe emptyList()
        prefs.notificationRules.digestIntervalMinutes shouldBe 360
        prefs.wellbeing.enabled shouldBe false
        prefs.searchBangs shouldBe emptyList()
        prefs.iconPack.activePackPackage shouldBe null
        prefs.activeProfileId shouldBe "default"
        prefs.activePosture shouldBe DisplayPosture.PHONE_PORTRAIT
        prefs.privateSpace.isLocked shouldBe false
        prefs.notificationRules.showMinimalBadgesOnly shouldBe false
        prefs.wellbeing.quietStartHour shouldBe 22
        prefs.wellbeing.quietEndHour shouldBe 7
        prefs.profiles shouldBe emptyList()

        shouldThrow<IllegalArgumentException> { prefs.copy(activeProfileId = " ") }
        shouldThrow<IllegalArgumentException> {
            prefs.copy(
                searchBangs = listOf(
                    SearchBangPreference("!g", "Google", "https://g?q={q}"),
                    SearchBangPreference("!G", "Other", "https://o?q={q}"),
                ),
            )
        }
    }

    @Test
    fun `NotificationRulesPreference and WellbeingPreference enforce schema bounds`() {
        shouldThrow<IllegalArgumentException> { NotificationRulesPreference(digestIntervalMinutes = 14) }
        shouldThrow<IllegalArgumentException> { NotificationRulesPreference(digestIntervalMinutes = 1441) }
        NotificationRulesPreference(digestIntervalMinutes = 15).digestIntervalMinutes shouldBe 15

        shouldThrow<IllegalArgumentException> { WellbeingPreference(gentleNudgeMinutes = 0) }
        shouldThrow<IllegalArgumentException> { WellbeingPreference(gentleNudgeMinutes = 481) }
        shouldThrow<IllegalArgumentException> { WellbeingPreference(strictLaunchDelaySeconds = -1) }
        shouldThrow<IllegalArgumentException> { WellbeingPreference(strictLaunchDelaySeconds = 121) }
        WellbeingPreference(strictLaunchDelaySeconds = 0).strictLaunchDelaySeconds shouldBe 0
        shouldThrow<IllegalArgumentException> { WellbeingPreference(quietStartHour = -1) }
        shouldThrow<IllegalArgumentException> { WellbeingPreference(quietStartHour = 24) }
        shouldThrow<IllegalArgumentException> { WellbeingPreference(quietEndHour = -1) }
        shouldThrow<IllegalArgumentException> { WellbeingPreference(quietEndHour = 24) }

        val overnight = WellbeingPreference(quietStartHour = 22, quietEndHour = 7)
        overnight.isQuietHour(23) shouldBe true
        overnight.isQuietHour(6) shouldBe true
        overnight.isQuietHour(12) shouldBe false
        val allDay = WellbeingPreference(quietStartHour = 8, quietEndHour = 8)
        (0..23).forEach { allDay.isQuietHour(it) shouldBe true }
        shouldThrow<IllegalArgumentException> { overnight.isQuietHour(24) }
    }

    @Test
    fun `SearchBangPreference, IconOverridePreference, and IconPackPreference enforce invariants`() {
        shouldThrow<IllegalArgumentException> { SearchBangPreference("g", "G", "https://g?q={q}") }
        shouldThrow<IllegalArgumentException> { SearchBangPreference("!", "G", "https://g?q={q}") }
        shouldThrow<IllegalArgumentException> { SearchBangPreference("!g", " ", "https://g?q={q}") }
        shouldThrow<IllegalArgumentException> { SearchBangPreference("!g", "G", "") }
        shouldThrow<IllegalArgumentException> { SearchBangPreference("!g", "G", " ") }
        SearchBangPreference("!g", "Google", "https://g?q={q}").trigger shouldBe "!g"
        // Placeholder-free templates are legitimate static-bookmark bangs.
        SearchBangPreference("!gh", "GitHub", "https://github.com").urlTemplate shouldBe "https://github.com"

        shouldThrow<IllegalArgumentException> { IconOverridePreference("", "d") }
        shouldThrow<IllegalArgumentException> { IconOverridePreference("p", " ") }
        shouldThrow<IllegalArgumentException> { IconPackPreference(activePackPackage = " ") }
        IconPackPreference(activePackPackage = "com.pack").activePackPackage shouldBe "com.pack"
    }

    @Test
    fun `HomeConfiguration rejects blank keys and carries home slices`() {
        val folder = PopupFolder("f1", "Work", listOf("a/b#PERSONAL"))
        val slot = WidgetSlot(1, "com.w/Provider", 200, 120)
        val home = HomeConfiguration(
            favoriteKeys = listOf("a/b#PERSONAL"),
            folders = listOf(folder),
            hiddenAppKeys = setOf("c/d#WORK"),
            renamedApps = mapOf("a/b#PERSONAL" to "Renamed"),
            widgetSlots = listOf(slot),
        )
        home.folders shouldBe listOf(folder)
        home.widgetSlots shouldBe listOf(slot)

        shouldThrow<IllegalArgumentException> { HomeConfiguration(favoriteKeys = listOf(" ")) }
        shouldThrow<IllegalArgumentException> { HomeConfiguration(hiddenAppKeys = setOf("")) }
    }
}
