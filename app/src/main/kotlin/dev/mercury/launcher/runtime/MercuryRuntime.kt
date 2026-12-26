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
import dev.mercury.launcher.domain.model.ProfileType
import dev.mercury.launcher.domain.port.NotificationPort
import dev.mercury.launcher.platform.android.AppIconResult
import dev.mercury.launcher.platform.android.CalendarEventsSearchSource
import dev.mercury.launcher.platform.android.AndroidUsageStatsAdapter
import dev.mercury.launcher.platform.android.AndroidWallpaperManagerAdapter
import dev.mercury.launcher.platform.android.LauncherAppsCatalogAdapter
import dev.mercury.launcher.platform.android.LocalSearchAggregator
import dev.mercury.launcher.platform.android.NotificationBridge as PlatformNotificationBridge
import dev.mercury.launcher.platform.android.PlatformIconLoader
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
    val usageStatsAdapter = AndroidUsageStatsAdapter(context, clock)
    val wallpaperManager = AndroidWallpaperManagerAdapter(context)
    val iconLoader = PlatformIconLoader(context)
    val localSearch = LocalSearchAggregator()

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
            ) { pack, overrides, mono -> Triple(pack, overrides, mono) }
                .drop(1)
                .collect { refreshCatalog() }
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
        catalogRefreshJob?.cancel()
        catalogRefreshJob = scope.launch {
            kotlinx.coroutines.delay(CATALOG_REFRESH_DEBOUNCE_MS)
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                refreshCatalog()
            }
        }
    }

    @Volatile
    private var catalogRefreshJob: Job? = null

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
                )
                val drawable = when (resolved) {
                    is AppIconResult.DefaultIcon -> resolved.drawable
                    is AppIconResult.PackIcon -> resolved.drawable
                    is AppIconResult.MaskedPackIcon -> resolved.drawable
                    // PackIconUnavailable / Monogram: fall back to the platform icon.
                    else -> default
                } ?: continue
                drawableToBitmap(drawable)?.let { map[entry.key.toCanonicalId()] = it }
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
