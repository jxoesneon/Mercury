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
) {
    init {
        require(appWidgetId >= 0) { "appWidgetId must be non-negative" }
        require(providerComponent.isNotBlank()) { "providerComponent must not be blank" }
        require(minWidthDp > 0 && minHeightDp > 0) { "widget dimensions must be positive" }
        require(pageIndex >= 0) { "pageIndex must be non-negative" }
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
