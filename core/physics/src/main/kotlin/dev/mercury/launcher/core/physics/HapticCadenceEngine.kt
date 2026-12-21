package dev.mercury.launcher.core.physics

enum class HapticPulse(val intensity: Float) {
    NONE(0f),
    SCRUB_TICK(0.5f),
    SECTION_SNAP(0.75f),
    POPUP_CLICK(1.0f),
}

class HapticCadenceEngine(
    private val minDebounceMs: Long = 50L,
) {
    init {
        require(minDebounceMs > 0L) { "minDebounceMs must be positive" }
    }

    private var lastScrubTickMs: Long = Long.MIN_VALUE
    private var lastSectionKey: Char? = null

    fun onScrubSection(sectionKey: Char, nowEpochMs: Long, isSnapTarget: Boolean = false): HapticPulse {
        if (sectionKey == lastSectionKey && !isSnapTarget) {
            return HapticPulse.NONE
        }
        lastSectionKey = sectionKey
        if (isSnapTarget) {
            lastScrubTickMs = nowEpochMs
            return HapticPulse.SECTION_SNAP
        }
        val elapsed = if (lastScrubTickMs == Long.MIN_VALUE) minDebounceMs else nowEpochMs - lastScrubTickMs
        return if (elapsed >= minDebounceMs) {
            lastScrubTickMs = nowEpochMs
            HapticPulse.SCRUB_TICK
        } else {
            HapticPulse.NONE
        }
    }

    fun onPopupOpen(nowEpochMs: Long): HapticPulse {
        lastScrubTickMs = nowEpochMs
        return HapticPulse.POPUP_CLICK
    }

    fun reset() {
        lastScrubTickMs = Long.MIN_VALUE
        lastSectionKey = null
    }
}
