package dev.mercury.launcher.platform.android

import android.app.ActivityOptions
import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.NotificationPriority
import dev.mercury.launcher.domain.port.NotificationPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Maps [StatusBarNotification] objects to domain [NotificationItem]s.
 * Pure logic, safe to call on any thread.
 */
object StatusBarNotificationMapper {
    /** Stable key used by NotificationListenerService.cancelNotification. */
    fun keyFor(sbn: StatusBarNotification): String = sbn.key

    fun toItem(sbn: StatusBarNotification): NotificationItem? {
        val notification = sbn.notification ?: return null
        // Group summaries are aggregates of their children, not real
        // notifications: they carry no title/text of their own and would
        // otherwise surface as blank previews and inflated badge counts.
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?.takeIf { it.isNotBlank() }
            ?: sbn.packageName
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        return runCatching {
            NotificationItem(
                id = sbn.key,
                packageName = sbn.packageName.orEmpty().ifBlank { "unknown" },
                title = title,
                text = text,
                timestampEpochMs = sbn.postTime.coerceAtLeast(0L),
                isOngoing = sbn.isOngoing,
                isSensitiveRedacted = isSensitive(notification),
                hasReplyAction = hasReplyAction(notification),
                priority = priorityOf(notification),
            )
        }.getOrNull()
    }

    fun isSensitive(notification: Notification): Boolean =
        notification.visibility == Notification.VISIBILITY_SECRET

    fun hasReplyAction(notification: Notification): Boolean =
        notification.actions?.any { action ->
            action?.remoteInputs?.isNotEmpty() == true ||
                action?.dataOnlyRemoteInputs?.isNotEmpty() == true
        } == true

    @Suppress("DEPRECATION")
    fun priorityOf(notification: Notification): NotificationPriority =
        when {
            notification.priority <= Notification.PRIORITY_LOW -> NotificationPriority.LOW
            notification.priority == Notification.PRIORITY_HIGH -> NotificationPriority.HIGH
            notification.priority >= Notification.PRIORITY_MAX -> NotificationPriority.URGENT
            else -> NotificationPriority.DEFAULT
        }
}

/**
 * Sends a RemoteInput reply through the notification's reply action.
 */
object RemoteInputDispatcher {
    fun reply(context: Context, sbn: StatusBarNotification, replyText: String): Boolean {
        if (replyText.isBlank()) return false
        val notification = sbn.notification ?: return false
        val action = notification.actions?.firstOrNull { a ->
            a?.remoteInputs?.isNotEmpty() == true && a.actionIntent != null
        } ?: return false
        val remoteInputs = action.remoteInputs ?: return false
        return runCatching {
            val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            val results = Bundle()
            for (input in remoteInputs) {
                results.putCharSequence(input.resultKey, replyText)
            }
            RemoteInput.addResultsToIntent(remoteInputs, intent, results)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
            }
            action.actionIntent.send(context, 0, intent)
            true
        }.getOrDefault(false)
    }
}

/**
 * Shared singleton the app-lane NotificationListenerService wires into. The
 * service instance is created by the system, so the active listener is parked
 * here for the bridge to reach.
 */
object NotificationBridgeRegistry {
    @Volatile
    var activeListener: NotificationListenerService? = null
        private set

    @Volatile
    var activeBridge: NotificationBridge? = null
        private set

    /** Called by the listener service when the system binds it. */
    fun registerListener(listener: NotificationListenerService) {
        activeListener = listener
    }

    /** Called by the listener service on disconnect/destroy. */
    fun unregisterListener(listener: NotificationListenerService) {
        if (activeListener === listener) activeListener = null
    }

    /** Called by the app lane once a shared [NotificationBridge] exists. */
    fun attachBridge(bridge: NotificationBridge) {
        activeBridge = bridge
    }

    fun detachBridge(bridge: NotificationBridge) {
        if (activeBridge === bridge) activeBridge = null
    }
}

/**
 * NotificationPort implementation fed by a NotificationListenerService.
 * Maintains the shared in-memory stream, supports cancel/dismiss, RemoteInput
 * replies, listener rebind requests and lockdown purges.
 */
class NotificationBridge(
    private val context: Context,
    private val listenerComponent: ComponentName? = null,
    private val listenerProvider: () -> NotificationListenerService? = {
        NotificationBridgeRegistry.activeListener
    },
) : NotificationPort {
    private val _notifications = MutableStateFlow<List<NotificationItem>>(emptyList())
    override val notifications: Flow<List<NotificationItem>> = _notifications.asStateFlow()

    /** Live SBNs keyed by sbn.key so replies/dismissals can reach the service. */
    private val active = ConcurrentHashMap<String, StatusBarNotification>()

    fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val item = StatusBarNotificationMapper.toItem(sbn) ?: return
        active[item.id] = sbn
        _notifications.value = _notifications.value
            .filterNot { it.id == item.id } + item
    }

    fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val id = StatusBarNotificationMapper.keyFor(sbn)
        active.remove(id)
        _notifications.value = _notifications.value.filterNot { it.id == id }
    }

    /** Re-synchronizes from the listener's full active set. */
    fun syncFromListener() {
        val listener = listenerProvider() ?: return
        val sbns = runCatching { listener.activeNotifications?.toList() }.getOrNull() ?: return
        replaceAll(sbns)
    }

    fun replaceAll(sbns: List<StatusBarNotification>) {
        active.clear()
        val items = sbns.mapNotNull { sbn ->
            StatusBarNotificationMapper.toItem(sbn)?.also { active[it.id] = sbn }
        }
        _notifications.value = items
    }

    /** Niagara-style lockdown: drop every cached notification from memory. */
    fun onLockdownPurge() {
        active.clear()
        _notifications.value = emptyList()
    }

    override suspend fun sendReply(notificationId: String, replyText: String): Boolean {
        if (replyText.isBlank()) return false
        val sbn = active[notificationId] ?: return false
        return RemoteInputDispatcher.reply(context, sbn, replyText)
    }

    override suspend fun dismiss(notificationId: String) {
        active.remove(notificationId)
        _notifications.value = _notifications.value.filterNot { it.id == notificationId }
        val listener = listenerProvider() ?: return
        runCatching { listener.cancelNotification(notificationId) }
    }

    override suspend fun requestRebind() {
        val component = listenerComponent ?: return
        runCatching { NotificationListenerService.requestRebind(component) }
    }

    fun activeNotification(notificationId: String): StatusBarNotification? =
        active[notificationId]

    /**
     * Opens the posted notification identified by [notificationId] (the SBN
     * key) by sending its contentIntent — the same PendingIntent the SystemUI
     * row fires on tap. On API 34+ the send opts into background activity
     * starts so the target can come forward even when the shade was opened
     * from a non-activity context. Returns false when the notification is
     * unknown or carries no content intent.
     */
    fun openNotification(notificationId: String): Boolean {
        val sbn = active[notificationId] ?: return false
        val contentIntent = sbn.notification?.contentIntent ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                    )
                    .toBundle()
                contentIntent.send(context, 0, null, null, null, null, options)
            } else {
                contentIntent.send()
            }
            true
        }.getOrDefault(false)
    }
}
