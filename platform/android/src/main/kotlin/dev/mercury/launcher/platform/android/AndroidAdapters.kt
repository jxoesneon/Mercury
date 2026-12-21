package dev.mercury.launcher.platform.android

import android.app.role.RoleManager
import android.app.usage.UsageStatsManager
import android.appwidget.AppWidgetHost
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.ProfileType
import dev.mercury.launcher.domain.model.WallpaperPalette
import dev.mercury.launcher.domain.port.AppCatalogPort
import dev.mercury.launcher.domain.port.ClockPort
import dev.mercury.launcher.domain.port.NotificationPort
import dev.mercury.launcher.domain.port.UsageStatsPort
import dev.mercury.launcher.domain.port.WallpaperPort
import dev.mercury.launcher.domain.port.WidgetHostPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class AndroidRoleAndCatalogAdapter(
    private val context: Context,
) : AppCatalogPort {
    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    override val apps: Flow<List<AppEntry>> = _apps.asStateFlow()

    fun refreshCatalog(): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        val entries = resolved.mapNotNull { info ->
            val act = info.activityInfo ?: return@mapNotNull null
            val label = info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: act.packageName
            AppEntry(
                key = AppKey(act.packageName, act.name, ProfileType.PERSONAL),
                label = label,
            )
        }
        _apps.value = entries
        return entries
    }

    override suspend fun launchApp(key: AppKey): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(key.packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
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

    override suspend fun requestUnarchive(key: AppKey): Boolean {
        if (key.packageName.isBlank()) return false
        return runCatching {
            context.packageManager.packageInstaller != null
        }.getOrDefault(false)
    }
}

class CrashGuardedWidgetHostAdapter(
    private val host: AppWidgetHost,
) : WidgetHostPort {
    override fun allocateWidgetId(): Int = host.allocateAppWidgetId()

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
    override suspend fun usageMinutesToday(packageName: String): Int {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return 0
        val now = clock.nowEpochMs()
        val start = (now - 86_400_000L).coerceAtLeast(0L)
        val stats = runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now)
        }.getOrNull() ?: return 0
        val totalMs = stats.filter { it.packageName == packageName }.sumOf { it.totalTimeInForeground }
        return (totalMs / 60_000L).toInt()
    }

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

class AndroidWallpaperPaletteAdapter(
    initial: WallpaperPalette = WallpaperPalette(
        primaryArgb = 0xFF1A1C1E.toInt(),
        secondaryArgb = 0xFF2E3236.toInt(),
        tertiaryArgb = 0xFF4F8FF7.toInt(),
        supportsDarkText = false,
        supportsDarkTheme = true,
    ),
) : WallpaperPort {
    private val _palette = MutableStateFlow(initial)
    override val palette: Flow<WallpaperPalette> = _palette.asStateFlow()

    fun updatePalette(
        primaryArgb: Int,
        secondaryArgb: Int,
        tertiaryArgb: Int,
        supportsDarkText: Boolean,
        supportsDarkTheme: Boolean = !supportsDarkText,
    ) {
        _palette.value = WallpaperPalette(primaryArgb, secondaryArgb, tertiaryArgb, supportsDarkText, supportsDarkTheme)
    }
}

class SystemClockAdapter : ClockPort {
    override fun nowEpochMs(): Long = System.currentTimeMillis()
}
