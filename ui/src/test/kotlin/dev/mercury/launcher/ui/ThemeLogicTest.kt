package dev.mercury.launcher.ui

import dev.mercury.launcher.domain.model.ClockStyle
import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * Pure-logic tests for the theme/clock/icon-scale plumbing: label casing per
 * clock face, icon-scale clamping, and the UiTheme -> HomeColors override.
 */
class ThemeLogicTest {

    private fun sampleTheme(): UiTheme = UiTheme(
        background = 0xFF000000.toInt(),
        surface = 0xFF112233.toInt(),
        surfaceVariant = 0xFF334455.toInt(),
        accent = 0xFF66CCFF.toInt(),
        onAccent = 0xFF001122.toInt(),
        accentContainer = 0xFF224455.toInt(),
        onAccentContainer = 0xFFDDEEFF.toInt(),
        textPrimary = 0xFFEFF4F8.toInt(),
        textSecondary = 0xFF99AABB.toInt(),
        scrim = 0x66000000,
        error = 0xFFCC4444.toInt(),
        warn = 0xFFCCAA44.toInt(),
        ok = 0xFF44CC66.toInt(),
        isDark = true,
    )

    private fun legacyColors(): HomeColors = HomeColors(
        textPrimary = androidx.compose.ui.graphics.Color(0xFFF3F5F8),
        textSecondary = androidx.compose.ui.graphics.Color(0xFFAAB2BE),
        textFaint = androidx.compose.ui.graphics.Color(0x889EA7B4),
        accent = androidx.compose.ui.graphics.Color(0xFF9AC5FF),
        scrim = androidx.compose.ui.graphics.Color(0xFF0E1013),
        cardBackground = androidx.compose.ui.graphics.Color(0xE61D2430),
        outline = androidx.compose.ui.graphics.Color(0x66AAB2BE),
    )

    // ---- clockLabelForStyle ----

    @Test
    fun `minimal clock uppercases the time label`() {
        clockLabelForStyle("9:41", ClockStyle.MINIMAL) shouldBe "9:41"
        clockLabelForStyle("tue 9:41 am", ClockStyle.MINIMAL) shouldBe "TUE 9:41 AM"
    }

    @Test
    fun `non-minimal clock faces keep the label verbatim`() {
        clockLabelForStyle("9:41", ClockStyle.OUTLINE) shouldBe "9:41"
        clockLabelForStyle("9:41", ClockStyle.BOLD_CONDENSED) shouldBe "9:41"
        clockLabelForStyle("9:41", ClockStyle.CLASSIC) shouldBe "9:41"
    }

    // ---- glanceLabelForStyle ----

    @Test
    fun `minimal glance line uppercases date and accessories`() {
        glanceLabelForStyle("Tue, May 6 · 18°", ClockStyle.MINIMAL) shouldBe "TUE, MAY 6 · 18°"
    }

    @Test
    fun `non-minimal glance line keeps casing`() {
        glanceLabelForStyle("Tue, May 6", ClockStyle.BOLD_CONDENSED) shouldBe "Tue, May 6"
    }

    // ---- coerceIconSizeScale ----

    @Test
    fun `icon scale inside the envelope passes through`() {
        coerceIconSizeScale(1f) shouldBe 1f
        coerceIconSizeScale(1.5f) shouldBe 1.5f
        coerceIconSizeScale(0.5f) shouldBe 0.5f
    }

    @Test
    fun `icon scale outside the envelope clamps to the preference range`() {
        coerceIconSizeScale(2f) shouldBe 1.5f
        coerceIconSizeScale(0.1f) shouldBe 0.5f
        coerceIconSizeScale(Float.NaN) shouldBe 1f
    }

    // ---- applyThemeOverride ----

    @Test
    fun `null theme returns the base colors unchanged`() {
        val base = legacyColors()
        applyThemeOverride(base, null) shouldBe base
    }

    @Test
    fun `theme replaces scrim surface accent and text colors`() {
        val themed = applyThemeOverride(legacyColors(), sampleTheme())
        (themed.textPrimary == androidx.compose.ui.graphics.Color(0xFFEFF4F8)) shouldBe true
        (themed.textSecondary == androidx.compose.ui.graphics.Color(0xFF99AABB)) shouldBe true
        (themed.accent == androidx.compose.ui.graphics.Color(0xFF66CCFF)) shouldBe true
        (themed.scrim == androidx.compose.ui.graphics.Color(0x66000000)) shouldBe true
        (themed.cardBackground == androidx.compose.ui.graphics.Color(0xFF112233)) shouldBe true
        (themed.outline == androidx.compose.ui.graphics.Color(0xFF334455)) shouldBe true
    }

    @Test
    fun `themed badge uses accent and on-accent`() {
        val themed = applyThemeOverride(legacyColors(), sampleTheme())
        (themed.badge == androidx.compose.ui.graphics.Color(0xFF66CCFF)) shouldBe true
        (themed.onBadge == androidx.compose.ui.graphics.Color(0xFF001122)) shouldBe true
    }

    @Test
    fun `legacy badge colors are the unthemed defaults`() {
        val base = legacyColors()
        (base.badge == androidx.compose.ui.graphics.Color(0xFFC5424E)) shouldBe true
        (base.onBadge == androidx.compose.ui.graphics.Color.White) shouldBe true
    }
}
