package dev.mercury.launcher.core.wellbeing

data class WellbeingPolicy(
    val enabled: Boolean = true,
    val gentleNudgeMinutes: Int = 30,
    val strictLaunchDelaySeconds: Int = 0,
    val strictPackages: Set<String> = emptySet(),
    val quietStartHour: Int = 22,
    val quietEndHour: Int = 7,
) {
    init {
        require(gentleNudgeMinutes in 1..480) { "gentleNudgeMinutes must be in 1..480" }
        require(strictLaunchDelaySeconds in 0..120) { "strictLaunchDelaySeconds must be in 0..120" }
        require(quietStartHour in 0..23 && quietEndHour in 0..23) { "quiet hours must be in 0..23" }
    }

    fun isQuietHour(hourOfDay: Int): Boolean {
        require(hourOfDay in 0..23) { "hourOfDay must be in 0..23" }
        // Equal endpoints are a deliberate all-day focus lock, not a zero-length range.
        if (quietStartHour == quietEndHour) return true
        return if (quietStartHour < quietEndHour) {
            hourOfDay in quietStartHour until quietEndHour
        } else {
            hourOfDay >= quietStartHour || hourOfDay < quietEndHour
        }
    }
}

sealed interface LaunchGateDecision {
    data object Allow : LaunchGateDecision
    data class GentleBreakNudge(val minutesUsedToday: Int) : LaunchGateDecision
    data class StrictDelayCountdown(val delaySeconds: Int, val reason: String) : LaunchGateDecision
}

object UsageBreakerEngine {
    fun evaluateLaunch(
        packageName: String,
        minutesUsedToday: Int,
        currentHour: Int,
        policy: WellbeingPolicy,
    ): LaunchGateDecision {
        require(minutesUsedToday >= 0) { "minutesUsedToday must be non-negative" }
        if (!policy.enabled) return LaunchGateDecision.Allow

        val isStrictTarget = packageName in policy.strictPackages
        if (isStrictTarget && policy.strictLaunchDelaySeconds > 0) {
            val reason = if (policy.isQuietHour(currentHour)) "Quiet hours focus lock" else "Strict focus delay"
            return LaunchGateDecision.StrictDelayCountdown(policy.strictLaunchDelaySeconds, reason)
        }
        if (minutesUsedToday >= policy.gentleNudgeMinutes) {
            return LaunchGateDecision.GentleBreakNudge(minutesUsedToday)
        }
        return LaunchGateDecision.Allow
    }
}
