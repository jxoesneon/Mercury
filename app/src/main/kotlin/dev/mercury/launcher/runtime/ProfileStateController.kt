package dev.mercury.launcher.runtime

import android.content.Context
import android.os.Build
import android.os.UserManager
import dev.mercury.launcher.core.backup.BackupProfile
import dev.mercury.launcher.core.profiles.ContextMode
import dev.mercury.launcher.core.profiles.ContextProfileConfig
import dev.mercury.launcher.core.profiles.PostureLayoutConfig
import dev.mercury.launcher.core.profiles.PrivateSpaceState
import dev.mercury.launcher.core.profiles.ProfileAndPostureEngine
import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.platform.android.ProfileScanner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Owns two kinds of profile state for the shell:
 *
 *  1. **Private Space** (@MER-PROF-02): detects the Android 15+ private profile via
 *     [UserManager.getUserType] and reports its quiet-mode lock state through
 *     [privateSpace] so [dev.mercury.launcher.core.profiles.PrivateSpacePolicy] can be
 *     applied by the UI layer.
 *  2. **Context profiles / postures** (@MER-PROF-01): builds a
 *     [ProfileAndPostureEngine] from stored [BackupProfile]s and switches the active
 *     [PostureLayoutConfig] when the display posture changes.
 *
 * All platform calls are guarded; on devices without private space the state simply
 * reports `hasPrivateProfile = false`.
 */
class ProfileStateController(
    private val context: Context,
    private val store: LauncherStateStore,
) {

    private val _privateSpace = MutableStateFlow(
        PrivateSpaceState(hasPrivateProfile = false, isLocked = true, entryPointHiddenWhenLocked = true),
    )
    val privateSpace: StateFlow<PrivateSpaceState> = _privateSpace.asStateFlow()

    private val _posture = MutableStateFlow(DisplayPosture.PHONE_PORTRAIT)
    val posture: StateFlow<DisplayPosture> = _posture.asStateFlow()

    /** Non-null only when the user has real context profiles configured. */
    private val _layout = MutableStateFlow<PostureLayoutConfig?>(null)
    val layout: StateFlow<PostureLayoutConfig?> = _layout.asStateFlow()

    /**
     * Id of the profile whose [PostureLayoutConfig] is currently active, or the
     * persisted selection when no engine exists. Used to route favorite edits.
     */
    val activeProfileId: String?
        get() = engine?.activeProfileId ?: store.activeProfileId.value

    private var engine: ProfileAndPostureEngine? = null

    /** Re-read stored profiles + platform private-space state. Safe to call from receivers. */
    fun refresh() {
        rebuildEngine()
        refreshPrivateSpace()
    }

    /**
     * Controller-owned refresh trigger for broadcast receivers and lifecycle
     * resume: re-reads the stored context profiles, rebuilds the posture engine,
     * and re-queries platform private-space/secondary-profile state. INTEGRATION
     * CONTRACT: call this (not a UI-layer hand-rolled refresh) from
     * `PROFILE_AVAILABLE`/`PROFILE_UNAVAILABLE`/`MANAGED_PROFILE_*` broadcasts —
     * [dev.mercury.launcher.receivers.SystemStateReceiver] already does.
     */
    fun refreshProfileStates() {
        refresh()
    }

    fun updatePosture(posture: DisplayPosture) {
        if (_posture.value == posture) return
        _posture.value = posture
        val e = engine ?: return
        runCatching {
            e.switchPosture(posture)
            _layout.value = if (store.profiles.value.isEmpty()) null else e.currentLayout()
        }
    }

    /**
     * Foldable-aware variant of [updatePosture]. WindowManager reports a folding
     * feature for both the inner and the cover display; [onCoverDisplay] marks the
     * small outer screen so the posture resolves to [DisplayPosture.FOLDABLE_COVER]
     * instead of [DisplayPosture.FOLDABLE_INNER] and cover-specific layouts apply.
     * ([DisplayPosture.DESKTOP_CONNECTED] has no signal source yet — pass it through
     * [updatePosture] directly when one exists.)
     */
    fun updatePosture(posture: DisplayPosture, onCoverDisplay: Boolean) {
        updatePosture(
            if (onCoverDisplay && posture == DisplayPosture.FOLDABLE_INNER) {
                DisplayPosture.FOLDABLE_COVER
            } else {
                posture
            },
        )
    }

    fun switchProfile(profileId: String): Boolean {
        val e = engine ?: return false
        val ok = runCatching { e.switchProfileById(profileId) }.getOrDefault(false)
        if (ok) {
            store.setActiveProfileId(profileId)
            _layout.value = if (store.profiles.value.isEmpty()) null else runCatching { e.currentLayout() }.getOrNull()
        }
        return ok
    }

    /**
     * Routes a favorites edit to the right store. While a context-profile
     * layout is active the home screen renders [PostureLayoutConfig]'s
     * favoriteKeys, so edits must land on the active [BackupProfile] in
     * [LauncherStateStore.profiles] — writing [LauncherStateStore.favorites]
     * would appear to do nothing. With no active layout the edit goes to the
     * global favorites list. Refreshes the engine afterwards so [layout]
     * reflects the change.
     */
    fun updateFavorites(transform: (List<String>) -> List<String>) {
        val profiles = store.profiles.value
        val target = profiles.firstOrNull { it.id == activeProfileId }
            ?: profiles.firstOrNull()
        if (_layout.value != null && target != null) {
            store.setProfiles(
                profiles.map {
                    if (it.id == target.id) {
                        it.copy(favoriteKeys = transform(it.favoriteKeys))
                    } else {
                        it
                    }
                },
            )
            refresh()
            return
        }
        store.setFavorites(transform(store.favorites.value))
    }

    private fun rebuildEngine() {
        val profiles = store.profiles.value
        if (profiles.isEmpty()) {
            engine = null
            _layout.value = null
            return
        }
        val configs = profiles.mapNotNull { it.toContextProfileConfig() }
        if (configs.isEmpty()) {
            engine = null
            _layout.value = null
            return
        }
        val startId = store.activeProfileId.value
            ?.takeIf { id -> configs.any { it.id == id } }
            ?: configs.first().id
        val e = runCatching {
            ProfileAndPostureEngine(configs, initialProfileId = startId, initialPosture = _posture.value)
        }.getOrNull()
        engine = e
        _layout.value = runCatching { e?.currentLayout() }.getOrNull()
    }

    private fun refreshPrivateSpace() {
        val userManager = runCatching { context.getSystemService(UserManager::class.java) }.getOrNull()
        if (userManager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            _privateSpace.value = PrivateSpaceState(
                hasPrivateProfile = false,
                isLocked = true,
                entryPointHiddenWhenLocked = true,
            )
            return
        }
        var hasPrivate = false
        var locked = true
        runCatching {
            for (handle in userManager.userProfiles.orEmpty()) {
                // Same resolver the catalog uses: LauncherUserInfo first, then the
                // hidden UserManager.getUserType fallback — private profiles can
                // report a null userType through LauncherUserInfo alone.
                val type = ProfileScanner.resolveUserType(context, handle) ?: continue
                if (type == USER_TYPE_PROFILE_PRIVATE) {
                    hasPrivate = true
                    locked = runCatching { userManager.isQuietModeEnabled(handle) }.getOrDefault(true)
                }
            }
        }
        _privateSpace.value = PrivateSpaceState(
            hasPrivateProfile = hasPrivate,
            isLocked = locked,
            entryPointHiddenWhenLocked = true,
        )
    }

    /**
     * [BackupProfile] only carries one (home) posture + favorites, but the
     * engine keys layouts by posture — a 1-entry [ContextProfileConfig.postureLayouts]
     * map makes `currentLayout()` resolve the SAME static layout forever and
     * foldable posture switching never engages. So the stored layout is expanded
     * across EVERY [DisplayPosture]: favorites/widgets/handedness are shared
     * (they are the only payload a backup profile carries), while grid density
     * follows each posture's default (cover/phone single column, unfolded/desktop
     * double — matching the `:core:profiles` convention). Posture switching then
     * genuinely re-resolves the layout, and the controller tracks posture state
     * independently via [updatePosture], fed from MainActivity's folding-state
     * input.
     */
    private fun BackupProfile.toContextProfileConfig(): ContextProfileConfig? {
        return runCatching {
            val handedness = store.handedness.value
            val widgets = store.widgetSlots.value
            ContextProfileConfig(
                id = id,
                name = name,
                mode = ContextMode.DEFAULT,
                postureLayouts = DisplayPosture.entries.associateWith { p ->
                    PostureLayoutConfig(
                        posture = p,
                        favoriteKeys = favoriteKeys,
                        columnCount = defaultColumnCount(p),
                        handedness = handedness,
                        widgetSlots = widgets,
                    )
                },
            )
        }.getOrNull()
    }

    private fun defaultColumnCount(posture: DisplayPosture): Int = when (posture) {
        DisplayPosture.FOLDABLE_INNER, DisplayPosture.DESKTOP_CONNECTED -> 2
        DisplayPosture.PHONE_PORTRAIT, DisplayPosture.FOLDABLE_COVER -> 1
    }

    companion object {
        /** `UserManager.USER_TYPE_PROFILE_PRIVATE` (constant value; API 35). */
        private const val USER_TYPE_PROFILE_PRIVATE = "android.os.usertype.profile.PRIVATE"

        /**
         * Maps live window/display state onto the base [DisplayPosture] fed to
         * [updatePosture]. The cover display wins over the generic
         * non-default-display desktop mapping; callers pass the result through
         * the two-arg [updatePosture] so a hinge on a narrow window still
         * resolves to [DisplayPosture.FOLDABLE_COVER].
         */
        fun resolveDevicePosture(
            hasHinge: Boolean,
            deskMode: Boolean,
            nonDefaultDisplay: Boolean,
            onCoverDisplay: Boolean,
        ): DisplayPosture = when {
            onCoverDisplay -> DisplayPosture.FOLDABLE_INNER
            deskMode || nonDefaultDisplay -> DisplayPosture.DESKTOP_CONNECTED
            !hasHinge -> DisplayPosture.PHONE_PORTRAIT
            else -> DisplayPosture.FOLDABLE_INNER
        }
    }
}
