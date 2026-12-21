package dev.mercury.launcher.core.notifications

import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.NotificationPriority
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class NotificationTriageEngineTest {

    @Test
    fun `triages inline, digest, ongoing, muted, whitelist, and flushes due digest on schedule`() {
        val engine = NotificationTriageEngine(
            rules = NotificationTriageRules(
                digestIntervalMinutes = 60,
                whitelistMode = false,
                whitelistedPackages = setOf("com.vip"),
                mutedPackages = setOf("com.spam"),
            ),
            initialEpochMs = 1_000L,
        )

        val spam = NotificationItem("s1", "com.spam", "Promo", "Buy now", 1_100L)
        val ongoing = NotificationItem("o1", "com.rec", "Recording", "00:12", 1_200L, isOngoing = true)
        val low = NotificationItem("l1", "com.news", "News", "Headline", 1_300L, priority = NotificationPriority.LOW)
        val def = NotificationItem("d1", "com.chat", "Bob", "Hi", 1_400L, priority = NotificationPriority.DEFAULT)
        val urgent = NotificationItem("u1", "com.alarm", "Alarm", "Wake", 1_500L, priority = NotificationPriority.URGENT)

        listOf(spam, ongoing, low, def, urgent).forEach { engine.onNotificationPosted(it) }

        val snap = engine.snapshot()
        snap.inlineNotifications.map { it.id } shouldContainExactly listOf("u1", "d1")
        snap.pendingDigest.map { it.id } shouldContainExactly listOf("l1")
        snap.badgeCountsByPackage shouldBe mapOf("com.alarm" to 1, "com.chat" to 1, "com.news" to 1)
        snap.nextDigestEpochMs shouldBe 1_000L + 60 * 60_000L

        engine.flushDueDigest(1_000L + 30 * 60_000L).shouldBeEmpty()
        val flushed = engine.flushDueDigest(1_000L + 60 * 60_000L)
        flushed.map { it.id } shouldContainExactly listOf("l1")
        engine.snapshot().pendingDigest.shouldBeEmpty()

        engine.onNotificationRemoved("d1")
        engine.snapshot().inlineNotifications.map { it.id } shouldContainExactly listOf("u1")
    }

    @Test
    fun `whitelist mode batches non-whitelisted default alerts and lockdown purges everything`() {
        val engine = NotificationTriageEngine()
        engine.updateRules(
            NotificationTriageRules(
                digestIntervalMinutes = 30,
                whitelistMode = true,
                whitelistedPackages = setOf("com.vip"),
                showMinimalBadgesOnly = true,
            ),
            nowEpochMs = 5_000L,
        )

        val vip = NotificationItem("v1", "com.vip", "Boss", "Ping", 5_100L, priority = NotificationPriority.DEFAULT)
        val high = NotificationItem("h1", "com.bank", "Alert", "OTP", 5_200L, priority = NotificationPriority.HIGH)
        val regular = NotificationItem("r1", "com.social", "Like", "New like", 5_300L, priority = NotificationPriority.DEFAULT)

        engine.onNotificationPosted(vip)
        engine.onNotificationPosted(high)
        engine.onNotificationPosted(regular)

        engine.snapshot().inlineNotifications.map { it.id } shouldContainExactly listOf("h1", "v1")
        engine.snapshot().pendingDigest.map { it.id } shouldContainExactly listOf("r1")

        // Invariant 6: Lockdown immediately purges all cached notifications
        engine.onLockdown()
        engine.snapshot().inlineNotifications.shouldBeEmpty()
        engine.snapshot().pendingDigest.shouldBeEmpty()
        engine.snapshot().badgeCountsByPackage shouldBe emptyMap()

        shouldThrow<IllegalArgumentException> { NotificationTriageRules(digestIntervalMinutes = 14) }
        shouldThrow<IllegalArgumentException> { NotificationTriageRules(digestIntervalMinutes = 1441) }
    }
}
