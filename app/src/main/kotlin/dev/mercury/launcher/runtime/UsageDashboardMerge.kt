package dev.mercury.launcher.runtime

import dev.mercury.launcher.domain.model.UsageStatEntry

/**
 * Pure merge behind `MercuryRuntime.refreshUsageDashboard`: combines the
 * platform usage windows (trailing 24 h "today" and trailing 7 days) with the
 * store's local launch counts.
 *
 * Launch stats are keyed by canonical id (`pkg/activity#PROFILE`); counts
 * collapse to the package segment so multi-activity or multi-profile apps
 * accumulate into one row. Entries come from the UNION of both usage windows —
 * an app used only earlier in the week still appears (minutesToday = 0).
 * Sorted by minutes-today desc, then minutes-week desc, then package name for
 * stable ordering. Invalid rows (blank keys can never occur from the platform,
 * but defensive construction can throw) are dropped rather than aborting the
 * whole dashboard.
 */
internal fun mergeUsageEntries(
    todayMinutes: Map<String, Long>,
    weekMinutes: Map<String, Long>,
    launchStats: Map<String, LaunchStat>,
): List<UsageStatEntry> {
    val launchesByPackage = HashMap<String, Int>()
    for ((canonicalId, stat) in launchStats) {
        val pkg = canonicalId.substringBefore('/')
        if (pkg.isBlank()) continue
        launchesByPackage[pkg] = (launchesByPackage[pkg] ?: 0) + stat.count.coerceAtLeast(0)
    }
    val packages = (todayMinutes.keys + weekMinutes.keys).toSortedSet()
    return packages.mapNotNull { pkg ->
        runCatching {
            UsageStatEntry(
                packageName = pkg,
                minutesToday = (todayMinutes[pkg] ?: 0L).coerceInIntRange(),
                minutesWeek = (weekMinutes[pkg] ?: 0L).coerceInIntRange(),
                launchCount = launchesByPackage[pkg] ?: 0,
            )
        }.getOrNull()
    }.sortedWith(
        compareByDescending<UsageStatEntry> { it.minutesToday }
            .thenByDescending { it.minutesWeek }
            .thenBy { it.packageName },
    )
}

/** Minutes arrive as Long from the platform; the domain model stores Int. */
private fun Long.coerceInIntRange(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
