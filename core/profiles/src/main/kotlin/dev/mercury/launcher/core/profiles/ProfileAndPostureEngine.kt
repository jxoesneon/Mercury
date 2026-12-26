package dev.mercury.launcher.core.profiles

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.Handedness
import dev.mercury.launcher.domain.model.ProfileType
import dev.mercury.launcher.domain.model.WidgetSlot

typealias ContextMode = dev.mercury.launcher.domain.model.ContextMode
typealias PostureLayoutConfig = dev.mercury.launcher.domain.model.PostureLayoutConfig
typealias ContextProfileConfig = dev.mercury.launcher.domain.model.ContextProfileConfig

class ProfileAndPostureEngine(
    private val profiles: List<ContextProfileConfig>,
    initialProfileId: String,
    initialPosture: DisplayPosture = DisplayPosture.PHONE_PORTRAIT,
) {
    init {
        require(profiles.isNotEmpty()) { "profiles must not be empty" }
        require(profiles.any { it.id == initialProfileId }) { "initialProfileId not found" }
    }

    var activeProfileId: String = initialProfileId
        private set

    var activePosture: DisplayPosture = initialPosture
        private set

    fun switchPosture(posture: DisplayPosture): PostureLayoutConfig {
        activePosture = posture
        return currentLayout()
    }

    fun switchProfileById(profileId: String): Boolean {
        if (profiles.none { it.id == profileId }) return false
        activeProfileId = profileId
        return true
    }

    fun applyTrigger(triggerTag: String): Boolean {
        val matched = profiles.firstOrNull { it.triggerTag == triggerTag } ?: return false
        activeProfileId = matched.id
        return true
    }

    fun currentLayout(): PostureLayoutConfig {
        val profile = profiles.first { it.id == activeProfileId }
        return profile.postureLayouts[activePosture]
            ?: profile.postureLayouts[DisplayPosture.PHONE_PORTRAIT]
            ?: profile.postureLayouts.values.first()
    }
}

data class PrivateSpaceState(
    val hasPrivateProfile: Boolean,
    val isLocked: Boolean,
    val entryPointHiddenWhenLocked: Boolean,
)

data class PrivateSpaceProjection(
    val visibleApps: List<AppEntry>,
    val showPrivateSpaceEntryPoint: Boolean,
)

object PrivateSpacePolicy {
    fun filterApps(apps: List<AppEntry>, state: PrivateSpaceState): PrivateSpaceProjection {
        val visible = if (state.isLocked) {
            apps.filterNot { it.key.profileType == ProfileType.PRIVATE }
        } else {
            apps
        }
        val showEntry = state.hasPrivateProfile && !(state.isLocked && state.entryPointHiddenWhenLocked)
        return PrivateSpaceProjection(
            visibleApps = visible,
            showPrivateSpaceEntryPoint = showEntry,
        )
    }
}
