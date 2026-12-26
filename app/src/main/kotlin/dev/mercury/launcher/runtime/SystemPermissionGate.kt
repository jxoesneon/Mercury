package dev.mercury.launcher.runtime

import android.Manifest
import android.app.AppOpsManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/**
 * Read-only checks + "open the right Settings screen" intents for the opt-in platform
 * permissions Mercury uses. Every check fails closed (returns false) on any error so the
 * launcher shell degrades gracefully instead of crashing the HOME role.
 */
object SystemPermissionGate {

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return runCatching {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun hasUsageAccess(context: Context): Boolean {
        return runCatching {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
            val mode = appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                context.packageName,
            )
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        return runCatching {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ) ?: return false
            val listener = android.content.ComponentName(
                context,
                dev.mercury.launcher.MercuryNotificationListenerService::class.java,
            )
            flattenedListContainsComponent(enabled, listener)
        }.getOrDefault(false)
    }

    /**
     * Whether [serviceClass] of this app appears in the colon-separated
     * `enabled_accessibility_services` flattened-component list.
     */
    fun isAccessibilityServiceEnabled(context: Context, serviceClass: Class<*>): Boolean {
        return runCatching {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            flattenedListContainsComponent(
                enabled,
                android.content.ComponentName(context, serviceClass),
            )
        }.getOrDefault(false)
    }

    /**
     * Exact component membership test for a colon-separated flattened
     * component list (`pkg/class:pkg2/class2:...`). Substring matching is
     * wrong both ways: a foreign package whose name merely CONTAINS this
     * package as a substring false-positives, and short-vs-long flattening
     * differences false-negative. Splits on ':' and compares both the long
     * (`pkg/pkg.Class`) and short (`pkg/.Class`) flattened forms of the full
     * component.
     */
    fun flattenedListContainsComponent(flattened: String, component: android.content.ComponentName): Boolean {
        if (flattened.isBlank()) return false
        val long = component.flattenToString()
        val short = component.flattenToShortString()
        return flattened.split(':').any { entry ->
            entry == long || entry == short
        }
    }

    fun usageAccessSettingsIntent(): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun notificationListenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun accessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun appNotificationSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Home-role request via RoleManager (API 29+). Returns null when the role is already
     * held or unavailable; callers should treat null as "no action needed / unsupported".
     */
    fun requestHomeRoleIntent(context: Context): Intent? {
        return runCatching {
            val roleManager = context.getSystemService(RoleManager::class.java) ?: return null
            if (!roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) return null
            if (roleManager.isRoleHeld(RoleManager.ROLE_HOME)) return null
            roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME)
        }.getOrNull()
    }
}
