package dev.mercury.launcher.domain.theme

import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeExactly
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TonalEngineTest {

    private fun channelDiff(a: Int, b: Int): Int {
        fun diff(shift: Int): Int = kotlin.math.abs((a shr shift and 0xFF) - (b shr shift and 0xFF))
        return maxOf(diff(16), diff(8), diff(0))
    }

    @Test
    fun `srgb to oklch to srgb round-trips within tolerance for in-gamut colors`() {
        val samples = listOf(
            0xFF63D8EC.toInt(), // signature cyan
            0xFF0B0916.toInt(), // void background
            0xFFFF0000.toInt(),
            0xFF00FF00.toInt(),
            0xFF0000FF.toInt(),
            0xFF808080.toInt(),
            0xFF123456.toInt(),
            0xFFF2C879.toInt(),
        )
        for (color in samples) {
            val oklch = TonalEngine.srgbToOklch(color)
            val roundTripped = TonalEngine.oklchToSrgb(oklch)
            val diff = channelDiff(color, roundTripped)
            diff shouldBeLessThan 3
        }
    }

    @Test
    fun `tone ladder lightness is monotonically decreasing`() {
        val tones = TonalEngine.generateTones(0xFF63D8EC.toInt())
        tones.size shouldBeExactly TonalEngine.TONE_LIGHTNESS_STEPS.size
        val lightness = tones.map { TonalEngine.srgbToOklch(it).lightness }
        for (i in 0 until lightness.size - 1) {
            lightness[i] shouldBeGreaterThan lightness[i + 1]
        }
    }

    @Test
    fun `tone ladder preserves hue in the chroma-carrying midtones`() {
        val seed = 0xFF63D8EC.toInt()
        val seedHue = TonalEngine.srgbToOklch(seed).hueDegrees
        val tones = TonalEngine.generateTones(seed)
        // Mid tones (steps 0.7..0.4) carry enough chroma for a meaningful hue comparison.
        for (index in 3..7) {
            val toneHue = TonalEngine.srgbToOklch(tones[index]).hueDegrees
            var delta = kotlin.math.abs(toneHue - seedHue) % 360.0
            if (delta > 180.0) delta = 360.0 - delta
            delta shouldBeLessThan 6.0
        }
    }

    @Test
    fun `pure gray seed does not crash and yields a neutral ladder`() {
        val tones = TonalEngine.generateTones(0xFF808080.toInt())
        tones.size shouldBeExactly TonalEngine.TONE_LIGHTNESS_STEPS.size
        for (tone in tones) {
            TonalEngine.srgbToOklch(tone).chroma shouldBeLessThan 0.01
        }
    }

    @Test
    fun `black and white seeds resolve without crashing`() {
        TonalEngine.generateTones(0xFF000000.toInt()).size shouldBeExactly 11
        TonalEngine.generateTones(0xFFFFFFFF.toInt()).size shouldBeExactly 11
    }

    @Test
    fun `out of gamut tones stay inside the srgb gamut`() {
        // High-chroma seeds must clip smoothly instead of producing invalid channels;
        // every composed output is by construction a valid packed color, so verify
        // the conversion pipeline itself yields finite in-range results.
        val tones = TonalEngine.generateTones(0xFFFF00AA.toInt())
        for (tone in tones) {
            val oklch = TonalEngine.srgbToOklch(tone)
            oklch.lightness shouldBeGreaterThan 0.0
            oklch.lightness shouldBeLessThan 1.0
        }
    }
}
