package dev.mercury.launcher.ui

import dev.mercury.launcher.domain.model.ClockStyle

/**
 * UI-layer mirror of the domain `ResolvedTheme` contract (flat ARGB ints).
 *
 * MAPPING SEAM FOR THE INTEGRATOR: the domain lane is building a
 * `dev.mercury.launcher.domain.model.theme.ResolvedTheme` data class with the
 * same flat-ARGB shape. When that type lands, this class is structurally
 * identical, so either:
 *  - construct `UiTheme` field-by-field from the domain type (a one-line
 *    copy per field, no logic), or
 *  - swap the parameter types of [MercuryHomeScreen], [AppPopupSheet] and
 *    [NotificationDigestSheet] over to the domain type wholesale — every
 *    consumer in this module reads only the fields declared here.
 *
 * @param background root surface behind everything (wallpaper fallback)
 * @param surface card/popup/sheet surface color
 * @param surfaceVariant lower-emphasis surface, also used for outlines
 * @param accent primary accent (rail highlight, badges, active affordances)
 * @param onAccent content color on top of [accent]
 * @param accentContainer tinted container behind accented content
 * @param onAccentContainer content color on top of [accentContainer]
 * @param textPrimary primary content text
 * @param textSecondary secondary/hint text
 * @param scrim wallpaper dimming layer behind the home content
 * @param error destructive/error emphasis
 * @param warn warning emphasis
 * @param ok success emphasis
 * @param isDark whether the resolved palette is dark (contrast hint)
 */
data class UiTheme(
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
    val error: Int,
    val warn: Int,
    val ok: Int,
    val isDark: Boolean,
)

/**
 * Clamps the integrator-supplied icon scale (`ThemePreference.iconSizePercent
 * / 100f`) to the persisted 50..150 percent envelope. Values outside the
 * envelope cannot produce pathological row layouts even if a stale or
 * hand-edited preference slips past the domain validation.
 */
internal fun coerceIconSizeScale(scale: Float): Float =
    if (scale.isNaN()) 1f else scale.coerceIn(0.5f, 1.5f)

/**
 * Clock-face label transform: only the MINIMAL face re-cases the time text
 * (small uppercase presentation); every other face renders the host-supplied
 * label verbatim.
 */
internal fun clockLabelForStyle(label: String, style: ClockStyle): String =
    when (style) {
        ClockStyle.MINIMAL -> label.uppercase()
        else -> label
    }

/**
 * At-a-glance accessory-line transform consistent with [clockLabelForStyle]:
 * the MINIMAL face uppercases the date/weather line and its accessories for
 * the low-key uniform-caps look; other faces keep the host's casing.
 */
internal fun glanceLabelForStyle(label: String, style: ClockStyle): String =
    when (style) {
        ClockStyle.MINIMAL -> label.uppercase()
        else -> label
    }
