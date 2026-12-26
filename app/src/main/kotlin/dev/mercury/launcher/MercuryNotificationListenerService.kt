package dev.mercury.launcher

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.NotificationPriority
import dev.mercury.launcher.domain.model.ProfileType
import dev.mercury.launcher.platform.android.NotificationBridgeRegistry
import dev.mercury.launcher.platform.android.ProfileScanner
import dev.mercury.launcher.runtime.NotificationBridge
import dev.mercury.launcher.platform.android.NotificationBridge as PlatformNotificationBridge

/**
 * Bridges posted/removed notifications into [NotificationBridge]. Opt-in via the
 * notification-listener settings screen; when the permission is absent the service is
 * simply never bound and every callback is a no-op.
 *
 * Lockdown purge: [REASON_LOCKDOWN] (Android 15 lockdown / profile-off) clears every
 * cached payload immediately (@MER-NOTIF-02).
 */
class MercuryNotificationListenerService : NotificationListenerService() {

    private val bridge: NotificationBridge?
        get() = (application as? MercuryApplication)?.runtime?.notificationBridge

    /**
     * Runtime-owned platform bridge that keeps live [StatusBarNotification]s so
     * `sendReply`/`dismiss` (RemoteInput / cancelNotification) actually work.
     * Attached to [NotificationBridgeRegistry] while this listener is bound.
     */
    private val platformBridge: PlatformNotificationBridge?
        get() = (application as? MercuryApplication)?.runtime?.platformNotificationBridge

    /**
     * Resolves sbn users against the profile classifier so previews/badges are
     * keyed per profile. Lazily constructed: the service context is not ready
     * at field-initialization time on some OEM builds.
     */
    private val profileScanner: ProfileScanner by lazy { ProfileScanner(this) }

    /**
     * Profile the sbn's user belongs to. Fail-safe: PERSONAL only when the user
     * type is unresolvable — resolved non-self profiles are never folded into
     * PERSONAL, so cross-profile content never mixes.
     */
    private fun StatusBarNotification.profileTypeOf(): ProfileType {
        val user = runCatching { this.user }.getOrNull() ?: return ProfileType.PERSONAL
        return runCatching { profileScanner.classifyOrNull(user) }.getOrNull()
            ?: ProfileType.PERSONAL
    }

    override fun onListenerConnected() {
        runCatching { NotificationBridgeRegistry.registerListener(this) }
        platformBridge?.let { live ->
            runCatching { NotificationBridgeRegistry.attachBridge(live) }
            runCatching { live.replaceAll(activeNotifications?.toList().orEmpty()) }
        }
        val items = runCatching {
            activeNotifications.orEmpty().mapNotNull { sbn ->
                sbn.toNotificationItem()?.let { it to sbn.profileTypeOf() }
            }
        }.getOrDefault(emptyList())
        bridge?.onPostedAllWithProfiles(items)
        // While the listener was unbound the system could dismiss notifications
        // without notifying us; drop every runtime copy the live set no longer
        // carries so ghost badges/previews cannot outlive their notification.
        bridge?.reconcile(items.mapTo(HashSet()) { it.first.id })
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        runCatching { platformBridge?.onNotificationPosted(sbn) }
        sbn?.let { notification ->
            notification.toNotificationItem()?.let { bridge?.onPosted(it, notification.profileTypeOf()) }
        }
    }

    override fun onNotificationPosted(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
    ) {
        // Channel importance is only visible through the ranking snapshot;
        // NotificationManager.getNotificationChannel cannot see other apps'
        // channels, so without this every channel-based notification would
        // fall back to the deprecated priority field and route to the inline
        // surface regardless of its real importance.
        val channelImportance = runCatching {
            val key = sbn?.key ?: return@runCatching null
            val ranking = NotificationListenerService.Ranking()
            if (rankingMap?.getRanking(key, ranking) == true) ranking.importance else null
        }.getOrNull()
        runCatching { platformBridge?.onNotificationPosted(sbn) }
        sbn?.let { notification ->
            notification.toNotificationItem(channelImportance)
                ?.let { bridge?.onPosted(it, notification.profileTypeOf()) }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        runCatching { platformBridge?.onNotificationRemoved(sbn) }
        sbn?.key?.let { bridge?.onRemoved(it) }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int,
    ) {
        if (reason == NotificationListenerService.REASON_LOCKDOWN) {
            runCatching { platformBridge?.onLockdownPurge() }
            bridge?.onLockdown()
        } else {
            runCatching { platformBridge?.onNotificationRemoved(sbn) }
            sbn?.key?.let { bridge?.onRemoved(it) }
        }
    }

    override fun onListenerDisconnected() {
        runCatching { NotificationBridgeRegistry.unregisterListener(this) }
        // Isolate a dropped binder instead of letting ROLE_HOME lose notifications.
        runCatching {
            requestRebind(ComponentName(this, MercuryNotificationListenerService::class.java))
        }
    }

    override fun onDestroy() {
        runCatching { NotificationBridgeRegistry.unregisterListener(this) }
        platformBridge?.let { live ->
            runCatching { NotificationBridgeRegistry.detachBridge(live) }
        }
        super.onDestroy()
    }

    private fun StatusBarNotification.toNotificationItem(
        rankingChannelImportance: Int? = null,
    ): NotificationItem? {
        val pkg = runCatching { packageName }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val sbnKey = runCatching { key }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val notification = notification ?: return null
        // Group summaries aggregate their children: surfacing one as a
        // notification makes dismiss/reply/open act on the whole group.
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val hasReplyAction = notification.actions
            ?.any { action -> action.remoteInputs?.isNotEmpty() == true } == true
        val isSensitive = notification.visibility == Notification.VISIBILITY_SECRET
        return runCatching {
            NotificationItem(
                id = sbnKey,
                packageName = pkg,
                title = title,
                text = text,
                timestampEpochMs = postTime.coerceAtLeast(0L),
                isOngoing = isOngoing,
                isSensitiveRedacted = isSensitive,
                hasReplyAction = hasReplyAction,
                priority = rankingChannelImportance
                    ?.let { priorityFromChannelImportance(it) }
                    ?: resolvePriority(notification),
            )
        }.getOrNull()
    }

    private fun priorityFromChannelImportance(importance: Int): NotificationPriority = when {
        importance >= NotificationManager.IMPORTANCE_HIGH -> NotificationPriority.HIGH
        importance == NotificationManager.IMPORTANCE_DEFAULT -> NotificationPriority.DEFAULT
        else -> NotificationPriority.LOW
    }

    private fun StatusBarNotification.resolvePriority(notification: Notification): NotificationPriority {
        val channelImportance = runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            notification.channelId?.let { nm?.getNotificationChannel(it)?.importance }
        }.getOrNull()
        if (channelImportance != null) {
            return when {
                channelImportance >= NotificationManager.IMPORTANCE_HIGH -> NotificationPriority.HIGH
                channelImportance == NotificationManager.IMPORTANCE_DEFAULT -> NotificationPriority.DEFAULT
                channelImportance <= NotificationManager.IMPORTANCE_NONE -> NotificationPriority.LOW
                else -> NotificationPriority.LOW
            }
        }
        @Suppress("DEPRECATION")
        return when (notification.priority) {
            Notification.PRIORITY_MAX, Notification.PRIORITY_HIGH -> NotificationPriority.HIGH
            Notification.PRIORITY_LOW, Notification.PRIORITY_MIN -> NotificationPriority.LOW
            else -> NotificationPriority.DEFAULT
        }
    }
}
