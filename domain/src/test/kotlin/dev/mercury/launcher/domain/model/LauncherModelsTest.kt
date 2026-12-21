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
        val slot = WidgetSlot(1, "com.w/Provider", 200, 120, 0)
        val palette = WallpaperPalette(0xFF112233.toInt(), 0xFF445566.toInt(), 0xFF778899.toInt(), true, false)
        val notif = NotificationItem("n1", "com.chat", "Alice", "Hello", 1000L, false, false, true, NotificationPriority.HIGH)

        folder.id shouldBe "f1"
        slot.appWidgetId shouldBe 1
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
        shouldThrow<IllegalArgumentException> { NotificationItem("", "p", "t", "x", 0L) }
        shouldThrow<IllegalArgumentException> { NotificationItem("1", "", "t", "x", 0L) }
        shouldThrow<IllegalArgumentException> { NotificationItem("1", "p", "t", "x", -1L) }
    }
}
