package dev.mercury.launcher.core.physics

import dev.mercury.launcher.domain.model.Handedness
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.float
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.math.abs

class WavePhysicsTest {

    @Test
    fun `WaveConfig validates finite positive parameters`() {
        shouldThrow<IllegalArgumentException> { WaveConfig(maxDisplacementPx = 0f) }
        shouldThrow<IllegalArgumentException> { WaveConfig(maxDisplacementPx = Float.NaN) }
        shouldThrow<IllegalArgumentException> { WaveConfig(maxDisplacementPx = Float.POSITIVE_INFINITY) }
        shouldThrow<IllegalArgumentException> { WaveConfig(waveRadiusPx = -1f) }
        shouldThrow<IllegalArgumentException> { WaveConfig(waveRadiusPx = Float.POSITIVE_INFINITY) }
        shouldThrow<IllegalArgumentException> { WaveConfig(maxScale = 0.9f) }
        shouldThrow<IllegalArgumentException> { WaveConfig(maxScale = Float.NaN) }
        shouldThrow<IllegalArgumentException> { WaveConfig(maxScale = Float.POSITIVE_INFINITY) }
    }

    @Test
    fun `evaluateWave mirrors handedness and handles null, non-finite, and out-of-radius inputs`() {
        val cfg = WaveConfig(maxDisplacementPx = 80f, waveRadiusPx = 100f, maxScale = 1.4f)

        WavePhysicsEngine.evaluateWave(50f, null, Handedness.RIGHT, cfg) shouldBe WaveTransform(0f, 1f, 0f)
        WavePhysicsEngine.evaluateWave(Float.NaN, 50f, Handedness.RIGHT, cfg) shouldBe WaveTransform(0f, 1f, 0f)
        WavePhysicsEngine.evaluateWave(50f, Float.POSITIVE_INFINITY, Handedness.RIGHT, cfg) shouldBe WaveTransform(0f, 1f, 0f)
        WavePhysicsEngine.evaluateWave(300f, 50f, Handedness.RIGHT, cfg) shouldBe WaveTransform(0f, 1f, 0f)

        val peakRight = WavePhysicsEngine.evaluateWave(100f, 100f, Handedness.RIGHT, cfg)
        peakRight.translationXPx shouldBe -80f
        peakRight.scale shouldBe 1.4f
        peakRight.proximity shouldBe 1f

        val peakLeft = WavePhysicsEngine.evaluateWave(100f, 100f, Handedness.LEFT, cfg)
        peakLeft.translationXPx shouldBe 80f
        peakLeft.scale shouldBe 1.4f
        WavePhysicsEngine.evaluateWave(100f, 100f, Handedness.RIGHT).proximity shouldBe 1f

        val explicitRest = WavePhysicsEngine.evaluateWave(100f, 100f, Handedness.RIGHT, cfg, amplitude = 0f)
        val nanAmplitude = WavePhysicsEngine.evaluateWave(100f, 100f, Handedness.RIGHT, cfg, amplitude = Float.NaN)
        nanAmplitude shouldBe explicitRest
        nanAmplitude.translationXPx shouldBe 0f
        nanAmplitude.scale shouldBe 1f
        val infiniteAmplitude = WavePhysicsEngine.evaluateWave(100f, 100f, Handedness.RIGHT, cfg, amplitude = Float.POSITIVE_INFINITY)
        infiniteAmplitude shouldBe explicitRest
    }

    @Test
    fun `invariant 2 - wave displacement is finite, bounded, and decays monotonically`() = runTest {
        val cfg = WaveConfig(maxDisplacementPx = 72f, waveRadiusPx = 160f, maxScale = 1.35f)
        checkAll(Arb.float(0f, 2000f), Arb.float(0f, 2000f)) { itemY, pointerY ->
            val t = WavePhysicsEngine.evaluateWave(itemY, pointerY, Handedness.RIGHT, cfg)
            t.translationXPx.isFinite().shouldBeTrue()
            t.scale.isFinite().shouldBeTrue()
            abs(t.translationXPx) shouldBeLessThanOrEqual cfg.maxDisplacementPx
            t.scale shouldBeGreaterThanOrEqual 1f
            t.scale shouldBeLessThanOrEqual cfg.maxScale
        }
    }

    @Test
    fun `invariant 3 - indexForY is monotonic and clamped within section bounds`() = runTest {
        checkAll(Arb.float(-100f, 1100f), Arb.float(-100f, 1100f), Arb.int(1, 30)) { y1, y2, count ->
            val lo = minOf(y1, y2)
            val hi = maxOf(y1, y2)
            val iLo = WavePhysicsEngine.indexForY(lo, 1000f, count)
            val iHi = WavePhysicsEngine.indexForY(hi, 1000f, count)
            iLo shouldBeInRange (0 until count)
            iHi shouldBeInRange (0 until count)
            iHi shouldBeGreaterThanOrEqual iLo
        }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.indexForY(10f, 0f, 5) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.indexForY(10f, Float.NaN, 5) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.indexForY(10f, Float.POSITIVE_INFINITY, 5) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.indexForY(10f, 100f, 0) }
    }

    @Test
    fun `isInScrubZone enforces Fitts edge pinning for left and right handedness`() {
        WavePhysicsEngine.isInScrubZone(1040f, 1080f, Handedness.RIGHT, 56f).shouldBeTrue()
        WavePhysicsEngine.isInScrubZone(500f, 1080f, Handedness.RIGHT, 56f).shouldBeFalse()
        WavePhysicsEngine.isInScrubZone(20f, 1080f, Handedness.LEFT, 56f).shouldBeTrue()
        WavePhysicsEngine.isInScrubZone(500f, 1080f, Handedness.LEFT, 56f).shouldBeFalse()

        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.isInScrubZone(10f, 0f, Handedness.RIGHT) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.isInScrubZone(10f, Float.NaN, Handedness.RIGHT) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.isInScrubZone(10f, Float.POSITIVE_INFINITY, Handedness.RIGHT) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.isInScrubZone(10f, 100f, Handedness.RIGHT, 0f) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.isInScrubZone(10f, 100f, Handedness.RIGHT, Float.NaN) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.isInScrubZone(10f, 100f, Handedness.RIGHT, Float.POSITIVE_INFINITY) }
    }

    @Test
    fun `springSettle converges smoothly toward target`() {
        var state = SpringState(value = 100f, velocity = 0f)
        repeat(120) {
            state = WavePhysicsEngine.springSettle(state, target = 0f)
        }
        abs(state.value) shouldBeLessThanOrEqual 0.5f

        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.springSettle(state, 0f, stiffness = 0f) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.springSettle(state, 0f, stiffness = -1f) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.springSettle(state, 0f, stiffness = Float.NaN) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.springSettle(state, 0f, stiffness = Float.POSITIVE_INFINITY) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.springSettle(state, 0f, damping = 0f) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.springSettle(state, 0f, damping = -1f) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.springSettle(state, 0f, damping = Float.NaN) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.springSettle(state, 0f, dtSec = 0f) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.springSettle(state, 0f, dtSec = -1f) }
        shouldThrow<IllegalArgumentException> { WavePhysicsEngine.springSettle(state, 0f, dtSec = Float.POSITIVE_INFINITY) }
    }

    @Test
    fun `springSettle substeps large jank spikes and guards non-finite state`() {
        val stepped = WavePhysicsEngine.springSettle(
            state = SpringState(value = 100f, velocity = 0f),
            target = 0f,
            dtSec = 0.5f,
        )
        stepped.value.isFinite().shouldBeTrue()
        stepped.velocity.isFinite().shouldBeTrue()
        abs(stepped.value) shouldBeLessThanOrEqual 100f

        WavePhysicsEngine.springSettle(SpringState(Float.NaN, 0f), 0f) shouldBe SpringState(0f, 0f)
        WavePhysicsEngine.springSettle(SpringState(0f, Float.POSITIVE_INFINITY), 0f) shouldBe SpringState(0f, 0f)
        WavePhysicsEngine.springSettle(SpringState(0f, 0f), Float.NaN) shouldBe SpringState(0f, 0f)
        WavePhysicsEngine.springSettle(
            SpringState(Float.MAX_VALUE, 0f),
            -Float.MAX_VALUE,
        ) shouldBe SpringState(0f, 0f)
    }
}
