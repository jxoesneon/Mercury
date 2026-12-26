package dev.mercury.launcher.runtime

import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.NotificationPriority
import dev.mercury.launcher.domain.model.ProfileType
import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * Cross-profile keying + reconcile contract: previews/badges are keyed
 * `packageName#PROFILETYPE` and stale items drop when the listener reconnects.
 */
class NotificationBridgeProfileTest {

    private var now = 1_000L

    private fun bridge() = NotificationBridge(
        clock = object : dev.mercury.launcher.domain.port.ClockPort {
            override fun nowEpochMs(): Long = now
        },
    )

    private fun item(id: String, pkg: String, priority: NotificationPriority = NotificationPriority.HIGH) =
        NotificationItem(
            id = id,
            packageName = pkg,
            title = "t$id",
            text = "x",
            timestampEpochMs = 1L,
            priority = priority,
        )

    @Test
    fun `same package in two profiles keys separately`() {
        val b = bridge()
        b.onPosted(item("1", "com.whatsapp"), ProfileType.PERSONAL)
        b.onPosted(item("2", "com.whatsapp"), ProfileType.WORK)

        val previews = b.previewsByProfileKey.value
        previews.keys shouldBe setOf("com.whatsapp#PERSONAL", "com.whatsapp#WORK")
        previews["com.whatsapp#PERSONAL"]!!.map { it.id } shouldBe listOf("1")
        previews["com.whatsapp#WORK"]!!.map { it.id } shouldBe listOf("2")

        b.badgesByProfileKey.value["com.whatsapp#PERSONAL"] shouldBe 1
        b.badgesByProfileKey.value["com.whatsapp#WORK"] shouldBe 1
    }

    @Test
    fun `legacy ingestion without profile resolves to PERSONAL`() {
        val b = bridge()
        b.onPosted(item("1", "com.slack"))
        b.previewsByProfileKey.value.keys shouldBe setOf("com.slack#PERSONAL")
    }

    @Test
    fun `reconcile drops notifications missing from active set`() {
        val b = bridge()
        b.onPosted(item("1", "com.a"), ProfileType.PERSONAL)
        b.onPosted(item("2", "com.b"), ProfileType.WORK)
        // Listener reconnects: only "2" is still active — "1" was swiped away
        // while unbound.
        b.reconcile(setOf("2"))
        b.snapshot.value.inlineNotifications.map { it.id } shouldBe listOf("2")
        b.previewsByProfileKey.value.keys shouldBe setOf("com.b#WORK")
    }

    @Test
    fun `onRemoved clears profile keying`() {
        val b = bridge()
        b.onPosted(item("1", "com.a"), ProfileType.PERSONAL)
        b.onRemoved("1")
        b.previewsByProfileKey.value.shouldBe(emptyMap())
        b.badgesByProfileKey.value.shouldBe(emptyMap())
    }

    @Test
    fun `lockdown clears profile keying`() {
        val b = bridge()
        b.onPosted(item("1", "com.a"), ProfileType.WORK)
        b.onLockdown()
        b.previewsByProfileKey.value.shouldBe(emptyMap())
    }

    @Test
    fun `paired bulk ingestion keys previews`() {
        val b = bridge()
        b.onPostedAllWithProfiles(
            listOf(
                item("1", "com.a") to ProfileType.PERSONAL,
                item("2", "com.a") to ProfileType.WORK,
            ),
        )
        b.previewsByProfileKey.value.keys shouldBe setOf("com.a#PERSONAL", "com.a#WORK")
    }

    @Test
    fun `profileKeyFor formats the UI contract`() {
        NotificationBridge.profileKeyFor("com.whatsapp", ProfileType.PERSONAL) shouldBe
            "com.whatsapp#PERSONAL"
        NotificationBridge.profileKeyFor("com.whatsapp", ProfileType.WORK) shouldBe
            "com.whatsapp#WORK"
    }
}
