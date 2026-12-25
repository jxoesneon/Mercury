package dev.mercury.launcher.runtime

import dev.mercury.launcher.core.wellbeing.LaunchGateDecision
import dev.mercury.launcher.core.wellbeing.UsageBreakerEngine
import dev.mercury.launcher.core.wellbeing.WellbeingPolicy
import dev.mercury.launcher.domain.port.UsageStatsPort
import java.util.Calendar

/**
 * Launch gating (@MER-WELL-01): consults [UsageStatsPort] for today's foreground minutes
 * and evaluates [UsageBreakerEngine]. Fails closed: without PACKAGE_USAGE_STATS access
 * the adapter reports zero minutes and the decision degrades to [LaunchGateDecision.Allow].
 */
class UsageGate(
    private val usageStats: UsageStatsPort,
    private val policyProvider: () -> WellbeingPolicy,
    private val hourOfDay: () -> Int = { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) },
) {
    suspend fun evaluate(packageName: String): LaunchGateDecision {
        val policy = policyProvider()
        if (!policy.enabled) return LaunchGateDecision.Allow
        val minutes = runCatching { usageStats.usageMinutesToday(packageName) }.getOrDefault(0)
        return runCatching {
            UsageBreakerEngine.evaluateLaunch(packageName, minutes, hourOfDay(), policy)
        }.getOrDefault(LaunchGateDecision.Allow)
    }
}
