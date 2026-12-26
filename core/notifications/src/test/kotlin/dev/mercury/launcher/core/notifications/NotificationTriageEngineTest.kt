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

    @Test
    fun `digest flush never republishes sensitive redacted content`() {
        val engine = NotificationTriageEngine(
            rules = NotificationTriageRules(digestIntervalMinutes = 15),
            initialEpochMs = 0L,
        )
        engine.onNotificationPosted(
            NotificationItem("otp", "com.bank", "Bank", "123456", 10L, isSensitiveRedacted = true, priority = NotificationPriority.LOW),
        )
        engine.onNotificationPosted(
            NotificationItem("news", "com.news", "News", "Headline", 20L, priority = NotificationPriority.LOW),
        )

        val flushed = engine.flushDueDigest(15 * 60_000L)
        flushed.map { it.id } shouldContainExactly listOf("news")
        engine.snapshot().pendingDigest.shouldBeEmpty()
    }

    @Test
    fun `unchanged rules are idempotent and preserve digest schedule`() {
        val rules = NotificationTriageRules(digestIntervalMinutes = 60)
        val engine = NotificationTriageEngine(rules, initialEpochMs = 1_000L)
        val originalSchedule = engine.snapshot().nextDigestEpochMs

        engine.updateRules(rules.copy(), nowEpochMs = 999_999L)
        engine.snapshot().nextDigestEpochMs shouldBe originalSchedule

        engine.updateRules(rules.copy(digestIntervalMinutes = 30), nowEpochMs = 2_000L)
        engine.snapshot().nextDigestEpochMs shouldBe 2_000L + 30 * 60_000L
    }

    @Test
    fun `muted wins over urgent and urgent whitelist-mode alerts stay inline`() {
        val rules = NotificationTriageRules(
            whitelistMode = true,
            whitelistedPackages = setOf("com.vip"),
            mutedPackages = setOf("com.muted"),
        )
        val mutedUrgent = NotificationItem("m", "com.muted", "Mute", "secret", 1L, priority = NotificationPriority.URGENT)
        val urgent = NotificationItem("u", "com.other", "Alarm", "now", 2L, priority = NotificationPriority.URGENT)
        val whitelistedDefault = NotificationItem("w", "com.vip", "VIP", "hi", 3L, priority = NotificationPriority.DEFAULT)

        NotificationTriageClassifier.classify(mutedUrgent, rules) shouldBe TriageBucket.SUPPRESSED
        NotificationTriageClassifier.classify(urgent, rules) shouldBe TriageBucket.INLINE
        NotificationTriageClassifier.classify(whitelistedDefault, rules) shouldBe TriageBucket.INLINE
    }

    @Test
    fun `rule changes retriage already active items into their new buckets`() {
        val initial = NotificationTriageRules(whitelistMode = false)
        val engine = NotificationTriageEngine(initial, initialEpochMs = 0L)
        val low = NotificationItem("low", "com.news", "News", "Headline", 10L, priority = NotificationPriority.LOW)
        val regular = NotificationItem("regular", "com.chat", "Chat", "Hi", 20L, priority = NotificationPriority.DEFAULT)
        engine.onNotificationPosted(low)
        engine.onNotificationPosted(regular)
        engine.snapshot().pendingDigest.map { it.id } shouldContainExactly listOf("low")
        engine.snapshot().inlineNotifications.map { it.id } shouldContainExactly listOf("regular")

        engine.updateRules(initial.copy(whitelistMode = true, whitelistedPackages = setOf("com.news")), nowEpochMs = 100L)
        engine.snapshot().inlineNotifications.map { it.id } shouldContainExactly listOf("low")
        engine.snapshot().pendingDigest.map { it.id } shouldContainExactly listOf("regular")

        engine.updateRules(initial.copy(mutedPackages = setOf("com.news")), nowEpochMs = 200L)
        engine.snapshot().inlineNotifications.map { it.id } shouldContainExactly listOf("regular")
        engine.snapshot().pendingDigest.shouldBeEmpty()
    }
}
