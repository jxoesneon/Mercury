package dev.mercury.launcher.core.physics

import dev.mercury.launcher.domain.model.Handedness
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor

data class WaveConfig(
    val maxDisplacementPx: Float = 72f,
    val waveRadiusPx: Float = 160f,
    val maxScale: Float = 1.35f,
) {
    init {
        require(maxDisplacementPx.isFinite() && maxDisplacementPx > 0f) { "maxDisplacementPx must be finite and > 0" }
        require(waveRadiusPx.isFinite() && waveRadiusPx > 0f) { "waveRadiusPx must be finite and > 0" }
        require(maxScale.isFinite() && maxScale >= 1f) { "maxScale must be finite and >= 1" }
    }
}

data class WaveTransform(
    val translationXPx: Float,
    val scale: Float,
    val proximity: Float,
)

data class SpringState(
    val value: Float,
    val velocity: Float,
)

object WavePhysicsEngine {

    fun evaluateWave(
        itemCenterY: Float,
        pointerY: Float?,
        handedness: Handedness,
        config: WaveConfig = WaveConfig(),
        /** 1 = full wave; 0 = at rest. Used to spring-settle after release. */
        amplitude: Float = 1f,
    ): WaveTransform {
        if (pointerY == null || !pointerY.isFinite() || !itemCenterY.isFinite()) {
            return WaveTransform(translationXPx = 0f, scale = 1f, proximity = 0f)
        }
        val distance = abs(itemCenterY - pointerY)
        if (distance >= config.waveRadiusPx) {
            return WaveTransform(translationXPx = 0f, scale = 1f, proximity = 0f)
        }
        val normalized = distance / config.waveRadiusPx
        val proximity = (0.5f * (1f + cos(normalized * PI.toFloat()))).coerceIn(0f, 1f)
        val amp = if (amplitude.isFinite()) amplitude.coerceIn(0f, 1f) else 1f
        val magnitude = config.maxDisplacementPx * proximity * amp
        val signedTranslation = if (handedness == Handedness.RIGHT) -magnitude else magnitude
        val scale = 1f + (config.maxScale - 1f) * proximity * amp
        return WaveTransform(
            translationXPx = signedTranslation,
            scale = scale,
            proximity = proximity,
        )
    }

    fun indexForY(
        pointerY: Float,
        viewportHeight: Float,
        sectionCount: Int,
    ): Int {
        require(viewportHeight.isFinite() && viewportHeight > 0f) { "viewportHeight must be finite and > 0" }
        require(sectionCount > 0) { "sectionCount must be > 0" }
        val clampedY = pointerY.coerceIn(0f, viewportHeight)
        val fraction = clampedY / viewportHeight
        val rawIndex = floor(fraction * sectionCount).toInt()
        return rawIndex.coerceIn(0, sectionCount - 1)
    }

    fun isInScrubZone(
        pointerX: Float,
        viewportWidth: Float,
        handedness: Handedness,
        edgeWidthPx: Float = 56f,
    ): Boolean {
        require(viewportWidth.isFinite() && viewportWidth > 0f) { "viewportWidth must be finite and > 0" }
        require(edgeWidthPx.isFinite() && edgeWidthPx > 0f) { "edgeWidthPx must be finite and > 0" }
        return if (handedness == Handedness.RIGHT) pointerX >= (viewportWidth - edgeWidthPx) else pointerX <= edgeWidthPx
    }

    fun springSettle(
        state: SpringState,
        target: Float,
        stiffness: Float = 420f,
        damping: Float = 40f,
        dtSec: Float = 1f / 120f,
    ): SpringState {
        require(stiffness > 0f && damping > 0f && dtSec > 0f) { "spring parameters must be positive" }
        val displacement = state.value - target
        val acceleration = -stiffness * displacement - damping * state.velocity
        val nextVelocity = state.velocity + acceleration * dtSec
        val nextValue = state.value + nextVelocity * dtSec
        return SpringState(value = nextValue, velocity = nextVelocity)
    }
}
