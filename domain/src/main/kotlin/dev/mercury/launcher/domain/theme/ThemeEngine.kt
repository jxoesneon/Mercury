package dev.mercury.launcher.domain.theme

import dev.mercury.launcher.domain.model.ColorMode
import dev.mercury.launcher.domain.model.ThemePreference
import dev.mercury.launcher.domain.model.WallpaperPalette

/**
 * Flat, fully-resolved color scheme: every color a packed ARGB int with
 * opaque alpha, ready for the app lane to hand to Compose or views. All
 * resolution logic lives in [ThemeEngine]; this class carries no behavior.
 */
data class ResolvedTheme(
    val background: Int,
    val surface: Int,
    val surfaceVariant: Int,
    val accent: Int,
    val onAccent: Int,
    val accentContainer: Int,
    val onAccentContainer: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val scrim: Int,
    val success: Int,
    val warning: Int,
    val error: Int,
    val isDark: Boolean,
)

/**
 * Android-free theme resolution engine. Combines a [ThemePreference], an
 * optional wallpaper-derived [WallpaperPalette], and the system dark flag
 * into a [ResolvedTheme] of concrete ARGB colors.
 *
 * Resolution rules:
 *  - [ColorMode.DARK]/[ColorMode.LIGHT] are the fixed signature palettes;
 *    surfaces and text are exact constants.
 *  - [ColorMode.WALLPAPER] seeds tonal generation from the wallpaper palette
 *    when present, falling back to the Ciel signature seed #63D8EC (ice cyan
 *    on void #0B0916); dark/light follows the palette's own dark-support flag
 *    when present, else [systemDark].
 *  - [ThemePreference.themeColorOverride], when non-null, replaces the accent
 *    seed in every mode: the accent becomes the override color itself and the
 *    container/on-colors are generated tonally from it.
 */
object ThemeEngine {

    /** Ciel signature ice-cyan accent, shared by every mode. */
    const val SIGNATURE_ACCENT: Int = 0xFF63D8EC.toInt()

    /** Ciel signature void background of the fixed dark theme. */
    const val SIGNATURE_DARK_BACKGROUND: Int = 0xFF0B0916.toInt()

    const val SUCCESS: Int = 0xFF7BE3B0.toInt()
    const val WARNING: Int = 0xFFF2C879.toInt()
    const val ERROR: Int = 0xFFE8465F.toInt()
    const val SCRIM: Int = 0x99000000.toInt()

    /** Light-mode dimming layer: keeps light themes legible without darkening. */
    const val LIGHT_SCRIM: Int = 0x99F4F2FA.toInt()

    fun resolve(
        themePref: ThemePreference,
        wallpaperPalette: WallpaperPalette?,
        systemDark: Boolean,
    ): ResolvedTheme {
        val isDark = when (themePref.colorMode) {
            ColorMode.DARK -> true
            ColorMode.LIGHT -> false
            ColorMode.WALLPAPER -> wallpaperPalette?.supportsDarkTheme ?: systemDark
        }
        val override = themePref.themeColorOverride
        return when (themePref.colorMode) {
            ColorMode.DARK -> fixedDark(override)
            ColorMode.LIGHT -> fixedLight(override)
            ColorMode.WALLPAPER -> {
                val seed = override ?: wallpaperPalette?.primaryArgb ?: SIGNATURE_ACCENT
                tonal(seed, isDark, accentIsExactOverride = override != null)
            }
        }
    }

    /** Fixed dark signature palette; surfaces/text are exact Ciel constants. */
    private fun fixedDark(override: Int?): ResolvedTheme {
        val accentColors = accentColors(
            seed = override ?: SIGNATURE_ACCENT,
            isDark = true,
            exactAccent = override,
            fallbackAccent = SIGNATURE_ACCENT,
            fallbackContainer = 0xFF124150.toInt(),
            fallbackOnContainer = 0xFFCFF2FA.toInt(),
            fallbackOnAccent = 0xFF062832.toInt(),
        )
        return ResolvedTheme(
            background = SIGNATURE_DARK_BACKGROUND,
            surface = 0xFF241A3E.toInt(),
            surfaceVariant = 0xFF322552.toInt(),
            accent = accentColors.accent,
            onAccent = accentColors.onAccent,
            accentContainer = accentColors.accentContainer,
            onAccentContainer = accentColors.onAccentContainer,
            textPrimary = 0xFFEEF4FB.toInt(),
            textSecondary = 0xFF9A93C9.toInt(),
            scrim = SCRIM,
            success = SUCCESS,
            warning = WARNING,
            error = ERROR,
            isDark = true,
        )
    }

    /** Neutral light counterpart of the signature palette, same accent. */
    private fun fixedLight(override: Int?): ResolvedTheme {
        val accentColors = accentColors(
            seed = override ?: SIGNATURE_ACCENT,
            isDark = false,
            exactAccent = override,
            fallbackAccent = SIGNATURE_ACCENT,
            fallbackContainer = 0xFFC9F0F8.toInt(),
            fallbackOnContainer = 0xFF0A3542.toInt(),
            fallbackOnAccent = 0xFF06232B.toInt(),
        )
        return ResolvedTheme(
            background = 0xFFF4F2FA.toInt(),
            surface = 0xFFFFFFFF.toInt(),
            surfaceVariant = 0xFFE6E1F0.toInt(),
            accent = accentColors.accent,
            onAccent = accentColors.onAccent,
            accentContainer = accentColors.accentContainer,
            onAccentContainer = accentColors.onAccentContainer,
            textPrimary = 0xFF161221.toInt(),
            textSecondary = 0xFF5C5578.toInt(),
            scrim = LIGHT_SCRIM,
            success = SUCCESS,
            warning = WARNING,
            error = ERROR,
            isDark = false,
        )
    }

    /**
     * Wallpaper-seeded tonal scheme. Surfaces and text are generated from the
     * seed hue at fixed lightness levels with low chroma (neutral-ish, tinted
     * by the wallpaper); the accent family carries the full seed chroma.
     */
    private fun tonal(seed: Int, isDark: Boolean, accentIsExactOverride: Boolean): ResolvedTheme {
        val oklch = TonalEngine.srgbToOklch(seed)
        val hue = oklch.hueDegrees
        val chroma = oklch.chroma

        fun tone(lightness: Double, chromaScale: Double): Int =
            TonalEngine.oklchToSrgb(lightness, chroma * chromaScale, hue)

        val accentColors = accentColors(
            seed = seed,
            isDark = isDark,
            exactAccent = if (accentIsExactOverride) seed.withOpaqueAlpha() else null,
            fallbackAccent = tone(if (isDark) 0.72 else 0.55, 1.0),
            fallbackContainer = tone(if (isDark) 0.32 else 0.88, 0.55),
            fallbackOnContainer = tone(if (isDark) 0.9 else 0.22, 0.4),
            fallbackOnAccent = tone(if (isDark) 0.12 else 0.98, 0.2),
        )
        return if (isDark) {
            ResolvedTheme(
                background = tone(0.14, 0.25),
                surface = tone(0.2, 0.3),
                surfaceVariant = tone(0.28, 0.4),
                accent = accentColors.accent,
                onAccent = accentColors.onAccent,
                accentContainer = accentColors.accentContainer,
                onAccentContainer = accentColors.onAccentContainer,
                textPrimary = tone(0.93, 0.1),
                textSecondary = tone(0.72, 0.15),
                scrim = SCRIM,
                success = SUCCESS,
                warning = WARNING,
                error = ERROR,
                isDark = true,
            )
        } else {
            ResolvedTheme(
                background = tone(0.97, 0.08),
                surface = tone(0.94, 0.12),
                surfaceVariant = tone(0.88, 0.25),
                accent = accentColors.accent,
                onAccent = accentColors.onAccent,
                accentContainer = accentColors.accentContainer,
                onAccentContainer = accentColors.onAccentContainer,
                textPrimary = tone(0.18, 0.1),
                textSecondary = tone(0.42, 0.15),
                scrim = LIGHT_SCRIM,
                success = SUCCESS,
                warning = WARNING,
                error = ERROR,
                isDark = false,
            )
        }
    }

    private data class AccentColors(
        val accent: Int,
        val onAccent: Int,
        val accentContainer: Int,
        val onAccentContainer: Int,
    )

    /**
     * Resolves the accent family. Without an override the fixed-mode fallback
     * constants / tonal tones are used verbatim; with an override the accent
     * is exactly the override color and its companions are generated tonally
     * from the override seed at the mode's lightness levels.
     */
    private fun accentColors(
        seed: Int,
        isDark: Boolean,
        exactAccent: Int?,
        fallbackAccent: Int,
        fallbackContainer: Int,
        fallbackOnContainer: Int,
        fallbackOnAccent: Int,
    ): AccentColors {
        if (exactAccent == null) {
            return AccentColors(
                accent = fallbackAccent,
                onAccent = fallbackOnAccent,
                accentContainer = fallbackContainer,
                onAccentContainer = fallbackOnContainer,
            )
        }
        val oklch = TonalEngine.srgbToOklch(seed)
        fun tone(lightness: Double, chromaScale: Double): Int =
            TonalEngine.oklchToSrgb(lightness, oklch.chroma * chromaScale, oklch.hueDegrees)
        return AccentColors(
            accent = exactAccent,
            onAccent = tone(if (isDark) 0.12 else 0.98, 0.2),
            accentContainer = tone(if (isDark) 0.32 else 0.88, 0.55),
            onAccentContainer = tone(if (isDark) 0.9 else 0.22, 0.4),
        )
    }

    private fun Int.withOpaqueAlpha(): Int = this or (0xFF shl 24)
}
