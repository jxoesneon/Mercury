package dev.mercury.launcher.runtime

import dev.mercury.launcher.core.notifications.NotificationTriageEngine
import dev.mercury.launcher.core.notifications.NotificationTriageRules
import dev.mercury.launcher.core.notifications.TriageSnapshot
import dev.mercury.launcher.domain.model.NotificationItem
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

    @Synchronized
    fun onPosted(item: NotificationItem) {
        engine.onNotificationPosted(item)
        flushDigestIfDue()
        publish()
    }

    @Synchronized
    fun onPostedAll(items: List<NotificationItem>) {
        items.forEach(engine::onNotificationPosted)
        flushDigestIfDue()
        publish()
    }

    @Synchronized
    fun onRemoved(notificationId: String) {
        engine.onNotificationRemoved(notificationId)
        publish()
    }

    /**
     * Android lockdown purge (@MER-NOTIF-02): drop every cached notification payload
     * from memory immediately.
     */
    @Synchronized
    fun onLockdown() {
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
    }
}
