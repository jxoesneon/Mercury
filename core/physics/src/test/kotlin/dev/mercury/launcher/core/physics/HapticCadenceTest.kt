package dev.mercury.launcher.core.physics

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HapticCadenceTest {

    @Test
    fun `enforces 50ms debounce on rapid scrub ticks while elevating section snaps and popups`() {
        val engine = HapticCadenceEngine(minDebounceMs = 50L)

        engine.onScrubSection('A', 1000L) shouldBe HapticPulse.SCRUB_TICK
        engine.onScrubSection('A', 1010L) shouldBe HapticPulse.NONE
        engine.onScrubSection('B', 1020L) shouldBe HapticPulse.NONE
        engine.onScrubSection('C', 1050L) shouldBe HapticPulse.SCRUB_TICK
        engine.onScrubSection('C', 1060L, isSnapTarget = true) shouldBe HapticPulse.SECTION_SNAP
        engine.onScrubSection('D', 1070L, isSnapTarget = true) shouldBe HapticPulse.SECTION_SNAP
        HapticCadenceEngine().onScrubSection('Z', 100L) shouldBe HapticPulse.SCRUB_TICK
        engine.onPopupOpen(1065L) shouldBe HapticPulse.POPUP_CLICK

        engine.reset()
        engine.onScrubSection('A', 2000L) shouldBe HapticPulse.SCRUB_TICK

        HapticPulse.NONE.intensity shouldBe 0f
        HapticPulse.SCRUB_TICK.intensity shouldBe 0.5f
        HapticPulse.SECTION_SNAP.intensity shouldBe 0.75f
        HapticPulse.POPUP_CLICK.intensity shouldBe 1.0f

        shouldThrow<IllegalArgumentException> { HapticCadenceEngine(minDebounceMs = 0L) }
    }
}
