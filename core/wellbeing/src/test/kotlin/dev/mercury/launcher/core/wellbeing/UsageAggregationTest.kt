package dev.mercury.launcher.core.wellbeing

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class UsageAggregationTest {

    @Test
    fun `empty input aggregates to zero`() {
        UsageAggregation.aggregateUsage(emptyList(), todayEpochDay = 20_000) shouldBe (0 to 0)
    }

    @Test
    fun `today and trailing seven-day window are summed inclusively`() {
        val entries = listOf(
            19_994L to 10, // 6 days ago: inside the week window
            19_999L to 20, // yesterday
            20_000L to 30, // today
        )
        UsageAggregation.aggregateUsage(entries, todayEpochDay = 20_000) shouldBe (30 to 60)
    }

    @Test
    fun `days older than the week window are excluded`() {
        val entries = listOf(
            19_993L to 100, // 7 days ago: outside the trailing-7 window
            19_994L to 5, // 6 days ago: inside
            20_000L to 7,
        )
        UsageAggregation.aggregateUsage(entries, todayEpochDay = 20_000) shouldBe (7 to 12)
    }

    @Test
    fun `duplicate days are summed and future days ignored`() {
        val entries = listOf(
            20_000L to 10,
            20_000L to 15,
            20_001L to 99, // future day: outside the window entirely
        )
        UsageAggregation.aggregateUsage(entries, todayEpochDay = 20_000) shouldBe (25 to 25)
    }

    @Test
    fun `negative minute samples are clamped to zero`() {
        val entries = listOf(
            20_000L to -40,
            19_999L to 10,
        )
        UsageAggregation.aggregateUsage(entries, todayEpochDay = 20_000) shouldBe (0 to 10)
    }
}
