package dev.mercury.launcher.platform.android

import android.app.usage.UsageStatsManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.port.ClockPort
import dev.mercury.launcher.domain.port.NotificationPort
import dev.mercury.launcher.domain.port.UsageStatsPort
import dev.mercury.launcher.domain.port.WidgetHostPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId

class CrashGuardedWidgetHostAdapter(
    private val host: AppWidgetHost,
) : WidgetHostPort {
    override fun allocateWidgetId(): Int = runCatching {
        host.allocateAppWidgetId()
    }.getOrDefault(AppWidgetManager.INVALID_APPWIDGET_ID)

    override fun deleteWidgetId(appWidgetId: Int) {
        runCatching { host.deleteAppWidgetId(appWidgetId) }
    }

    override fun startListening(): Result<Unit> = runCatching {
        host.startListening()
    }

    override fun stopListening() {
        runCatching { host.stopListening() }
    }
}

class AndroidNotificationAdapter(
    private val onReplyDispatch: (String, String) -> Boolean = { _, _ -> false },
    private val onDismissDispatch: (String) -> Unit = {},
    private val onRebindDispatch: () -> Unit = {},
) : NotificationPort {
    private val _notifications = MutableStateFlow<List<NotificationItem>>(emptyList())
    override val notifications: Flow<List<NotificationItem>> = _notifications.asStateFlow()

    fun updateActive(items: List<NotificationItem>) {
        _notifications.value = items
    }

    fun onLockdownPurge() {
        _notifications.value = emptyList()
    }

    override suspend fun sendReply(notificationId: String, replyText: String): Boolean {
        if (replyText.isBlank()) return false
        return onReplyDispatch(notificationId, replyText)
    }

    override suspend fun dismiss(notificationId: String) {
        _notifications.value = _notifications.value.filterNot { it.id == notificationId }
        onDismissDispatch(notificationId)
    }

    override suspend fun requestRebind() {
        onRebindDispatch()
    }
}

class AndroidUsageStatsAdapter(
    private val context: Context,
    private val clock: ClockPort = SystemClockAdapter(),
) : UsageStatsPort {
    /** PACKAGE_USAGE_STATS permission state; fail-closed. */
    fun hasUsageAccess(): Boolean = UsageAccessInspector(context).hasUsageAccess()

    /** Settings intent the app lane can launch to request the permission. */
    fun usageAccessSettingsIntent(): Intent =
        SystemSettingsIntents.usageAccessSettings()

    override suspend fun usageMinutesToday(packageName: String): Int {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return 0
        val now = clock.nowEpochMs()
        val start = startOfLocalDayEpochMs(now)
        val stats = runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now)
        }.getOrNull() ?: return 0
        val totalMs = stats.filter { it.packageName == packageName }.sumOf { it.totalTimeInForeground }
        return (totalMs / 60_000L).toInt()
    }

    /** Local-calendar midnight for [epochMs] in the device's current zone. */
    internal fun startOfLocalDayEpochMs(
        epochMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long = Instant.ofEpochMilli(epochMs)
        .atZone(zoneId)
        .toLocalDate()
        .atStartOfDay(zoneId)
        .toInstant()
        .toEpochMilli()
        .coerceAtLeast(0L)

    override suspend fun totalLaunches(packageName: String): Int {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return 0
        val now = clock.nowEpochMs()
        val start = (now - 86_400_000L).coerceAtLeast(0L)
        val stats = runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now)
        }.getOrNull() ?: return 0
        return stats.count { it.packageName == packageName && it.lastTimeUsed > 0L }
    }
}

class SystemClockAdapter : ClockPort {
    override fun nowEpochMs(): Long = System.currentTimeMillis()
}
