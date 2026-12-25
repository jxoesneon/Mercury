package dev.mercury.launcher.platform.android

import android.app.AppOpsManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings

/**
 * Permission-state helper for PACKAGE_USAGE_STATS. Complements the
 * [AndroidUsageStatsAdapter] read APIs — the app lane checks this before
 * surfacing usage-aware features.
 */
class UsageAccessInspector(private val context: Context) {

    /** True when AppOps reports GET_USAGE_STATS allowed for this app. */
    fun hasUsageAccess(): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = runCatching {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        }.getOrNull() ?: return false
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Heuristic fallback some OEMs need: an empty stats window still proves the
     * permission was granted (denied queries return an empty list too, so this
     * only disambiguates alongside [hasUsageAccess]).
     */
    fun canQueryUsageStats(): Boolean = hasUsageAccess()
}

/**
 * Settings/system entry points used by the app lane. Every intent is returned
 * un-started; launching stays in the app lane so flags/scoping stay there.
 */
object SystemSettingsIntents {
    const val ACTION_PRIVATE_SPACE_SETTINGS = "android.settings.PRIVATE_SPACE_SETTINGS"

    fun usageAccessSettings(): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)

    fun notificationListenerSettings(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    /** Detail page for a specific notification listener (API 30+). */
    fun notificationListenerDetail(component: ComponentName): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())

    fun homeSettings(): Intent =
        Intent(Settings.ACTION_HOME_SETTINGS)

    fun defaultAppsSettings(): Intent =
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)

    /** Best-effort private-space settings entry point (API 35+). */
    fun privateSpaceSettings(): Intent =
        Intent(ACTION_PRIVATE_SPACE_SETTINGS)

    /**
     * System "set as default home" role request when the role manager supports
     * it; falls back to the plain home-settings intent.
     */
    fun defaultHomeRequest(context: Context): Intent {
        val roleManager = context.getSystemService(RoleManager::class.java)
        val roleIntent = runCatching {
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME)
            } else {
                null
            }
        }.getOrNull()
        return roleIntent ?: homeSettings()
    }

    fun canResolve(context: Context, intent: Intent): Boolean = runCatching {
        intent.resolveActivity(context.packageManager) != null
    }.getOrDefault(false)

    /** Resolves the first intent that can actually be handled. */
    fun firstResolvable(context: Context, vararg intents: Intent): Intent? =
        intents.firstOrNull { canResolve(context, it) }
}
