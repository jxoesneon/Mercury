package dev.mercury.launcher.platform.android

import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.core.content.ContextCompat
import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.ProfileType
import dev.mercury.launcher.domain.port.AppCatalogPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Snapshot of one Android user/profile that the launcher can see.
 */
data class ProfileDescriptor(
    val handle: UserHandle,
    val serialNumber: Long,
    val type: ProfileType,
    val isSelf: Boolean,
    val isQuietMode: Boolean,
    val isUnlocked: Boolean,
    val isRunning: Boolean,
    /**
     * False when [type] is the fail-closed WORK fallback rather than a resolved
     * platform type — quiet profiles in this state must not expose apps, since
     * an unresolved type could be a locked private profile.
     */
    val typeKnown: Boolean = true,
)

/**
 * Reads Android user/profile state through [UserManager]. Every framework call is
 * fail-closed: when the platform refuses (hidden API, missing permission, OEM
 * quirk) the helper reports PERSONAL/self-only defaults rather than crashing.
 */
class ProfileScanner(
    private val context: Context,
    private val userTypeResolver: (UserHandle) -> String? = { handle ->
        resolveUserType(context, handle)
    },
    private val quietModeProbe: (UserHandle) -> Boolean = { handle ->
        runCatching { context.getSystemService(UserManager::class.java)?.isQuietModeEnabled(handle) }
            .getOrNull() ?: false
    },
    private val unlockedProbe: (UserHandle) -> Boolean = { handle ->
        context.getSystemService(UserManager::class.java)?.isUserUnlocked(handle) ?: false
    },
) {
    private val userManager: UserManager?
        get() = context.getSystemService(UserManager::class.java)

    /** All profiles visible to this process (self + secondary profiles). */
    fun profileHandles(): List<UserHandle> = runCatching {
        userManager?.userProfiles
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: listOf(Process.myUserHandle())

    fun profiles(): List<ProfileDescriptor> {
        val self = Process.myUserHandle()
        return profileHandles().map { handle ->
            val resolvedType = classifyOrNull(handle)
            ProfileDescriptor(
                handle = handle,
                serialNumber = serialNumber(handle),
                type = resolvedType ?: ProfileType.WORK,
                isSelf = handle == self,
                isQuietMode = isQuietMode(handle),
                isUnlocked = isUnlocked(handle),
                isRunning = isRunning(handle),
                typeKnown = resolvedType != null,
            )
        }
    }

    fun serialNumber(handle: UserHandle): Long = runCatching {
        userManager?.getSerialNumberForUser(handle)
    }.getOrNull() ?: if (handle == Process.myUserHandle()) 0L else -1L

    fun handleForSerial(serial: Long): UserHandle? = runCatching {
        userManager?.getUserForSerialNumber(serial)
    }.getOrNull()

    /**
     * Maps a user handle to [ProfileType]. Resolution order:
     * 1. Self handle -> PERSONAL.
     * 2. `UserManager.getUserType(handle)` via reflection (hidden API on most
     *    releases; resolves PRIVATE/CLONE/MANAGED when callable).
     * 3. Reflection on `isManagedProfile(userId)` / `isCloneProfile()` when
     *    the type string is unavailable.
     * 4. Fail-closed default: non-self profiles are treated as WORK.
     */
    fun classify(handle: UserHandle): ProfileType =
        classifyOrNull(handle) ?: ProfileType.WORK

    /**
     * Like [classify] but returns null when the platform gives no type signal
     * (no user-type string and no managed-profile reflection hit). Callers
     * that must fail closed — e.g. hiding possibly-private quiet profiles —
     * use this to tell "resolved WORK" apart from "unknown".
     */
    fun classifyOrNull(handle: UserHandle): ProfileType? {
        if (handle == Process.myUserHandle()) return ProfileType.PERSONAL

        val userType = runCatching { userTypeResolver(handle) }.getOrNull()
        when (userType) {
            USER_TYPE_PROFILE_PRIVATE -> return ProfileType.PRIVATE
            USER_TYPE_PROFILE_MANAGED -> return ProfileType.WORK
            USER_TYPE_PROFILE_CLONE -> return ProfileType.CLONE
            USER_TYPE_FULL_SYSTEM, USER_TYPE_FULL_SECONDARY -> return ProfileType.PERSONAL
        }

        val um = userManager
        if (um != null) {
            val userId = userIdOf(handle)
            if (userId >= 0) {
                val managed = invokeBoolean(um, "isManagedProfile", arrayOf(Int::class.javaPrimitiveType), arrayOf(userId))
                if (managed == true) return ProfileType.WORK
            }
        }
        return null
    }

    /** userId for a handle; public getIdentifier() when present, else reflection. */
    private fun userIdOf(handle: UserHandle): Int = runCatching {
        val m = UserHandle::class.java.getMethod("getIdentifier")
        m.invoke(handle) as? Int
    }.getOrNull() ?: -1

    fun isQuietMode(handle: UserHandle): Boolean =
        runCatching { quietModeProbe(handle) }.getOrNull() ?: false

    /**
     * Requests quiet-mode change for a profile. `enabled=false` on API 35+ also
     * unlocks private space after device credential auth. Returns false when the
     * platform refuses.
     */
    fun requestQuietMode(handle: UserHandle, enabled: Boolean): Boolean = runCatching {
        userManager?.requestQuietModeEnabled(enabled, handle)
    }.getOrNull() ?: false

    fun isUnlocked(handle: UserHandle): Boolean = runCatching {
        unlockedProbe(handle)
    }.getOrDefault(false)

    fun isRunning(handle: UserHandle): Boolean = runCatching {
        userManager?.isUserRunning(handle)
    }.getOrNull() ?: (handle == Process.myUserHandle())

    private fun invokeBoolean(
        target: Any,
        name: String,
        paramTypes: Array<Class<*>?>,
        args: Array<Any?>,
    ): Boolean? = runCatching {
        val method = target.javaClass.getMethod(name, *paramTypes)
        method.invoke(target, *args) as? Boolean
    }.getOrNull()

    companion object {
        // Mirrors android.os.UserManager.USER_TYPE_* constants; kept as literals so
        // the code compiles and behaves identically on releases where the public
        // constant does not exist yet.
        const val USER_TYPE_PROFILE_PRIVATE = "android.os.usertype.profile.PRIVATE"
        const val USER_TYPE_PROFILE_MANAGED = "android.os.usertype.profile.MANAGED"
        const val USER_TYPE_PROFILE_CLONE = "android.os.usertype.profile.CLONE"
        const val USER_TYPE_FULL_SYSTEM = "android.os.usertype.full.SYSTEM"
        const val USER_TYPE_FULL_SECONDARY = "android.os.usertype.full.SECONDARY"

        /** Resolve a user type string for [handle]; prefers the public LauncherUserInfo API. */
        fun resolveUserType(context: Context, handle: UserHandle): String? {
            // Public API since API 34: LauncherApps.getLauncherUserInfo().userType.
            runCatching {
                val launcherApps = context.getSystemService(LauncherApps::class.java)
                val userType = launcherApps?.getLauncherUserInfo(handle)?.userType
                if (userType != null) return userType
            }
            val um = context.getSystemService(UserManager::class.java) ?: return null
            // API 34+/35 expose getUserType(UserHandle) as a system API; call it via
            // reflection so the call is a no-op where it is not public.
            runCatching {
                val m = UserManager::class.java.getMethod("getUserType", UserHandle::class.java)
                val value = m.invoke(um, handle) as? String
                if (value != null) return value
            }
            if (handle == Process.myUserHandle()) {
                runCatching {
                    val m = UserManager::class.java.getMethod("getUserType")
                    return m.invoke(um) as? String
                }
            }
            return null
        }
    }
}

/**
 * LauncherApps-backed catalog covering every accessible profile. Drop-in
 * [AppCatalogPort] with per-profile launch and refresh capabilities; the app
 * lane's [dev.mercury.launcher.runtime.MercuryRuntime] composes it directly.
 */
class LauncherAppsCatalogAdapter(
    private val context: Context,
    private val includePrivateProfileApps: Boolean = true,
    /**
     * Retained for source compatibility. Quiet profiles are now filtered by
     * profile kind instead: quiet PRIVATE profiles are always hidden and
     * paused WORK profiles stay visible, so this flag no longer gates them.
     */
    @Suppress("UNUSED_PARAMETER")
    includeQuietProfileApps: Boolean = true,
    private val appLabelOverrides: Map<String, String> = emptyMap(),
    private val scanner: ProfileScanner = ProfileScanner(context),
    /** Coalescing delay for LauncherApps callback-driven refreshes. */
    private val refreshDebounceMs: Long = DEFAULT_REFRESH_DEBOUNCE_MS,
    /** Test hook that schedules one coalesced refresh action. */
    private val refreshScheduler: ((() -> Unit) -> Unit)? = null,
) : AppCatalogPort {
    private val launcherApps: LauncherApps?
        get() = context.getSystemService(LauncherApps::class.java)

    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    override val apps: Flow<List<AppEntry>> = _apps.asStateFlow()

    /** Bumped whenever a LauncherApps.Callback signals package/profile changes. */
    private val _catalogRevision = MutableStateFlow(0L)
    val catalogRevision: Flow<Long> = _catalogRevision.asStateFlow()

    private var callback: LauncherApps.Callback? = null

    private val handleBySerial = ConcurrentHashMap<Long, UserHandle>()

    /** Coalesces rapid LauncherApps callback bursts into one trailing refresh. */
    private val refreshRequested = AtomicBoolean(false)
    private val refreshScheduled = AtomicBoolean(false)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** Enumerates descriptors for every profile the launcher can reach. */
    fun profileDescriptors(): List<ProfileDescriptor> {
        val descriptors = scanner.profiles()
        descriptors.forEach { handleBySerial[it.serialNumber] = it.handle }
        return descriptors
    }

    /**
     * Full refresh across profiles. Hidden/private-profile filtering hooks:
     * private-profile apps are skipped when [includePrivateProfileApps] is false.
     * Quiet (paused) profiles: PRIVATE is always hidden while quiet — even when
     * private apps are otherwise included — and a non-self quiet profile whose
     * type could not be resolved is hidden too, since it might be a locked
     * private profile. Paused WORK profiles stay visible.
     */
    fun refreshCatalog(): List<AppEntry> {
        val descriptors = profileDescriptors()
        val entries = ArrayList<AppEntry>()
        val archivedByPackage = HashMap<String, Boolean>()
        for (profile in descriptors) {
            // ProfileType has no serial-qualified unknown value, so type-unknown
            // secondary profiles cannot be represented without key collisions.
            // Fail closed by omitting them rather than stamping distinct users as WORK.
            if (!profile.isSelf && !profile.typeKnown) continue
            if (profile.type == ProfileType.PRIVATE && !includePrivateProfileApps) continue
            if (profile.isQuietMode && profile.type == ProfileType.PRIVATE) continue
            val infos = runCatching {
                launcherApps?.getActivityList(null, profile.handle)
            }.getOrNull().orEmpty()
            for (info in infos) {
                toEntry(info, profile, archivedByPackage)?.let(entries::add)
            }
        }
        _apps.value = entries
        return entries
    }

    private fun toEntry(
        info: LauncherActivityInfo,
        profile: ProfileDescriptor,
        archivedByPackage: MutableMap<String, Boolean>,
    ): AppEntry? {
        val component = runCatching { info.componentName }.getOrNull() ?: return null
        val label = runCatching { info.label?.toString() }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: component.packageName
        val appInfo = runCatching { info.applicationInfo }.getOrNull()
        val isSystem = (appInfo?.flags ?: 0) and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
        val key = AppKey(component.packageName, component.className, profile.type)
        val canonical = key.toCanonicalId()
        return AppEntry(
            key = key,
            label = label,
            customLabel = appLabelOverrides[canonical],
            isArchived = archivedByPackage.getOrPut(component.packageName) {
                isArchived(component.packageName)
            },
            isSystemApp = isSystem,
        )
    }

    /** Archived apps report a positive archive timestamp on API 35+. */
    private fun isArchived(packageName: String): Boolean {
        if (Build.VERSION.SDK_INT < 35) return false
        return runCatching {
            val pm = context.packageManager
            val flags = PackageManager.PackageInfoFlags.of(PackageManager.MATCH_ARCHIVED_PACKAGES.toLong())
            pm.getPackageInfo(packageName, flags).archiveTimeMillis > 0L
        }.getOrDefault(false)
    }

    /**
     * Resolves the launcher-visible activities for one package+profile.
     * [userSerial] of -1 targets the current user.
     */
    fun activitiesFor(packageName: String, userSerial: Long = -1L): List<LauncherActivityInfo> {
        if (packageName.isBlank()) return emptyList()
        val handle = when {
            userSerial < 0 -> Process.myUserHandle()
            else -> handleBySerial[userSerial] ?: scanner.handleForSerial(userSerial)
        } ?: return emptyList()
        return runCatching { launcherApps?.getActivityList(packageName, handle) }.getOrNull().orEmpty()
    }

    fun isActivityEnabled(component: ComponentName, handle: UserHandle? = null): Boolean =
        runCatching {
            launcherApps?.isActivityEnabled(component, handle ?: Process.myUserHandle())
        }.getOrNull() ?: false

    fun isPackageEnabled(packageName: String, handle: UserHandle? = null): Boolean =
        runCatching {
            launcherApps?.isPackageEnabled(packageName, handle ?: Process.myUserHandle())
        }.getOrNull() ?: false

    /**
     * Launches via [LauncherApps.startMainActivity] on the profile that owns the
     * key. Falls back to the classic launch intent for the personal profile.
     */
    override suspend fun launchApp(key: AppKey): Boolean {
        val component = ComponentName(key.packageName, key.activityName)
        val handle = resolveHandleFor(key.profileType) ?: return false
        val apps = launcherApps
        if (apps != null) {
            // Optional pre-check: a definitively-disabled component cannot
            // launch, so report failure instead of a false success.
            // isActivityEnabled throws for components the package doesn't
            // declare — in that case (null here) fall through and let the
            // launch attempt itself decide.
            val enabled = runCatching {
                apps.isActivityEnabled(component, handle)
            }.getOrNull()
            if (enabled == false) return false
            val launched = runCatching {
                apps.startMainActivity(component, handle, null, null)
                true
            }.getOrDefault(false)
            if (launched) return true
        }

        // Only the personal profile may use the classic startActivity fallback.
        // A WORK/PRIVATE/CLONE launch has no safe cross-profile fallback.
        if (key.profileType != ProfileType.PERSONAL) return false
        val launchIntent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    /**
     * [UserHandle] that owns launcher activities for [profileType], or null
     * when no profile of that type is visible. PERSONAL resolves to the
     * current user; other types resolve to the first matching profile.
     */
    fun userHandleForProfileType(profileType: ProfileType): UserHandle? =
        resolveHandleFor(profileType)

    private fun resolveHandleFor(type: ProfileType): UserHandle? {
        if (type == ProfileType.PERSONAL) return Process.myUserHandle()
        return scanner.profiles()
            .firstOrNull { it.typeKnown && it.type == type }
            ?.handle
    }

    override suspend fun isDefaultLauncher(): Boolean {
        val roleManager = context.getSystemService(RoleManager::class.java)
        if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
            if (roleManager.isRoleHeld(RoleManager.ROLE_HOME)) return true
        }
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        return resolved?.activityInfo?.packageName == context.packageName
    }

    /**
     * Requests quiet-mode on/off for the first profile matching [profileType],
     * resolving the handle through [handleBySerial] (populated on demand by
     * [resolveHandleFor]). Returns false when no profile of that type is
     * visible or the platform refuses (see [ProfileScanner.requestQuietMode]).
     */
    fun setQuietMode(profileType: ProfileType, quiet: Boolean): Boolean {
        val handle = resolveHandleFor(profileType) ?: return false
        return scanner.requestQuietMode(handle, quiet)
    }

    /**
     * API 35+: hands the unarchive request to the package's responsible
     * installer via [PackageInstaller.requestUnarchive] and awaits the single
     * [PackageInstaller.EXTRA_UNARCHIVE_STATUS] status broadcast. The status
     * receiver is a private broadcast [PendingIntent] — no exported component
     * and no LocalBroadcastManager needed.
     *
     * Returns true only when the installer reports
     * [PackageInstaller.UNARCHIVAL_OK] (the request was accepted; the actual
     * reinstall happens asynchronously and can be observed via
     * [Intent.ACTION_PACKAGE_ADDED]). False below API 35, when the installer
     * throws (NameNotFound / Security / IO), when no status arrives within
     * [UNARCHIVE_STATUS_TIMEOUT_MS], or when the status is an error.
     */
    override suspend fun requestUnarchive(key: AppKey): Boolean {
        if (key.packageName.isBlank()) return false
        if (Build.VERSION.SDK_INT < 35) return false
        return awaitUnarchiveStatus(key.packageName)
    }

    private suspend fun awaitUnarchiveStatus(packageName: String): Boolean =
        withTimeoutOrNull(UNARCHIVE_STATUS_TIMEOUT_MS) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val action = "$UNARCHIVE_STATUS_ACTION.${context.packageName}.$packageName"
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context, intent: Intent) {
                        val status = intent.getIntExtra(
                            PackageInstaller.EXTRA_UNARCHIVE_STATUS,
                            PackageInstaller.UNARCHIVAL_GENERIC_ERROR,
                        )
                        runCatching { ctx.unregisterReceiver(this) }
                        if (cont.isActive) {
                            cont.resume(status == PackageInstaller.UNARCHIVAL_OK)
                        }
                    }
                }
                val registered = runCatching {
                    ContextCompat.registerReceiver(
                        context, receiver, IntentFilter(action),
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                }.isSuccess
                if (!registered) {
                    if (cont.isActive) cont.resume(false)
                    return@suspendCancellableCoroutine
                }
                cont.invokeOnCancellation {
                    runCatching { context.unregisterReceiver(receiver) }
                }
                // FLAG_MUTABLE so the installer can fill the status extras into
                // the IntentSender payload.
                val statusIntent = PendingIntent.getBroadcast(
                    context,
                    0,
                    Intent(action).setPackage(context.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                runCatching {
                    context.packageManager.packageInstaller
                        .requestUnarchive(packageName, statusIntent.intentSender)
                }.onFailure {
                    runCatching { context.unregisterReceiver(receiver) }
                    if (cont.isActive) cont.resume(false)
                }
            }
        } ?: false

    /** Schedules a trailing catalog refresh, coalescing bursts of callbacks. */
    private fun scheduleCoalescedRefresh() {
        refreshRequested.set(true)
        if (!refreshScheduled.compareAndSet(false, true)) return
        val action: () -> Unit = {
            // A burst that arrives while this refresh runs sets refreshRequested
            // again; after this pass completes it earns one trailing refresh.
            refreshRequested.set(false)
            runCatching { refreshCatalog() }
            refreshScheduled.set(false)
            if (refreshRequested.get()) scheduleCoalescedRefresh()
        }
        val scheduler = refreshScheduler
        if (scheduler != null) {
            runCatching { scheduler(action) }.onFailure {
                refreshScheduled.set(false)
                refreshRequested.set(false)
            }
        } else {
            mainHandler.postDelayed(action, refreshDebounceMs.coerceAtLeast(0L))
        }
    }

    /** Starts listening for package/profile mutations; emits on [catalogRevision]. */
    fun registerCatalogCallback(): Boolean {
        if (callback != null) return true
        val apps = launcherApps ?: return false
        val cb = object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String, user: UserHandle) = bump()
            override fun onPackageAdded(packageName: String, user: UserHandle) = bump()
            override fun onPackageChanged(packageName: String, user: UserHandle) = bump()
            override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = bump()
            override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = bump()
            override fun onPackagesSuspended(packageNames: Array<out String>, user: UserHandle) = bump()
            override fun onPackagesUnsuspended(packageNames: Array<out String>, user: UserHandle) = bump()
            override fun onShortcutsChanged(packageName: String, shortcuts: List<android.content.pm.ShortcutInfo>, user: UserHandle) = bump()

            private fun bump() {
                _catalogRevision.value = _catalogRevision.value + 1
                scheduleCoalescedRefresh()
            }
        }
        return runCatching {
            apps.registerCallback(cb)
            callback = cb
            true
        }.getOrDefault(false)
    }

    fun unregisterCatalogCallback() {
        val cb = callback ?: return
        runCatching { launcherApps?.unregisterCallback(cb) }
        callback = null
    }

    private companion object {
        /** Max wait for the installer's single unarchive status broadcast. */
        const val UNARCHIVE_STATUS_TIMEOUT_MS = 15_000L
        /** Private broadcast action carrying EXTRA_UNARCHIVE_STATUS back to us. */
        const val UNARCHIVE_STATUS_ACTION =
            "dev.mercury.launcher.platform.android.UNARCHIVE_STATUS"
        /** Batch window for LauncherApps callback-driven catalog refreshes. */
        const val DEFAULT_REFRESH_DEBOUNCE_MS = 150L
    }
}
