package dev.mercury.launcher.runtime

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.UserHandle
import android.provider.CalendarContract
import android.text.format.DateFormat
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.mercury.launcher.MercuryNotificationListenerService
import dev.mercury.launcher.R
import dev.mercury.launcher.core.backup.MercuryBackup
import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.MediaControlState
import dev.mercury.launcher.domain.model.PinnedShortcutEntry
import dev.mercury.launcher.domain.model.ProfileType
import dev.mercury.launcher.domain.model.UsageStatEntry
import dev.mercury.launcher.domain.port.NotificationPort
import dev.mercury.launcher.platform.android.MediaControlSnapshot
import dev.mercury.launcher.platform.android.MediaSessionMonitor
import dev.mercury.launcher.platform.android.PinShortcutSupport
import dev.mercury.launcher.platform.android.UsageStatsProvider
import dev.mercury.launcher.platform.android.AppIconResult
import dev.mercury.launcher.platform.android.CalendarEventsSearchSource
import dev.mercury.launcher.platform.android.AndroidUsageStatsAdapter
import dev.mercury.launcher.platform.android.AndroidWallpaperManagerAdapter
import dev.mercury.launcher.platform.android.LauncherAppsCatalogAdapter
import dev.mercury.launcher.platform.android.LocalSearchAggregator
import dev.mercury.launcher.platform.android.NotificationBridge as PlatformNotificationBridge
import dev.mercury.launcher.platform.android.PlatformIconLoader
import dev.mercury.launcher.platform.android.font.FontManager
import dev.mercury.launcher.platform.android.SystemClockAdapter
import dev.mercury.launcher.receivers.SystemStateReceiver
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * Single composition root for the app shell. All components are fail-safe: nothing here
 * performs network I/O or telemetry, and every platform call is wrapped so a missing
 * permission degrades the feature instead of crashing the HOME activity.
 */
class MercuryRuntime(appContext: Context) {

    private val context = appContext.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val store = LauncherStateStore(context)
    val clock = SystemClockAdapter()

    // Quiet (locked/private) profiles are excluded so locked Private Space apps
    // never leak into home or search; they reappear automatically once unlocked.
    val catalogAdapter = LauncherAppsCatalogAdapter(context, includeQuietProfileApps = false)
    private val profileScanner = dev.mercury.launcher.platform.android.ProfileScanner(context)
    val usageStatsAdapter = AndroidUsageStatsAdapter(context, clock)
    val wallpaperManager = AndroidWallpaperManagerAdapter(context)
    val iconLoader = PlatformIconLoader(context)

    /** Typography engine: bundled + downloadable font resolution. */
    val fontManager = FontManager()
    val localSearch = LocalSearchAggregator()

    /**
     * Cross-refresh cache of final normalized icon bitmaps keyed by canonical
     * id. Invalidated wholesale when icon-shaping inputs change (pack,
     * overrides, monochrome, theme) and per-package on package events; app
     * updates fire package-replaced events, keeping entries honest.
     */
    private val normalizedIconCache = java.util.concurrent.ConcurrentHashMap<String, ImageBitmap>()

    private val _iconBitmaps = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())

    /** Canonical app id -> decoded launcher icon; refreshed alongside the catalog. */
    val iconBitmaps: StateFlow<Map<String, ImageBitmap>> = _iconBitmaps

    /**
     * Used for its READ_CALENDAR access gate only: the glance line needs the event
     * start time, which [dev.mercury.launcher.platform.android.LocalSearchDocument]
     * does not expose, so [nextCalendarEventLine] queries CalendarContract.Instances
     * directly under the same fail-closed contract.
     */
    private val glanceCalendarSource = CalendarEventsSearchSource(
        windowStartOffsetMs = 0L,
        windowEndOffsetMs = GLANCE_CALENDAR_WINDOW_MS,
    )

    private val _glanceAccessories = MutableStateFlow<List<String>>(emptyList())

    /**
     * At-a-glance chips for the home glance area. Slot 0 is the next upcoming
     * calendar event within 24 h ("<title> · HH:mm", or bare title for all-day
     * events); slot 1 is the pending digest count while > 0. Empty when the
     * calendar permission is missing and nothing is pending. Fail-closed.
     */
    val glanceAccessories: StateFlow<List<String>> = _glanceAccessories

    @Volatile
    private var glanceEventLine: String? = null

    val digestNotifier = DigestNotifier(context) {
        context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: android.content.Intent()
    }

    val notificationBridge = NotificationBridge(
        initialRules = store.triageRules.value,
        clock = clock,
        onDigestReady = { items -> digestNotifier.postDigest(items) },
    )

    /**
     * Live [NotificationPort] fed by [MercuryNotificationListenerService] through
     * `NotificationBridgeRegistry`: the listener attaches this bridge while bound,
     * forwards every posted/removed [android.service.notification.StatusBarNotification],
     * and detaches on destroy. `sendReply` dispatches a RemoteInput through the
     * notification's reply action; `dismiss` cancels the SBN via the bound listener.
     */
    val platformNotificationBridge = PlatformNotificationBridge(
        context,
        listenerComponent = ComponentName(context, MercuryNotificationListenerService::class.java),
    )

    val usageGate = UsageGate(
        usageStatsAdapter,
        policyProvider = { store.wellbeingPolicy.value },
    )

    // region Media controls

    /**
     * Active media-session monitor, bound through Mercury's notification
     * listener component (listener access is what authorizes
     * `MediaSessionManager.getActiveSessions`). Only runs while the home
     * surface is foregrounded — see [setMediaMonitoringActive].
     */
    private val mediaSessionMonitor = MediaSessionMonitor(
        context,
        listenerComponent = ComponentName(context, MercuryNotificationListenerService::class.java),
    )

    private val _mediaControls = MutableStateFlow<MediaControlState?>(null)

    /**
     * Domain snapshot of the active media session for the home media card, or
     * null when nothing is playing / listener access is missing / monitoring
     * is inactive. Transport actions ride on the latest platform snapshot and
     * are exposed through [mediaPlayPause]/[mediaNext]/[mediaPrevious].
     */
    val mediaControls: StateFlow<MediaControlState?> = _mediaControls

    /** Latest platform snapshot, retained so transport actions dispatch to the live controller. */
    @Volatile
    private var currentMediaSnapshot: MediaControlSnapshot? = null

    @Volatile
    private var mediaMonitoringActive = false

    private val mainHandler = android.os.Handler(context.mainLooper)

    /**
     * INTEGRATION CONTRACT for MainActivity: call with `true` from `onResume`
     * and `false` from `onPause` so media-session monitoring (and its binder
     * callbacks) only runs while home is foregrounded. Start/stop are posted
     * to the main thread as the platform monitor requires.
     */
    fun setMediaMonitoringActive(active: Boolean) {
        if (mediaMonitoringActive == active) return
        mediaMonitoringActive = active
        mainHandler.post {
            // Guard against a pause racing ahead of a queued resume.
            if (mediaMonitoringActive != active) return@post
            if (active) {
                mediaSessionMonitor.start(::onMediaSnapshot)
            } else {
                mediaSessionMonitor.stop()
                currentMediaSnapshot = null
                _mediaControls.value = null
            }
        }
    }

    private fun onMediaSnapshot(snapshot: MediaControlSnapshot?) {
        currentMediaSnapshot = snapshot
        // MediaControlState validates a non-blank appPackageName; a malformed
        // session degrades to "no card" instead of crashing the collector.
        _mediaControls.value = snapshot?.let {
            runCatching {
                MediaControlState(
                    trackTitle = it.title,
                    artist = it.artist,
                    appPackageName = it.packageName,
                    isPlaying = it.isPlaying,
                )
            }.getOrNull()
        }
    }

    /** Play/pause the active session. False when no session is live or the dispatch fails. */
    fun mediaPlayPause(): Boolean = currentMediaSnapshot?.playPause() ?: false

    /** Skip to the next track. False when no session is live or the dispatch fails. */
    fun mediaNext(): Boolean = currentMediaSnapshot?.skipNext() ?: false

    /** Skip to the previous track. False when no session is live or the dispatch fails. */
    fun mediaPrevious(): Boolean = currentMediaSnapshot?.skipPrevious() ?: false
    // endregion

    // region Usage dashboard

    /** Multi-day per-app usage queries backing the settings Usage section. */
    val usageStatsProvider = UsageStatsProvider(context)

    private val _usageDashboard = MutableStateFlow<List<UsageStatEntry>>(emptyList())

    /**
     * Merged per-app usage for the settings Usage section, sorted by minutes
     * today descending. Empty until [refreshUsageDashboard] runs (and while
     * usage access is missing).
     */
    val usageDashboard: StateFlow<List<UsageStatEntry>> = _usageDashboard

    /**
     * Recomputes [usageDashboard] off the main thread. Fails closed: without
     * usage access the dashboard clears rather than throwing.
     */
    fun refreshUsageDashboard() {
        scope.launch(Dispatchers.IO) {
            if (!usageStatsProvider.hasUsageAccess()) {
                _usageDashboard.value = emptyList()
                return@launch
            }
            val todayMinutes = usageStatsProvider.queryPerAppUsage(1)
            val weekMinutes = usageStatsProvider.queryPerAppUsage(7)
            _usageDashboard.value = mergeUsageEntries(
                todayMinutes = todayMinutes,
                weekMinutes = weekMinutes,
                launchStats = store.launchStats.value,
            )
        }
    }
    // endregion

    // region Pinned shortcuts

    /** Confirm-pin flow helper: request description, host-permission check, accept. */
    val pinShortcutSupport = PinShortcutSupport(context)

    /**
     * Completes a confirmed pin-shortcut request: accepts the system request
     * FIRST (the request object invalidates once the confirm activity finishes)
     * and persists a [PinnedShortcutEntry] scoped to the requesting profile.
     * Returns false when the request is invalid or the platform refuses.
     */
    fun acceptPinItemRequest(
        request: LauncherApps.PinItemRequest?,
        info: PinShortcutSupport.PinShortcutInfo,
    ): Boolean {
        if (!pinShortcutSupport.acceptPinRequest(request)) return false
        val profileType = request?.let { runCatching { profileTypeForRequest(it) }.getOrNull() }
            ?: ProfileType.PERSONAL
        store.addPinnedShortcut(
            PinnedShortcutEntry(
                shortcutId = info.shortcutId,
                packageName = info.packageName,
                label = info.label,
                profileType = profileType,
            ),
        )
        return true
    }

    /**
     * Best-effort profile attribution for a pin request. ShortcutInfo carries
     * the owning [UserHandle]; match it against the visible profile handles —
     * anything unmatched (or unextractable) falls back to PERSONAL, which is
     * correct for the overwhelmingly common single-user case.
     */
    private fun profileTypeForRequest(request: LauncherApps.PinItemRequest): ProfileType {
        val info = runCatching { request.shortcutInfo }.getOrNull() ?: return ProfileType.PERSONAL
        val handle = runCatching { info.userHandle }.getOrNull() ?: return ProfileType.PERSONAL
        return ProfileType.entries.firstOrNull { type ->
            type != ProfileType.PERSONAL && catalogAdapter.userHandleForProfileType(type) == handle
        } ?: ProfileType.PERSONAL
    }

    /**
     * Launches a stored pinned shortcut through [LauncherApps.startShortcut]
     * under its owning profile — the same launch path search shortcut results
     * use. Resolution happens at launch time, so pins survive app updates and
     * shortcut republishing. Returns false when the service or profile is
     * missing or the platform refuses.
     */
    fun launchPinnedShortcut(entry: PinnedShortcutEntry): Boolean {
        val apps = context.getSystemService(LauncherApps::class.java) ?: return false
        val handle = catalogAdapter.userHandleForProfileType(entry.profileType) ?: return false
        return runCatching {
            apps.startShortcut(entry.packageName, entry.shortcutId, null, null, handle)
            true
        }.getOrDefault(false).also { launched ->
            // A pin that can no longer launch is dead weight on the home row;
            // prune it so it can't linger or trigger wrong-profile re-pruning.
            if (!launched) {
                store.removePinnedShortcut(entry.packageName, entry.shortcutId, entry.profileType)
            }
        }
    }

    /** Unpins: drops the stored pin (the home-surface visual removal is the integrator's concern). */
    fun unpinShortcut(entry: PinnedShortcutEntry) {
        store.removePinnedShortcut(entry.packageName, entry.shortcutId, entry.profileType)
    }

    /**
     * Minimal shortcut-change tracking: pins are re-resolved at launch time,
     * so the only maintenance needed is pruning entries whose owning package
     * was removed or whose shortcut id the package no longer publishes.
     */
    private val pinnedShortcutCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) {
            if (packageName.isBlank()) return
            // Package removal in one profile must not prune the other profile's
            // still-valid pins.
            store.removePinnedShortcutsForPackage(packageName, profileScanner.classifyOrNull(user))
        }

        override fun onShortcutsChanged(
            packageName: String,
            shortcuts: List<android.content.pm.ShortcutInfo>,
            user: UserHandle,
        ) {
            if (packageName.isBlank()) return
            // Same profile scoping: the shortcuts list is per-user, so pins in
            // other profiles must survive a re-publish here.
            val profile = profileScanner.classifyOrNull(user)
            val pins = store.pinnedShortcuts.value.filter {
                it.packageName == packageName && (profile == null || it.profileType == profile)
            }
            if (pins.isEmpty()) return
            val liveIds = shortcuts.mapNotNull { runCatching { it.id }.getOrNull() }.toSet()
            pins.forEach { pin ->
                if (pin.shortcutId !in liveIds) {
                    store.removePinnedShortcut(pin.packageName, pin.shortcutId, pin.profileType)
                }
            }
        }

        override fun onPackageAdded(packageName: String, user: UserHandle) {}
        override fun onPackageChanged(packageName: String, user: UserHandle) {}
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {}
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {}
    }
    // endregion


    val profileController = ProfileStateController(context, store)
    val widgetCoordinator = AppWidgetCoordinator(context, store)

    /**
     * Out-of-process plugin bridge (@MER-PLG-01): discovers providers exporting
     * the plugin contract, keeps enablement pinned to signing certificates, and
     * serves weather/search/calendar calls. Every plugin stays OFF until the
     * user enables it in Settings.
     */
    val pluginController = PluginController(context, store, scope)

    /**
     * NotificationPort for anything that wants to dismiss/reply through the bridge.
     * Bound to [platformNotificationBridge] so replies reach RemoteInput actions and
     * dismissals cancel the live SBN; the triage bridge keeps its own stub adapter.
     */
    val notificationPort: NotificationPort get() = platformNotificationBridge

    /**
     * Dismiss a posted notification by id (the SBN key). Routes through BOTH
     * bridges: cancels the live SBN at the bound notification listener (and the
     * platform stream) AND drops the runtime triage-engine copy — otherwise a
     * dismissal while the listener is unbound leaves a ghost badge/preview in
     * the triage snapshot that nothing ever removes.
     */
    suspend fun dismissNotification(notificationId: String) {
        platformNotificationBridge.dismiss(notificationId)
        notificationBridge.onRemoved(notificationId)
    }

    /**
     * Send a RemoteInput reply to a reply-capable notification. Returns false when
     * the notification is unknown, has no reply action, or the dispatch fails.
     */
    suspend fun replyToNotification(notificationId: String, replyText: String): Boolean =
        platformNotificationBridge.sendReply(notificationId, replyText)

    /**
     * Open a posted notification by id (the SBN key): sends its contentIntent so
     * the target app comes forward, matching a SystemUI row tap.
     */
    fun openNotification(notificationId: String): Boolean =
        platformNotificationBridge.openNotification(notificationId)

    init {
        catalogAdapter.registerCatalogCallback()
        // Pin-shortcut pruning (package removal / shortcut id withdrawal).
        // Registration is fail-safe: a missing LauncherApps service or a
        // refused callback simply leaves pruning off — pins still re-resolve
        // at launch time.
        runCatching {
            context.getSystemService(LauncherApps::class.java)
                ?.registerCallback(pinnedShortcutCallback)
        }
        // Live wallpaper palette: subscribe once; refresh() on resume covers
        // changes the colors callback misses.
        wallpaperManager.startColorSync()
        scope.launch {
            catalogAdapter.catalogRevision.collect { revision ->
                // Debounced: package bursts (install + replace + available)
                // coalesce into one off-main refresh instead of serial
                // synchronous binder round-trips.
                if (revision > 0) requestCatalogRefresh()
            }
        }
        // Re-resolve icons whenever icon-pack settings change (initial value skipped:
        // the catalog refresh above already resolves against the persisted values).
        scope.launch {
            combine(
                store.activeIconPack,
                store.iconOverrides,
                store.monochromeIcons,
                store.themePreference,
            ) { pack, overrides, mono, theme -> arrayOf(pack, overrides, mono, theme) }
                .drop(1)
                .collect {
                    normalizedIconCache.clear()
                    refreshCatalog()
                }
        }
        // Keep the digest-count glance chip in sync and (re)schedule the digest
        // flush alarm at the engine's next due epoch — covers process restarts
        // and rule changes, not just newly posted notifications.
        scope.launch {
            notificationBridge.snapshot.collect { snap ->
                scheduleDigestFlush(snap.nextDigestEpochMs)
                publishGlanceAccessories()
            }
        }
        // Plugin calendar agenda feeds the same glance area as the local
        // calendar line; refresh on every agenda update.
        scope.launch {
            pluginController.agenda.collect { publishGlanceAccessories() }
        }
        pluginController.refresh()
    }

    /**
     * Last triage-rules value propagated to the engine. [updateRules] re-arms
     * the digest clock on every call, so pushing an unchanged value on every
     * resume would churn the digest schedule for no reason; only actual rule
     * changes propagate (distinctUntilChanged semantics).
     */
    @Volatile
    private var lastPropagatedRules: dev.mercury.launcher.core.notifications.NotificationTriageRules =
        store.triageRules.value

    fun refreshSystemState() {
        requestCatalogRefresh()
        profileController.refresh()
        propagateRulesIfChanged()
        refreshGlanceAccessories()
        pluginController.refresh()
    }

    /** Pushes triage rules into the engine only when the value actually changed. */
    private fun propagateRulesIfChanged() {
        val rules = store.triageRules.value
        if (rules != lastPropagatedRules) {
            lastPropagatedRules = rules
            notificationBridge.updateRules(rules)
        }
    }

    fun refreshCatalog() {
        val entries = runCatching { catalogAdapter.refreshCatalog() }.getOrDefault(emptyList())
        refreshIcons(entries)
    }

    fun refreshCatalogAsync() {
        scope.launch { refreshCatalog() }
    }

    /**
     * Debounced, off-main catalog refresh pipeline. Cold start + package events
     * + profile events can fire within milliseconds of each other; each burst
     * coalesces into ONE refresh that starts [CATALOG_REFRESH_DEBOUNCE_MS]
     * after the last request, and the binder-heavy `LauncherApps` enumeration
     * runs on [Dispatchers.IO] instead of the caller's (often main) thread.
     *
     * INTEGRATION CONTRACT for MainActivity: call `requestCatalogRefresh()`
     * from `onCreate`/`onResume` instead of `refreshCatalog()` directly — the
     * direct call performs synchronous binder IPC on the calling thread.
     */
    fun requestCatalogRefresh() {
        // Serialized through a mutex: the previous cancel-then-launch pair was
        // non-atomic, so two near-simultaneous callers (cold start + package
        // burst) could each read the pre-cancel job and spawn PARALLEL binder
        // refreshes. tryLock losers are not dropped — the winner's refresh
        // already covers their invalidation because it runs AFTER the debounce
        // window (a coalescing semantic, exactly like the debounce itself).
        scope.launch {
            catalogRefreshMutex.withLock {
                catalogRefreshJob?.cancel()
                catalogRefreshJob = scope.launch {
                    kotlinx.coroutines.delay(CATALOG_REFRESH_DEBOUNCE_MS)
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        refreshCatalog()
                    }
                }
            }
        }
    }

    @Volatile
    private var catalogRefreshJob: Job? = null

    /** Serializes the cancel-then-relaunch pair in [requestCatalogRefresh]. */
    private val catalogRefreshMutex = kotlinx.coroutines.sync.Mutex()

    /**
     * Package-change invalidation hook for the icon cache. The platform icon
     * loader is gaining an `evictPackage(packageName)` cache-invalidation API
     * (platform lane); until it lands the reflective call is a no-op, and once
     * present package install/update/remove events drop stale icon entries.
     */
    fun evictIconCacheForPackage(packageName: String) {
        if (packageName.isBlank()) return
        runCatching { iconLoader.evictPackage(packageName) }
        requestCatalogRefresh()
        normalizedIconCache.keys.removeIf { it.startsWith("$packageName/") }
    }

    private var iconsJob: Job? = null

    /**
     * Decodes launcher icons off the main thread; runs after every catalog
     * refresh. Activity lookups are resolved once per profile (one
     * `getActivityList` call per [ProfileType], indexed by component) instead
     * of a per-entry binder call under the current user only, so work/clone
     * icons badge correctly. A newer refresh cancels the in-flight one so an
     * older, staler result can never overwrite [_iconBitmaps].
     */
    private fun refreshIcons(entries: List<AppEntry>) {
        iconsJob?.cancel()
        iconsJob = scope.launch {
            val packIndex = store.activeIconPack.value
                ?.let { runCatching { iconLoader.loadIconPackIndex(it) }.getOrNull() }
            val overrides = store.iconOverrides.value
            val preferMonochrome = store.monochromeIcons.value
            val launcherApps = context.getSystemService(LauncherApps::class.java)

            // Profile type -> ("pkg/class" -> activity info), one binder call each.
            val activityIndex = HashMap<ProfileType, Map<String, LauncherActivityInfo>>()
            for (type in entries.mapTo(mutableSetOf()) { it.key.profileType }) {
                ensureActive()
                val handle: UserHandle? = catalogAdapter.userHandleForProfileType(type)
                val list = runCatching {
                    launcherApps?.getActivityList(null, handle)
                }.getOrNull().orEmpty()
                activityIndex[type] = list.associateBy {
                    "${it.componentName.packageName}/${it.componentName.className}"
                }
            }

            val theme = store.themePreference.value
            val cache = normalizedIconCache
            val map = HashMap<String, ImageBitmap>(entries.size)
            for (entry in entries) {
                ensureActive()
                // Prefer the badged per-activity icon (profile badge + activity
                // icon) over the plain package icon.
                val componentKey = "${entry.key.packageName}/${entry.key.activityName}"
                val info = activityIndex[entry.key.profileType]?.get(componentKey)
                val default = info?.let { iconLoader.defaultIcon(it) }
                    ?: iconLoader.defaultIconForApp(entry.key.packageName)
                val resolved = iconLoader.resolve(
                    appKey = entry.key,
                    label = entry.effectiveLabel,
                    defaultDrawable = default,
                    activePack = packIndex,
                    overrides = overrides,
                    preferMonochrome = preferMonochrome,
                    shape = theme.iconShape,
                    normalizeUnthemed = theme.normalizeUnthemed,
                )
                val drawable = when (resolved) {
                    is AppIconResult.DefaultIcon -> resolved.drawable
                    is AppIconResult.PackIcon -> resolved.drawable
                    is AppIconResult.MaskedPackIcon -> resolved.drawable
                    // PackIconUnavailable / Monogram: fall back to the platform icon.
                    else -> default
                } ?: continue
                val cid = entry.key.toCanonicalId()
                val cached = cache[cid]
                if (cached != null) {
                    map[cid] = cached
                } else {
                    drawableToBitmap(drawable)?.let {
                        map[cid] = it
                        cache[cid] = it
                    }
                }
            }
            _iconBitmaps.value = map
        }
    }

    /** Re-reads live wallpaper colors; the OS wallpaper itself is drawn by the system. */
    fun refreshWallpaper() {
        scope.launch {
            runCatching { wallpaperManager.refresh() }
        }
    }

    /** Recomputes the glance accessory lines (next calendar event + pending digest count). */
    fun refreshGlanceAccessories() {
        scope.launch {
            glanceEventLine = nextCalendarEventLine()
            publishGlanceAccessories()
        }
    }

    private fun publishGlanceAccessories() {
        val pendingDigest = notificationBridge.snapshot.value.pendingDigest.size
        _glanceAccessories.value = listOfNotNull(
            glanceEventLine,
            pluginAgendaLine(),
            pendingDigest.takeIf { it > 0 }
                ?.let { context.getString(R.string.glance_digest_count_format, it) },
        )
    }

    /** Next upcoming item reported by enabled calendar plugins ("<title> · HH:mm"). */
    private fun pluginAgendaLine(): String? {
        val now = clock.nowEpochMs()
        val next = pluginController.agenda.value
            .filter { it.startEpochMs >= now }
            .minByOrNull { it.startEpochMs }
            ?: return null
        val time = DateFormat.getTimeFormat(context).format(Date(next.startEpochMs))
        return "${next.title} · $time"
    }

    /**
     * Next upcoming event inside [GLANCE_CALENDAR_WINDOW_MS]. Returns null (chip
     * omitted) when READ_CALENDAR is missing, the provider is unavailable, or no
     * event starts within the window.
     */
    private fun nextCalendarEventLine(): String? {
        val hasAccess = runCatching { glanceCalendarSource.hasAccess(context) }.getOrDefault(false)
        if (!hasAccess) return null
        val now = clock.nowEpochMs()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(now.toString())
            .appendPath((now + GLANCE_CALENDAR_WINDOW_MS).toString())
            .build()
        val cursor = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(
                    CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.DTSTART,
                    CalendarContract.Instances.ALL_DAY,
                ),
                null,
                null,
                "${CalendarContract.Instances.DTSTART} ASC",
            )
        }.getOrNull() ?: return null
        return cursor.use { c ->
            while (c.moveToNext()) {
                val startMs = c.getLong(1)
                if (startMs < now) continue // ongoing event: the glance wants "next"
                val title = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                return@use if (c.getInt(2) == 1) {
                    title
                } else {
                    val time = DateFormat.getTimeFormat(context).format(Date(startMs))
                    "$title · $time"
                }
            }
            null
        }
    }

    /**
     * Rasterizes a drawable for UI use (icons, icon-pack picker tiles),
     * downscaling to at most [maxSizePx] on the long edge so full-size source
     * bitmaps cannot pin hundreds of MB in the icon caches. Aspect ratio is
     * preserved; drawables without intrinsic bounds use [maxSizePx] square.
     */
    fun drawableToBitmap(
        drawable: Drawable,
        maxSizePx: Int = ICON_BITMAP_MAX_PX,
    ): ImageBitmap? = runCatching {
        val intrinsicW = drawable.intrinsicWidth.takeIf { it > 0 } ?: maxSizePx
        val intrinsicH = drawable.intrinsicHeight.takeIf { it > 0 } ?: maxSizePx
        val scale = minOf(1f, maxSizePx.toFloat() / maxOf(intrinsicW, intrinsicH))
        val width = (intrinsicW * scale).toInt().coerceAtLeast(1)
        val height = (intrinsicH * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, width, height)
        drawable.draw(canvas)
        bitmap.asImageBitmap()
    }.getOrNull()

    fun applyBackup(backup: MercuryBackup) {
        store.applyBackup(backup)
        propagateRulesIfChanged()
        profileController.refresh()
        refreshCatalogAsync()
    }

    /**
     * Schedules (or reschedules) the inexact digest flush at
     * [nextDigestEpochMs]. [SystemStateReceiver] receives the broadcast and
     * calls [NotificationBridge.flushDigestIfDue]; the snapshot collector
     * above re-arms the alarm for the following interval. No exact-alarm
     * permission is required.
     */
    private var digestAlarmEpochMs: Long? = null

    private fun scheduleDigestFlush(nextDigestEpochMs: Long) {
        if (nextDigestEpochMs == digestAlarmEpochMs) return
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, SystemStateReceiver::class.java)
            .setAction(SystemStateReceiver.ACTION_DIGEST_FLUSH)
        val pending = PendingIntent.getBroadcast(
            context,
            DIGEST_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching {
            am.set(AlarmManager.RTC_WAKEUP, nextDigestEpochMs, pending)
            digestAlarmEpochMs = nextDigestEpochMs
        }
    }

    private companion object {
        const val GLANCE_CALENDAR_WINDOW_MS = 86_400_000L
        const val DIGEST_ALARM_REQUEST_CODE = 0xD1657 // "DIG"

        /** Burst-coalescing window for [requestCatalogRefresh]. */
        const val CATALOG_REFRESH_DEBOUNCE_MS = 300L

        /** Long-edge cap for cached app icons. */
        const val ICON_BITMAP_MAX_PX = 192
    }
}
