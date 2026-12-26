package dev.mercury.launcher.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.mercury.launcher.R
import dev.mercury.launcher.domain.model.NotificationItem

/**
 * Posts the scheduled non-urgent notification digest as a single grouped system
 * notification (@MER-NOTIF-01). Entirely opt-in: no-ops when POST_NOTIFICATIONS is not
 * granted. No content ever leaves the device.
 */
class DigestNotifier(
    private val context: Context,
    private val launchIntentFactory: () -> Intent,
) {

    fun ensureChannel() {
        runCatching {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.digest_channel_name),
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = context.getString(R.string.digest_channel_description)
                        setShowBadge(false)
                        // Defense-in-depth (@MER-NOTIF-01): digest lines carry
                        // notification content, so the channel never renders on
                        // the lock screen even before per-item triage filtering.
                        lockscreenVisibility = Notification.VISIBILITY_SECRET
                    },
                )
            }
        }
    }

    fun postDigest(items: List<NotificationItem>) {
        if (items.isEmpty()) return
        if (!SystemPermissionGate.canPostNotifications(context)) return
        runCatching {
            ensureChannel()
            val nm = context.getSystemService(NotificationManager::class.java) ?: return@runCatching

            val contentIntent = PendingIntent.getActivity(
                context,
                0,
                launchIntentFactory(),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val style = Notification.InboxStyle()
            items.take(MAX_INBOX_LINES).forEach { item ->
                style.addLine(
                    if (item.title.isBlank()) item.text else "${item.title}: ${item.text}",
                )
            }

            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(context.getString(R.string.digest_notification_title, items.size))
                .setContentText(items.first().let { "${it.title}: ${it.text}" })
                .setStyle(style)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setGroup(GROUP_KEY)
                // The channel is created VISIBILITY_SECRET, but existing installs
                // keep their original channel — pin the notification itself so
                // digest content never renders on the lock screen either way.
                .setVisibility(Notification.VISIBILITY_SECRET)
                .build()

            nm.notify(DIGEST_NOTIFICATION_ID, notification)
        }
    }

    fun cancelDigest() {
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(DIGEST_NOTIFICATION_ID)
        }
    }

    companion object {
        const val CHANNEL_ID = "mercury_digest"
        const val DIGEST_NOTIFICATION_ID = 0x4D44 // "MD"
        const val GROUP_KEY = "dev.mercury.launcher.DIGEST"
        private const val MAX_INBOX_LINES = 6
    }
}
