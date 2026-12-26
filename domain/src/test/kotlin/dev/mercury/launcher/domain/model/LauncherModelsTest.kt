package dev.mercury.launcher.domain.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.enum
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class LauncherModelsTest {

    @Test
    fun `AppKey canonical round-trip holds for all profile types`() = runTest {
        checkAll(Arb.enum<ProfileType>()) { profile ->
            val key = AppKey("dev.mercury.app", "MainActivity", profile)
            val parsed = AppKey.parse(key.toCanonicalId())
            parsed shouldBe key
        }
    }

    @Test
    fun `AppKey rejects invalid inputs and malformed canonical IDs`() {
        shouldThrow<IllegalArgumentException> { AppKey("", "Main") }
        shouldThrow<IllegalArgumentException> { AppKey("pkg", " ") }
        shouldThrow<IllegalArgumentException> { AppKey.parse("noslash#PERSONAL") }
        shouldThrow<IllegalArgumentException> { AppKey.parse("/act#PERSONAL") }
        shouldThrow<IllegalArgumentException> { AppKey.parse("pkg/#PERSONAL") }
        shouldThrow<IllegalArgumentException> { AppKey.parse("pkg/act#") }
        shouldThrow<IllegalArgumentException> { AppKey.parse("pkg/act#UNKNOWN") }
    }

    @Test
    fun `AppEntry resolves effectiveLabel and enforces invariants`() {
        val key = AppKey("com.example", "Home")
        val plain = AppEntry(key = key, label = "Maps")
        plain.effectiveLabel shouldBe "Maps"

        val blankCustom = plain.copy(customLabel = "   ")
        blankCustom.effectiveLabel shouldBe "Maps"

        val renamed = plain.copy(customLabel = "Navigation")
        renamed.effectiveLabel shouldBe "Navigation"

        shouldThrow<IllegalArgumentException> { AppEntry(key, "") }
        shouldThrow<IllegalArgumentException> { AppEntry(key, "A", launchCount = -1) }
        shouldThrow<IllegalArgumentException> { AppEntry(key, "A", lastLaunchedEpochMs = -1L) }
    }

    @Test
    fun `PopupFolder, WidgetSlot, WallpaperPalette, and NotificationItem enforce invariants`() {
        val folder = PopupFolder("f1", "Work", listOf("a/b#WORK"), true, listOf(1))
        val slot = WidgetSlot(1, "com.w/Provider", 200, 120, 0, columnSpan = 2, rowSpan = 1)
        val palette = WallpaperPalette(0xFF112233.toInt(), 0xFF445566.toInt(), 0xFF778899.toInt(), true, false)
        val notif = NotificationItem("n1", "com.chat", "Alice", "Hello", 1000L, false, false, true, NotificationPriority.HIGH)

        folder.id shouldBe "f1"
        slot.appWidgetId shouldBe 1
        slot.columnSpan shouldBe 2
        slot.rowSpan shouldBe 1
        palette.supportsDarkText shouldBe true
        notif.priority shouldBe NotificationPriority.HIGH

        Handedness.entries.size shouldBe 2
        DisplayPosture.entries.size shouldBe 4

        shouldThrow<IllegalArgumentException> { PopupFolder("", "Name") }
        shouldThrow<IllegalArgumentException> { PopupFolder("id", " ") }
        shouldThrow<IllegalArgumentException> { WidgetSlot(-1, "p", 10, 10) }
        shouldThrow<IllegalArgumentException> { WidgetSlot(0, "", 10, 10) }
        shouldThrow<IllegalArgumentException> { WidgetSlot(0, "p", 0, 10) }
        shouldThrow<IllegalArgumentException> { WidgetSlot(0, "p", 10, 0) }
        shouldThrow<IllegalArgumentException> { WidgetSlot(0, "p", 10, 10, -1) }
        shouldThrow<IllegalArgumentException> { WidgetSlot(0, "p", 10, 10, columnSpan = 0) }
        shouldThrow<IllegalArgumentException> { WidgetSlot(0, "p", 10, 10, rowSpan = 0) }
        shouldThrow<IllegalArgumentException> { NotificationItem("", "p", "t", "x", 0L) }
        shouldThrow<IllegalArgumentException> { NotificationItem("1", "", "t", "x", 0L) }
        shouldThrow<IllegalArgumentException> { NotificationItem("1", "p", "t", "x", -1L) }
    }

    @Test
    fun `context profile and posture layout models enforce invariants`() {
        val layout = PostureLayoutConfig(
            posture = DisplayPosture.PHONE_PORTRAIT,
            favoriteKeys = listOf("a/b#PERSONAL"),
            columnCount = 2,
            handedness = Handedness.LEFT,
            widgetSlots = listOf(WidgetSlot(1, "p/Provider", 100, 100)),
        )
        val profile = ContextProfileConfig(
            id = "work",
            name = "Work",
            mode = ContextMode.WORK,
            postureLayouts = mapOf(DisplayPosture.PHONE_PORTRAIT to layout),
            triggerTag = "tag",
        )
        profile.mode shouldBe ContextMode.WORK
        profile.postureLayouts[DisplayPosture.PHONE_PORTRAIT] shouldBe layout
        ContextMode.entries.size shouldBe 5

        shouldThrow<IllegalArgumentException> { layout.copy(columnCount = 0) }
        shouldThrow<IllegalArgumentException> { layout.copy(columnCount = 5) }
        shouldThrow<IllegalArgumentException> { profile.copy(id = " ") }
        shouldThrow<IllegalArgumentException> { profile.copy(name = " ") }
        shouldThrow<IllegalArgumentException> { profile.copy(postureLayouts = emptyMap()) }
    }

    @Test
    fun `MediaControlState carries nullable metadata and validates package`() {
        val full = MediaControlState(
            trackTitle = "Song",
            artist = "Artist",
            appPackageName = "com.spotify.music",
            isPlaying = true,
        )
        full.trackTitle shouldBe "Song"
        full.isPlaying shouldBe true

        val bare = MediaControlState(
            trackTitle = null,
            artist = null,
            appPackageName = "com.player",
            isPlaying = false,
        )
        bare.trackTitle shouldBe null
        bare.artist shouldBe null

        shouldThrow<IllegalArgumentException> { bare.copy(appPackageName = "") }
        shouldThrow<IllegalArgumentException> { bare.copy(appPackageName = " ") }
    }

    @Test
    fun `UsageStatEntry enforces non-blank package and non-negative counters`() {
        val entry = UsageStatEntry(
            packageName = "com.app",
            minutesToday = 30,
            minutesWeek = 120,
            launchCount = 4,
        )
        entry.minutesToday shouldBe 30
        entry.minutesWeek shouldBe 120

        UsageStatEntry(packageName = "com.zero", minutesToday = 0, minutesWeek = 0, launchCount = 0)

        shouldThrow<IllegalArgumentException> { entry.copy(packageName = " ") }
        shouldThrow<IllegalArgumentException> { entry.copy(minutesToday = -1) }
        shouldThrow<IllegalArgumentException> { entry.copy(minutesWeek = -1) }
        shouldThrow<IllegalArgumentException> { entry.copy(launchCount = -1) }
    }

    @Test
    fun `PinnedShortcutEntry validates identity fields and allows blank label`() {
        val entry = PinnedShortcutEntry(
            shortcutId = "shortcut-1",
            packageName = "com.app",
            label = "Direct dial",
            profileType = ProfileType.WORK,
        )
        entry.profileType shouldBe ProfileType.WORK

        val blankLabel = entry.copy(label = "")
        blankLabel.label shouldBe ""

        shouldThrow<IllegalArgumentException> { entry.copy(shortcutId = " ") }
        shouldThrow<IllegalArgumentException> { entry.copy(packageName = "") }
    }
}
