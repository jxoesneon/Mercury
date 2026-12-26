package dev.mercury.launcher.ui

import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.NotificationPriority
import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * Pure-logic tests for the cross-profile notification keying and the
 * variable-height reorder drop-target computation.
 */
class HomeLogicTest {

    // ---- notificationKeyFor ----

    @Test
    fun `notification key uses package and profile from canonical id`() {
        notificationKeyFor("com.whatsapp/.MainActivity#PERSONAL") shouldBe "com.whatsapp#PERSONAL"
        notificationKeyFor("com.whatsapp/.MainActivity#WORK") shouldBe "com.whatsapp#WORK"
    }

    @Test
    fun `notification key falls back to bare package without profile suffix`() {
        notificationKeyFor("com.app/.Main") shouldBe "com.app"
    }

    @Test
    fun `notification keys differ across profiles of the same package`() {
        val personal = notificationKeyFor("com.whatsapp/.Main#PERSONAL")
        val work = notificationKeyFor("com.whatsapp/.Main#WORK")
        (personal != work) shouldBe true
    }

    // ---- computeReorderTargetIndex ----

    private fun uniformItems(count: Int, pitch: Int): List<ReorderItemOffset> =
        (0 until count).map { ReorderItemOffset(index = it, offset = it * pitch, size = pitch - 6) }

    @Test
    fun `uniform rows match fixed pitch rounding`() {
        val items = uniformItems(count = 5, pitch = 50)
        // Dragging row 0 down by one full pitch lands on slot 1.
        computeReorderTargetIndex(
            fromIndex = 0,
            dragOffsetYPx = 50f,
            visibleItems = items,
            reorderCount = 5,
            fallbackPitchPx = 50f,
        ) shouldBe 1
    }

    @Test
    fun `no drag movement keeps original index`() {
        computeReorderTargetIndex(
            fromIndex = 2,
            dragOffsetYPx = 0f,
            visibleItems = uniformItems(count = 5, pitch = 50),
            reorderCount = 5,
            fallbackPitchPx = 50f,
        ) shouldBe 2
    }

    @Test
    fun `variable height rows use measured centers not fixed pitch`() {
        // Row 0 is tall (notification preview, 100px), rows 1-3 are 40px with
        // no gaps baked into the offsets.
        val items = listOf(
            ReorderItemOffset(index = 0, offset = 0, size = 100),
            ReorderItemOffset(index = 1, offset = 106, size = 40),
            ReorderItemOffset(index = 2, offset = 152, size = 40),
            ReorderItemOffset(index = 3, offset = 198, size = 40),
        )
        // Dragging row 0 down by 110px: fixed pitch (46) would say target 2,
        // but the measured centers put the dragged center (50+110=160) closest
        // to row 2's center (172)? — verify against actual center math:
        // row0 center 50, row1 center 126, row2 center 172, row3 center 218.
        // dragged center = 160 -> closest is row2 (172, dist 12) vs row1 (126, dist 34).
        computeReorderTargetIndex(
            fromIndex = 0,
            dragOffsetYPx = 110f,
            visibleItems = items,
            reorderCount = 4,
            fallbackPitchPx = 46f,
        ) shouldBe 2
    }

    @Test
    fun `fixed pitch fallback used when dragged row not visible`() {
        // Only other rows visible — dragged row scrolled out or never laid out.
        val items = listOf(
            ReorderItemOffset(index = 1, offset = 50, size = 44),
            ReorderItemOffset(index = 2, offset = 100, size = 44),
        )
        computeReorderTargetIndex(
            fromIndex = 0,
            dragOffsetYPx = 100f,
            visibleItems = items,
            reorderCount = 3,
            fallbackPitchPx = 50f,
        ) shouldBe 2
    }

    @Test
    fun `empty visible items fall back to pitch rounding`() {
        computeReorderTargetIndex(
            fromIndex = 1,
            dragOffsetYPx = 55f,
            visibleItems = emptyList(),
            reorderCount = 4,
            fallbackPitchPx = 50f,
        ) shouldBe 2
    }

    @Test
    fun `target is clamped to reorder count`() {
        computeReorderTargetIndex(
            fromIndex = 0,
            dragOffsetYPx = 10000f,
            visibleItems = uniformItems(count = 3, pitch = 50),
            reorderCount = 3,
            fallbackPitchPx = 50f,
        ) shouldBe 2
    }

    @Test
    fun `negative drag clamps at zero`() {
        computeReorderTargetIndex(
            fromIndex = 1,
            dragOffsetYPx = -10000f,
            visibleItems = uniformItems(count = 3, pitch = 50),
            reorderCount = 3,
            fallbackPitchPx = 50f,
        ) shouldBe 0
    }

    // ---- notification digest grouping ----

    private fun notification(
        id: String,
        priority: NotificationPriority,
        timestamp: Long = 0L,
        redacted: Boolean = false,
    ) = NotificationItem(
        id = id,
        packageName = "dev.test",
        title = id,
        text = "text",
        timestampEpochMs = timestamp,
        isSensitiveRedacted = redacted,
        priority = priority,
    )

    @Test
    fun `digest flattening removes redacted items and sorts newest first`() {
        val digest = flattenNotificationDigest(
            mapOf(
                "one" to listOf(
                    notification("old", NotificationPriority.DEFAULT, timestamp = 10L),
                    notification("secret", NotificationPriority.URGENT, timestamp = 99L, redacted = true),
                ),
                "two" to listOf(
                    notification("new", NotificationPriority.LOW, timestamp = 20L),
                ),
            ),
        )
        digest.map { it.id } shouldBe listOf("new", "old")
    }

    @Test
    fun `digest urgency buckets are ordered and omit empty groups`() {
        val grouped = groupNotificationsByUrgency(
            listOf(
                notification("low", NotificationPriority.LOW),
                notification("high", NotificationPriority.HIGH),
                notification("urgent", NotificationPriority.URGENT),
            ),
        )
        grouped.map { it.first } shouldBe listOf(
            NotificationUrgencyBucket.URGENT,
            NotificationUrgencyBucket.LOW,
        )
        grouped[0].second.map { it.id } shouldBe listOf("high", "urgent")
        grouped[1].second.map { it.id } shouldBe listOf("low")
    }
}
