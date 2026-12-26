package dev.mercury.launcher.domain.model

enum class ProfileType {
    PERSONAL,
    WORK,
    PRIVATE,
    CLONE,
}

enum class Handedness {
    RIGHT,
    LEFT,
}

enum class DisplayPosture {
    PHONE_PORTRAIT,
    FOLDABLE_COVER,
    FOLDABLE_INNER,
    DESKTOP_CONNECTED,
}

data class AppKey(
    val packageName: String,
    val activityName: String,
    val profileType: ProfileType = ProfileType.PERSONAL,
) {
    init {
        require(packageName.isNotBlank()) { "packageName must not be blank" }
        require(activityName.isNotBlank()) { "activityName must not be blank" }
    }

    fun toCanonicalId(): String = "$packageName/$activityName#${profileType.name}"

    companion object {
        fun parse(canonicalId: String): AppKey {
            val hashIdx = canonicalId.lastIndexOf('#')
            val slashIdx = canonicalId.indexOf('/')
            require(slashIdx > 0 && hashIdx > slashIdx + 1 && hashIdx < canonicalId.lastIndex) {
                "Invalid canonical AppKey: $canonicalId"
            }
            val pkg = canonicalId.substring(0, slashIdx)
            val act = canonicalId.substring(slashIdx + 1, hashIdx)
            val profileName = canonicalId.substring(hashIdx + 1)
            val profile = ProfileType.entries.firstOrNull { it.name == profileName }
                ?: throw IllegalArgumentException("Unknown ProfileType: $profileName")
            return AppKey(pkg, act, profile)
        }
    }
}

data class AppEntry(
    val key: AppKey,
    val label: String,
    val customLabel: String? = null,
    val isHidden: Boolean = false,
    val isArchived: Boolean = false,
    val isSystemApp: Boolean = false,
    val launchCount: Int = 0,
    val lastLaunchedEpochMs: Long = 0L,
) {
    init {
        require(label.isNotBlank()) { "label must not be blank" }
        require(launchCount >= 0) { "launchCount must be non-negative" }
        require(lastLaunchedEpochMs >= 0L) { "lastLaunchedEpochMs must be non-negative" }
    }

    val effectiveLabel: String
        get() = customLabel?.takeIf { it.isNotBlank() } ?: label
}

data class PopupFolder(
    val id: String,
    val name: String,
    val appKeys: List<String> = emptyList(),
    val hideMembersFromAllApps: Boolean = false,
    val widgetIds: List<Int> = emptyList(),
) {
    init {
        require(id.isNotBlank()) { "folder id must not be blank" }
        require(name.isNotBlank()) { "folder name must not be blank" }
    }
}

data class WidgetSlot(
    val appWidgetId: Int,
    val providerComponent: String,
    val minWidthDp: Int,
    val minHeightDp: Int,
    val pageIndex: Int = 0,
    val columnSpan: Int = 1,
    val rowSpan: Int = 1,
) {
    init {
        require(appWidgetId >= 0) { "appWidgetId must be non-negative" }
        require(providerComponent.isNotBlank()) { "providerComponent must not be blank" }
        require(minWidthDp > 0 && minHeightDp > 0) { "widget dimensions must be positive" }
        require(pageIndex >= 0) { "pageIndex must be non-negative" }
        require(columnSpan > 0 && rowSpan > 0) { "widget spans must be positive" }
    }
}

enum class ContextMode {
    DEFAULT,
    WORK,
    FOCUS,
    SLEEP,
    TRAVEL,
}

/** Layout for one display posture inside a context profile. */
data class PostureLayoutConfig(
    val posture: DisplayPosture,
    val favoriteKeys: List<String>,
    val columnCount: Int = 1,
    val handedness: Handedness = Handedness.RIGHT,
    val widgetSlots: List<WidgetSlot> = emptyList(),
) {
    init {
        require(columnCount in 1..4) { "columnCount must be in 1..4" }
    }
}

/** Complete switchable context profile, including every posture-specific layout. */
data class ContextProfileConfig(
    val id: String,
    val name: String,
    val mode: ContextMode,
    val postureLayouts: Map<DisplayPosture, PostureLayoutConfig>,
    val triggerTag: String? = null,
) {
    init {
        require(id.isNotBlank()) { "profile id must not be blank" }
        require(name.isNotBlank()) { "profile name must not be blank" }
        require(postureLayouts.isNotEmpty()) { "postureLayouts must not be empty" }
    }
}

data class WallpaperPalette(
    val primaryArgb: Int,
    val secondaryArgb: Int,
    val tertiaryArgb: Int,
    val supportsDarkText: Boolean,
    val supportsDarkTheme: Boolean,
)

enum class NotificationPriority {
    LOW,
    DEFAULT,
    HIGH,
    URGENT,
}

data class NotificationItem(
    val id: String,
    val packageName: String,
    val title: String,
    val text: String,
    val timestampEpochMs: Long,
    val isOngoing: Boolean = false,
    val isSensitiveRedacted: Boolean = false,
    val hasReplyAction: Boolean = false,
    val priority: NotificationPriority = NotificationPriority.DEFAULT,
) {
    init {
        require(id.isNotBlank()) { "notification id must not be blank" }
        require(packageName.isNotBlank()) { "packageName must not be blank" }
        require(timestampEpochMs >= 0L) { "timestampEpochMs must be non-negative" }
    }
}

/**
 * Active media-session snapshot backing the home media card. [trackTitle] and
 * [artist] are nullable because a session can be live before metadata arrives
 * (or the player may publish none); [appPackageName] identifies the player app
 * so the card can deep-link back into it.
 */
data class MediaControlState(
    val trackTitle: String?,
    val artist: String?,
    val appPackageName: String,
    val isPlaying: Boolean,
) {
    init {
        require(appPackageName.isNotBlank()) { "appPackageName must not be blank" }
    }
}

/**
 * Per-app usage totals feeding the digital-wellbeing surfaces. All minute
 * fields are durations in minutes; [minutesToday] is the current-day total
 * while [minutesWeek] covers the trailing seven-day window including today.
 */
data class UsageStatEntry(
    val packageName: String,
    val minutesToday: Int,
    val minutesWeek: Int,
    val launchCount: Int,
) {
    init {
        require(packageName.isNotBlank()) { "packageName must not be blank" }
        require(minutesToday >= 0) { "minutesToday must be non-negative" }
        require(minutesWeek >= 0) { "minutesWeek must be non-negative" }
        require(launchCount >= 0) { "launchCount must be non-negative" }
    }
}

/**
 * Launcher-pinned shortcut (direct dial, deep link, etc.) scoped to an Android
 * user profile. [label] may be blank while a pinned shortcut's title is still
 * resolving, so only the identity fields are validated.
 */
data class PinnedShortcutEntry(
    val shortcutId: String,
    val packageName: String,
    val label: String,
    val profileType: ProfileType,
) {
    init {
        require(shortcutId.isNotBlank()) { "shortcutId must not be blank" }
        require(packageName.isNotBlank()) { "packageName must not be blank" }
    }
}
