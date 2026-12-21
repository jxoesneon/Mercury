package dev.mercury.launcher.domain.port

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.WallpaperPalette
import kotlinx.coroutines.flow.Flow

interface AppCatalogPort {
    val apps: Flow<List<AppEntry>>
    suspend fun launchApp(key: AppKey): Boolean
    suspend fun isDefaultLauncher(): Boolean
    suspend fun requestUnarchive(key: AppKey): Boolean
}

interface NotificationPort {
    val notifications: Flow<List<NotificationItem>>
    suspend fun sendReply(notificationId: String, replyText: String): Boolean
    suspend fun dismiss(notificationId: String)
    suspend fun requestRebind()
}

interface WidgetHostPort {
    fun allocateWidgetId(): Int
    fun deleteWidgetId(appWidgetId: Int)
    fun startListening(): Result<Unit>
    fun stopListening()
}

interface UsageStatsPort {
    suspend fun usageMinutesToday(packageName: String): Int
    suspend fun totalLaunches(packageName: String): Int
}

interface WallpaperPort {
    val palette: Flow<WallpaperPalette>
}

interface ClockPort {
    fun nowEpochMs(): Long
}
