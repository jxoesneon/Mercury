package dev.mercury.launcher.runtime

import dev.mercury.launcher.core.notifications.NotificationTriageEngine
import dev.mercury.launcher.core.notifications.NotificationTriageRules
import dev.mercury.launcher.core.notifications.TriageSnapshot
import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.ProfileType
import dev.mercury.launcher.domain.port.ClockPort
import dev.mercury.launcher.platform.android.AndroidNotificationAdapter
import dev.mercury.launcher.platform.android.SystemClockAdapter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Singleton bridge between [android.service.notification.NotificationListenerService]
 * callbacks, the platform [AndroidNotificationAdapter] port, and the pure-Kotlin
 * [NotificationTriageEngine].
 *
 * Thread-safe: listener callbacks can arrive on binder threads while the UI collects
 * [snapshot] on the main thread.
 */
class NotificationBridge(
    initialRules: NotificationTriageRules = NotificationTriageRules(),
    private val clock: ClockPort = SystemClockAdapter(),
    private val onDigestReady: (List<NotificationItem>) -> Unit = {},
) {

    /** NotificationPort implementation bound to this process. */
    val adapter = AndroidNotificationAdapter()

    private val engine = NotificationTriageEngine(initialRules, clock.nowEpochMs())

    private val _snapshot = MutableStateFlow(engine.snapshot())
    val snapshot: StateFlow<TriageSnapshot> = _snapshot.asStateFlow()

    /**
     * Notification id (sbn key) -> the profile the posting user resolved to at
     * ingestion. [NotificationItem] deliberately carries no user identity (the
     * domain model is shared), so cross-profile separation is keyed here and
     * surfaced through [previewsByProfileKey] / [badgesByProfileKey].
     */
    private val profileByNotificationId = HashMap<String, ProfileType>()

    private val _previewsByProfileKey = MutableStateFlow<Map<String, List<NotificationItem>>>(emptyMap())

    /**
     * Inline preview items keyed `packageName#PROFILETYPE` (e.g.
     * `com.whatsapp#PERSONAL`) — the exact contract the UI layer consumes.
     * A package installed in two profiles never shares a key, so previews
     * cannot bleed across profiles.
     */
    val previewsByProfileKey: StateFlow<Map<String, List<NotificationItem>>> =
        _previewsByProfileKey.asStateFlow()

    private val _badgesByProfileKey = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** Badge counts keyed `packageName#PROFILETYPE` — same contract as previews. */
    val badgesByProfileKey: StateFlow<Map<String, Int>> = _badgesByProfileKey.asStateFlow()

    @Synchronized
    fun onPosted(item: NotificationItem) {
        engine.onNotificationPosted(item)
        flushDigestIfDue()
        publish()
    }

    /**
     * Ingestion path that captures the resolved posting profile. [profileType]
     * must come from resolving the sbn's user against the profile classifier;
     * callers fail safe to [ProfileType.PERSONAL] only when unresolvable.
     */
    @Synchronized
    fun onPosted(item: NotificationItem, profileType: ProfileType) {
        profileByNotificationId[item.id] = profileType
        onPosted(item)
    }

    @Synchronized
    fun onPostedAll(items: List<NotificationItem>) {
        items.forEach(engine::onNotificationPosted)
        flushDigestIfDue()
        publish()
    }

    /** Bulk ingestion variant of [onPostedAll] carrying per-item profiles. */
    @Synchronized
    fun onPostedAllWithProfiles(items: List<Pair<NotificationItem, ProfileType>>) {
        items.forEach { (item, profile) ->
            profileByNotificationId[item.id] = profile
            engine.onNotificationPosted(item)
        }
        flushDigestIfDue()
        publish()
    }

    @Synchronized
    fun onRemoved(notificationId: String) {
        profileByNotificationId.remove(notificationId)
        engine.onNotificationRemoved(notificationId)
        publish()
    }

    /**
     * Drops every tracked notification whose id is not in [activeIds]. Called
     * when the notification listener (re)connects: while the listener was
     * unbound the system could dismiss notifications without telling us, so
     * the triage copy must be reconciled against the live active set or stale
     * previews/badges (ghost badges) linger forever.
     */
    @Synchronized
    fun reconcile(activeIds: Set<String>) {
        val snap = engine.snapshot()
        val stale = (snap.inlineNotifications + snap.pendingDigest)
            .map { it.id }
            .filterNot { it in activeIds }
        stale.forEach { id ->
            profileByNotificationId.remove(id)
            engine.onNotificationRemoved(id)
        }
        // Also forget profile mappings for ids the engine no longer tracks at
        // all (e.g. flushed digest entries) so the map cannot grow unbounded.
        val live = (snap.inlineNotifications + snap.pendingDigest)
            .mapTo(HashSet()) { it.id } - stale.toSet()
        profileByNotificationId.keys.retainAll(live)
        publish()
    }

    /**
     * Android lockdown purge (@MER-NOTIF-02): drop every cached notification payload
     * from memory immediately.
     */
    @Synchronized
    fun onLockdown() {
        profileByNotificationId.clear()
        engine.onLockdown()
        adapter.onLockdownPurge()
        publish()
    }

    @Synchronized
    fun updateRules(rules: NotificationTriageRules, nowEpochMs: Long = clock.nowEpochMs()) {
        engine.updateRules(rules, nowEpochMs)
        publish()
    }

    @Synchronized
    fun flushDigestIfDue() {
        val due = engine.flushDueDigest(clock.nowEpochMs())
        if (due.isNotEmpty()) {
            runCatching { onDigestReady(due) }
        }
        // Always publish: flushDueDigest advances nextDigestEpochMs even when
        // the digest came back empty, and the snapshot collector re-arms the
        // inexact flush alarm from the published value. Skipping the publish
        // on an empty digest would leave the alarm dead until the next
        // notification arrives.
        publish()
    }

    private fun publish() {
        val snap = engine.snapshot()
        _snapshot.value = snap
        adapter.updateActive(snap.inlineNotifications + snap.pendingDigest)
        publishProfileKeyed(snap)
    }

    /**
     * Recomputes the `packageName#PROFILETYPE` preview/badge maps the UI layer
     * consumes. Items ingested before profile capture existed (or through the
     * legacy [onPosted] path) resolve to PERSONAL — never merged across two
     * distinct resolved profiles.
     */
    private fun publishProfileKeyed(snap: TriageSnapshot) {
        val previews = LinkedHashMap<String, MutableList<NotificationItem>>()
        val badges = LinkedHashMap<String, Int>()
        for (item in snap.inlineNotifications) {
            val key = profileKey(item)
            previews.getOrPut(key) { ArrayList() }.add(item)
            badges[key] = (badges[key] ?: 0) + 1
        }
        for (item in snap.pendingDigest) {
            val key = profileKey(item)
            badges[key] = (badges[key] ?: 0) + 1
        }
        _previewsByProfileKey.value = previews
        _badgesByProfileKey.value = badges
    }

    private fun profileKey(item: NotificationItem): String {
        val profile = profileByNotificationId[item.id] ?: ProfileType.PERSONAL
        return "${item.packageName}#${profile.name}"
    }

    companion object {
        /** UI contract helper: `com.whatsapp` + [ProfileType.WORK] -> `com.whatsapp#WORK`. */
        fun profileKeyFor(packageName: String, profileType: ProfileType): String =
            "$packageName#${profileType.name}"
    }
}
