package dev.mercury.launcher.runtime

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Test

/** Pure merge logic behind MercuryRuntime.refreshUsageDashboard. */
class UsageDashboardMergeTest {

    @Test
    fun `empty inputs yield an empty dashboard`() {
        mergeUsageEntries(emptyMap(), emptyMap(), emptyMap()).shouldBeEmpty()
    }

    @Test
    fun `today and week windows merge per package`() {
        val result = mergeUsageEntries(
            todayMinutes = mapOf("com.a" to 30L),
            weekMinutes = mapOf("com.a" to 200L, "com.b" to 90L),
            launchStats = emptyMap(),
        )
        result.shouldContainExactly(
            dev.mercury.launcher.domain.model.UsageStatEntry("com.a", 30, 200, 0),
            dev.mercury.launcher.domain.model.UsageStatEntry("com.b", 0, 90, 0),
        )
    }

    @Test
    fun `launch stats collapse canonical ids to packages`() {
        val result = mergeUsageEntries(
            todayMinutes = mapOf("com.a" to 5L),
            weekMinutes = mapOf("com.a" to 5L),
            launchStats = mapOf(
                "com.a/com.a.Main#PERSONAL" to LaunchStat(3, 100L),
                "com.a/com.a.Other#WORK" to LaunchStat(2, 90L),
                "com.unused/com.unused.Main#PERSONAL" to LaunchStat(7, 80L),
            ),
        )
        result.size shouldBe 1
        result[0].launchCount shouldBe 5
    }

    @Test
    fun `sorted by minutes today then week then package`() {
        val result = mergeUsageEntries(
            todayMinutes = mapOf("com.z" to 10L, "com.a" to 10L, "com.m" to 50L),
            weekMinutes = mapOf("com.z" to 10L, "com.a" to 10L, "com.m" to 50L),
            launchStats = emptyMap(),
        )
        result.map { it.packageName } shouldBe listOf("com.m", "com.a", "com.z")
    }
}
