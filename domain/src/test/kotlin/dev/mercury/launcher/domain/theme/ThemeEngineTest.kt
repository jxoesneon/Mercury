package dev.mercury.launcher.domain.theme

import dev.mercury.launcher.domain.model.ColorMode
import dev.mercury.launcher.domain.model.ThemePreference
import dev.mercury.launcher.domain.model.WallpaperPalette
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

class ThemeEngineTest {

    private val wallpaper = WallpaperPalette(
        primaryArgb = 0xFF7A4FE0.toInt(),
        secondaryArgb = 0xFF4FE07A.toInt(),
        tertiaryArgb = 0xFFE04F7A.toInt(),
        supportsDarkText = false,
        supportsDarkTheme = true,
    )

    private fun pref(
        mode: ColorMode,
        override: Int? = null,
    ) = ThemePreference(colorMode = mode, themeColorOverride = override)

    @Test
    fun `dark fixed mode resolves to the exact Ciel signature palette`() {
        val resolved = ThemeEngine.resolve(pref(ColorMode.DARK), null, systemDark = false)
        resolved.background shouldBe 0xFF0B0916.toInt()
        resolved.surface shouldBe 0xFF241A3E.toInt()
        resolved.accent shouldBe 0xFF63D8EC.toInt()
        resolved.textPrimary shouldBe 0xFFEEF4FB.toInt()
        resolved.textSecondary shouldBe 0xFF9A93C9.toInt()
        resolved.success shouldBe 0xFF7BE3B0.toInt()
        resolved.warning shouldBe 0xFFF2C879.toInt()
        resolved.error shouldBe 0xFFE8465F.toInt()
        resolved.isDark shouldBe true
    }

    @Test
    fun `light fixed mode resolves with same accent and light surfaces`() {
        val resolved = ThemeEngine.resolve(pref(ColorMode.LIGHT), null, systemDark = true)
        resolved.accent shouldBe 0xFF63D8EC.toInt()
        resolved.isDark shouldBe false
        // Light background must be genuinely light.
        TonalEngine.relativeLuminance(resolved.background) shouldBeGreaterThan 0.8
    }

    @Test
    fun `wallpaper mode without palette falls back to signature seed`() {
        val dark = ThemeEngine.resolve(pref(ColorMode.WALLPAPER), null, systemDark = true)
        dark.isDark shouldBe true
        val light = ThemeEngine.resolve(pref(ColorMode.WALLPAPER), null, systemDark = false)
        light.isDark shouldBe false
        // Fallback accent hue should approximate the signature cyan hue.
        val accentHue = TonalEngine.srgbToOklch(dark.accent).hueDegrees
        val seedHue = TonalEngine.srgbToOklch(ThemeEngine.SIGNATURE_ACCENT).hueDegrees
        var delta = kotlin.math.abs(accentHue - seedHue) % 360.0
        if (delta > 180.0) delta = 360.0 - delta
        delta shouldBeGreaterThan -1.0 // sanity, delta is non-negative
        (delta < 8.0) shouldBe true
    }

    @Test
    fun `wallpaper mode uses palette seed and palette dark decision when present`() {
        val resolved = ThemeEngine.resolve(pref(ColorMode.WALLPAPER), wallpaper, systemDark = false)
        resolved.isDark shouldBe true // palette.supportsDarkTheme wins over systemDark=false
        val accentHue = TonalEngine.srgbToOklch(resolved.accent).hueDegrees
        val seedHue = TonalEngine.srgbToOklch(wallpaper.primaryArgb).hueDegrees
        var delta = kotlin.math.abs(accentHue - seedHue) % 360.0
        if (delta > 180.0) delta = 360.0 - delta
        (delta < 8.0) shouldBe true
    }

    @Test
    fun `theme color override wins in every mode`() {
        val override = 0xFFFF5500.toInt()
        for (mode in ColorMode.entries) {
            val resolved = ThemeEngine.resolve(pref(mode, override), wallpaper, systemDark = true)
            resolved.accent shouldBe override
        }
        // And without an override the accent must differ from it.
        val plain = ThemeEngine.resolve(pref(ColorMode.DARK), wallpaper, systemDark = true)
        plain.accent shouldNotBe override
    }

    @Test
    fun `text on background passes contrast sanity in all modes`() {
        val cases = listOf(
            Triple(pref(ColorMode.DARK), null, true),
            Triple(pref(ColorMode.DARK), null, false),
            Triple(pref(ColorMode.LIGHT), null, true),
            Triple(pref(ColorMode.WALLPAPER), null, true),
            Triple(pref(ColorMode.WALLPAPER), null, false),
            Triple(pref(ColorMode.WALLPAPER), wallpaper, true),
            Triple(pref(ColorMode.WALLPAPER), wallpaper, false),
        )
        for ((preference, palette, systemDark) in cases) {
            val resolved = ThemeEngine.resolve(preference, palette, systemDark)
            val contrast = TonalEngine.contrastRatio(resolved.textPrimary, resolved.background)
            contrast shouldBeGreaterThan 4.0
            val secondaryContrast = TonalEngine.contrastRatio(resolved.textSecondary, resolved.background)
            secondaryContrast shouldBeGreaterThan 2.5
        }
    }

    @Test
    fun `every resolved color is opaque`() {
        val resolved = ThemeEngine.resolve(pref(ColorMode.WALLPAPER), wallpaper, systemDark = true)
        val colors = listOf(
            resolved.background, resolved.surface, resolved.surfaceVariant,
            resolved.accent, resolved.onAccent, resolved.accentContainer,
            resolved.onAccentContainer, resolved.textPrimary, resolved.textSecondary,
        )
        for (color in colors) {
            (color ushr 24) shouldBe 0xFF
        }
        // Scrim is intentionally translucent.
        (resolved.scrim ushr 24) shouldBe 0x99
    }
}
