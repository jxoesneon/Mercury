package dev.mercury.launcher.core.wellbeing

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class UsageBreakerEngineTest {

    @Test
    fun `evaluates disabled, allow, gentle nudge, and strict delay decisions`() {
        val disabled = WellbeingPolicy(enabled = false)
        UsageBreakerEngine.evaluateLaunch("com.social", 90, 23, disabled) shouldBe LaunchGateDecision.Allow

        val policy = WellbeingPolicy(
            enabled = true,
            gentleNudgeMinutes = 30,
            strictLaunchDelaySeconds = 15,
            strictPackages = setOf("com.social"),
            quietStartHour = 22,
            quietEndHour = 7,
        )

        UsageBreakerEngine.evaluateLaunch("com.notes", 10, 12, policy) shouldBe LaunchGateDecision.Allow
        UsageBreakerEngine.evaluateLaunch("com.notes", 30, 12, policy) shouldBe LaunchGateDecision.GentleBreakNudge(30)
        UsageBreakerEngine.evaluateLaunch("com.social", 5, 14, policy) shouldBe
            LaunchGateDecision.StrictDelayCountdown(15, "Strict focus delay")
        UsageBreakerEngine.evaluateLaunch("com.social", 5, 23, policy) shouldBe
            LaunchGateDecision.StrictDelayCountdown(15, "Quiet hours focus lock")

        val noDelay = policy.copy(strictLaunchDelaySeconds = 0)
        UsageBreakerEngine.evaluateLaunch("com.social", 5, 23, noDelay) shouldBe LaunchGateDecision.Allow
    }

    @Test
    fun `quiet hour range handles overnight and daytime spans and validates inputs`() {
        val overnight = WellbeingPolicy(quietStartHour = 22, quietEndHour = 7)
        overnight.isQuietHour(22).shouldBeTrue()
        overnight.isQuietHour(3).shouldBeTrue()
        overnight.isQuietHour(12).shouldBeFalse()

        val daytime = WellbeingPolicy(quietStartHour = 9, quietEndHour = 17)
        daytime.isQuietHour(10).shouldBeTrue()
        daytime.isQuietHour(18).shouldBeFalse()

        val allDay = WellbeingPolicy(quietStartHour = 8, quietEndHour = 8)
        (0..23).forEach { hour -> allDay.isQuietHour(hour).shouldBeTrue() }

        shouldThrow<IllegalArgumentException> { WellbeingPolicy(gentleNudgeMinutes = 0) }
        shouldThrow<IllegalArgumentException> { WellbeingPolicy(gentleNudgeMinutes = 481) }
        shouldThrow<IllegalArgumentException> { WellbeingPolicy(strictLaunchDelaySeconds = -1) }
        shouldThrow<IllegalArgumentException> { WellbeingPolicy(strictLaunchDelaySeconds = 121) }
        shouldThrow<IllegalArgumentException> { WellbeingPolicy(quietStartHour = -1) }
        shouldThrow<IllegalArgumentException> { WellbeingPolicy(quietStartHour = 24) }
        shouldThrow<IllegalArgumentException> { WellbeingPolicy(quietEndHour = -1) }
        shouldThrow<IllegalArgumentException> { WellbeingPolicy(quietEndHour = 24) }
        shouldThrow<IllegalArgumentException> { overnight.isQuietHour(24) }
        shouldThrow<IllegalArgumentException> { overnight.isQuietHour(-1) }
        shouldThrow<IllegalArgumentException> { UsageBreakerEngine.evaluateLaunch("a", -1, 10, overnight) }
    }
}
