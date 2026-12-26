package dev.mercury.launcher.domain.model

/**
 * Persistent notification triage rules mirrored by core:notifications
 * and the backup v1 schema. Kept in domain so settings storage and
 * backup mapping stay Android-free.
 */
data class NotificationRulesPreference(
    val digestIntervalMinutes: Int = 360,
    val whitelistMode: Boolean = false,
    val whitelistedPackages: Set<String> = emptySet(),
    val mutedPackages: Set<String> = emptySet(),
    val showMinimalBadgesOnly: Boolean = false,
) {
    init {
        require(digestIntervalMinutes in 15..1440) { "digestIntervalMinutes must be in 15..1440" }
    }
}

/**
 * Persistent Usage Breaker / wellbeing policy mirrored by core:wellbeing
 * and the backup v1 schema.
 */
data class WellbeingPreference(
    val enabled: Boolean = false,
    val gentleNudgeMinutes: Int = 15,
    val strictLaunchDelaySeconds: Int = 0,
    val strictPackages: Set<String> = emptySet(),
    val quietStartHour: Int = 22,
    val quietEndHour: Int = 7,
) {
    init {
        require(gentleNudgeMinutes in 1..480) { "gentleNudgeMinutes must be in 1..480" }
        require(strictLaunchDelaySeconds in 0..120) { "strictLaunchDelaySeconds must be in 0..120" }
        require(quietStartHour in 0..23 && quietEndHour in 0..23) { "quiet hours must be in 0..23" }
    }

    /** Equal start/end hours mean quiet all day rather than a zero-length range. */
    fun isQuietHour(hourOfDay: Int): Boolean {
        require(hourOfDay in 0..23) { "hourOfDay must be in 0..23" }
        if (quietStartHour == quietEndHour) return true
        return if (quietStartHour < quietEndHour) {
            hourOfDay in quietStartHour until quietEndHour
        } else {
            hourOfDay >= quietStartHour || hourOfDay < quietEndHour
        }
    }
}

/**
 * Persistable custom "!bang" web provider. Mirrors core:search SearchBang
 * without pulling search internals into domain.
 */
data class SearchBangPreference(
    val trigger: String,
    val name: String,
    val urlTemplate: String,
) {
    init {
        require(trigger.startsWith("!") && trigger.length > 1) { "trigger must start with !" }
        require(name.isNotBlank()) { "name must not be blank" }
        // Templates without {q} are legitimate static-bookmark bangs: query
        // substitution is a no-op and the template itself is the destination.
        require(urlTemplate.isNotBlank()) { "urlTemplate must not be blank" }
    }
}

/** Per-app icon override ("Icon Assistant") that survives icon-pack switches. */
data class IconOverridePreference(
    val packPackage: String,
    val drawableName: String,
) {
    init {
        require(packPackage.isNotBlank()) { "packPackage must not be blank" }
        require(drawableName.isNotBlank()) { "drawableName must not be blank" }
    }
}

/** Icon-pack selection plus persistent per-app overrides and theming flags. */
data class IconPackPreference(
    val activePackPackage: String? = null,
    val perAppOverrides: Map<String, IconOverridePreference> = emptyMap(),
    val monochromeEnabled: Boolean = false,
    val monochromeOptOutPackages: Set<String> = emptySet(),
) {
    init {
        require(activePackPackage == null || activePackPackage.isNotBlank()) {
            "activePackPackage must be null or non-blank"
        }
    }
}

/** Android 15/16 Private Space visibility and lock state. */
data class PrivateSpacePreference(
    val hasPrivateProfile: Boolean = false,
    val isLocked: Boolean = false,
    val entryPointHiddenWhenLocked: Boolean = true,
)

/**
 * Persistent home-screen configuration: ordered favorites (canonical
 * [AppKey] ids), popup folders, hidden/renamed apps, and widget slots.
 */
data class HomeConfiguration(
    val favoriteKeys: List<String> = emptyList(),
    val folders: List<PopupFolder> = emptyList(),
    val hiddenAppKeys: Set<String> = emptySet(),
    val renamedApps: Map<String, String> = emptyMap(),
    val widgetSlots: List<WidgetSlot> = emptyList(),
) {
    init {
        require(favoriteKeys.all { it.isNotBlank() }) { "favoriteKeys must not contain blank entries" }
        require(hiddenAppKeys.all { it.isNotBlank() }) { "hiddenAppKeys must not contain blank entries" }
    }
}

/**
 * Aggregate, Android-free launcher preference snapshot. Engines consume
 * slices of this; persistence and backup lanes serialize it.
 */
data class LauncherPreferences(
    val handedness: Handedness = Handedness.RIGHT,
    val home: HomeConfiguration = HomeConfiguration(),
    val notificationRules: NotificationRulesPreference = NotificationRulesPreference(),
    val wellbeing: WellbeingPreference = WellbeingPreference(),
    val searchBangs: List<SearchBangPreference> = emptyList(),
    val iconPack: IconPackPreference = IconPackPreference(),
    val activeProfileId: String = "default",
    val activePosture: DisplayPosture = DisplayPosture.PHONE_PORTRAIT,
    val privateSpace: PrivateSpacePreference = PrivateSpacePreference(),
    val profiles: List<ContextProfileConfig> = emptyList(),
    /**
     * Theme config, or null when the backup/source carries no theme
     * information — importers must not overwrite the user's current theme
     * with defaults in that case. Mercury-authored exports always set this.
     */
    val theme: ThemePreference? = null,
) {
    init {
        require(activeProfileId.isNotBlank()) { "activeProfileId must not be blank" }
        val triggers = searchBangs.map { it.trigger.lowercase() }
        require(triggers.size == triggers.toSet().size) { "searchBang triggers must be unique" }
    }
}

/** Shape every launcher icon is normalized onto, Niagara-style. */
enum class IconShape {
    SQUIRCLE,
    CIRCLE,
    ROUNDED_SQUARE,
    TEARDROP,
    HEXAGON,
}

/** Digital clock face variants for the home top area. */
enum class ClockStyle {
    /** Thin geometric outline digits — Mercury's original face. */
    OUTLINE,

    /** Heavy condensed digits — Niagara's signature face. */
    BOLD_CONDENSED,

    /** Regular-weight modern digits. */
    CLASSIC,

    /** Small uppercase time text, minimal presence. */
    MINIMAL,
}

/** Color theme provenance. */
enum class ColorMode {
    /** Follow wallpaper-derived palette (Material You style). */
    WALLPAPER,

    /** Fixed neutral dark theme. */
    DARK,

    /** Fixed neutral light theme. */
    LIGHT,
}

/**
 * Theme and icon-appearance configuration — the user-facing "look" of the
 * launcher. Persisted via the store and the backup schema.
 *
 * @param iconShape shape every icon is normalized onto
 * @param iconSizePercent scale of icons relative to the row, 50..150
 * @param normalizeUnthemed when true, icons with no pack coverage are
 *   reshaped onto a generated shaped backplate instead of shown raw
 * @param colorMode accent/palette provenance
 * @param themeColorOverride ARGB accent overriding the wallpaper-derived one
 * @param fontId typeface selection: "system", "bundled:<name>", or "dl:<name>"
 * @param clockStyle home clock face
 */
data class ThemePreference(
    val iconShape: IconShape = IconShape.SQUIRCLE,
    val iconSizePercent: Int = 100,
    val normalizeUnthemed: Boolean = true,
    val colorMode: ColorMode = ColorMode.WALLPAPER,
    val themeColorOverride: Int? = null,
    val fontId: String = "system",
    val clockStyle: ClockStyle = ClockStyle.OUTLINE,
) {
    init {
        require(iconSizePercent in 50..150) { "iconSizePercent must be in 50..150" }
        require(fontId.isNotBlank()) { "fontId must not be blank" }
    }
}
