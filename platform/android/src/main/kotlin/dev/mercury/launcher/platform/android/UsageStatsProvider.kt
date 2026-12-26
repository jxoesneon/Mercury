package dev.mercury.launcher.platform.android

import android.app.usage.UsageStatsManager
import android.content.Context

/**
 * Multi-day per-app usage queries on top of [UsageStatsManager]. Complements
 * [AndroidUsageStatsAdapter] (which serves the domain port) with raw aggregate
 * queries for the wellbeing/insights features.
 *
 * Threading: [queryPerAppUsage] performs a synchronous binder round-trip that
 * can take tens of milliseconds — callers MUST invoke it off the main thread
 * (e.g. `withContext(Dispatchers.IO)`), the same convention [UsageGate] uses
 * for `queryUsageStats`. This class deliberately does not hide the blocking
 * nature behind a suspend API; the caller picks the dispatcher.
 */
class UsageStatsProvider(
    private val context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** PACKAGE_USAGE_STATS permission state, via AppOps. Fail-closed. */
    fun hasUsageAccess(): Boolean = UsageAccessInspector(context).hasUsageAccess()

    /**
     * Minutes of foreground time per package over the trailing [daysBack]
     * window ending now. Packages with less than one minute of use are
     * omitted. Returns an empty map when access is missing, the service is
     * unavailable, [daysBack] is not positive, or the platform call fails —
     * callers never see an exception.
     *
     * Blocking binder call — do not invoke on the main thread.
     */
    fun queryPerAppUsage(daysBack: Int): Map<String, Long> {
        if (daysBack <= 0) return emptyMap()
        if (!hasUsageAccess()) return emptyMap()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyMap()
        val now = clock()
        val start = (now - daysBack * DAY_MS).coerceAtLeast(0L)
        if (start >= now) return emptyMap()
        val stats = runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, start, now)
        }.getOrNull() ?: return emptyMap()
        return stats
            .groupingBy { it.packageName }
            .fold(0L) { acc, stat -> acc + stat.totalTimeInForeground }
            .mapValues { (_, ms) -> ms / MINUTE_MS }
            .filterValues { minutes -> minutes > 0L }
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val MINUTE_MS = 60_000L
    }
}
