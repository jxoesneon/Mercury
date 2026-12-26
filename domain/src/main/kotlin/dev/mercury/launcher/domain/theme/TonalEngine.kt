package dev.mercury.launcher.domain.theme

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Polar form of OKLab: perceptual lightness, chroma, and hue angle in degrees. */
data class Oklch(
    val lightness: Double,
    val chroma: Double,
    val hueDegrees: Double,
)

/**
 * OKLCH/OKLab-based tonal palette generator (Björn Ottosson's published
 * OKLab math). Pure Kotlin, no dependencies; every color is a packed ARGB int.
 * Out-of-gamut colors are clipped by reducing chroma (never hue or lightness),
 * which preserves the perceptual intent of a tone ladder far better than
 * naive RGB clamping.
 */
object TonalEngine {

    /** Lightness steps of the canonical tone ladder, lightest first. */
    val TONE_LIGHTNESS_STEPS: List<Double> =
        listOf(0.99, 0.95, 0.9, 0.8, 0.7, 0.6, 0.5, 0.4, 0.3, 0.2, 0.1)

    /** Converts a packed ARGB int (alpha ignored) into OKLCH. */
    fun srgbToOklch(argb: Int): Oklch {
        val r = linearize((argb shr 16 and 0xFF) / 255.0)
        val g = linearize((argb shr 8 and 0xFF) / 255.0)
        val b = linearize((argb and 0xFF) / 255.0)

        val l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b
        val m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b
        val s = 0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b

        val lRoot = cbrt(l)
        val mRoot = cbrt(m)
        val sRoot = cbrt(s)

        val lightness = 0.2104542553 * lRoot + 0.7936177850 * mRoot - 0.0040720468 * sRoot
        val a = 1.9779984951 * lRoot - 2.4285922050 * mRoot + 0.4505937099 * sRoot
        val bPlane = 0.0259040371 * lRoot + 0.7827717662 * mRoot - 0.8086757660 * sRoot

        val chroma = sqrt(a * a + bPlane * bPlane)
        var hue = Math.toDegrees(atan2(bPlane, a))
        if (hue < 0.0) hue += 360.0
        return Oklch(lightness, chroma, hue)
    }

    /**
     * Converts OKLCH back to a packed ARGB int (alpha FF). If the color falls
     * outside the sRGB gamut, chroma is binary-reduced to the largest in-gamut
     * value at the requested lightness and hue; channels are finally clamped
     * to absorb floating-point fringe.
     */
    fun oklchToSrgb(lightness: Double, chroma: Double, hueDegrees: Double): Int {
        val l = lightness.coerceIn(0.0, 1.0)
        val c = chroma.coerceAtLeast(0.0)
        if (c == 0.0) {
            return compose(l, c, hueDegrees)
        }
        val first = rgbOf(l, c, hueDegrees)
        if (inGamut(first)) {
            return compose(l, c, hueDegrees)
        }
        // Binary search the largest in-gamut chroma at this lightness/hue.
        var lo = 0.0
        var hi = c
        repeat(24) {
            val mid = (lo + hi) / 2.0
            if (inGamut(rgbOf(l, mid, hueDegrees))) lo = mid else hi = mid
        }
        return compose(l, lo, hueDegrees)
    }

    fun oklchToSrgb(color: Oklch): Int = oklchToSrgb(color.lightness, color.chroma, color.hueDegrees)

    /**
     * Produces the perceptual tone ladder for [seedArgb]: one ARGB color per
     * entry of [TONE_LIGHTNESS_STEPS], preserving the seed hue. Chroma is
     * dampened smoothly toward the extreme tones — very light and very dark
     * tones physically cannot carry the seed's full chroma, and pre-dampening
     * keeps the ladder smooth instead of letting gamut clipping clip in hard.
     */
    fun generateTones(seedArgb: Int): List<Int> {
        val seed = srgbToOklch(seedArgb)
        return TONE_LIGHTNESS_STEPS.map { lightness ->
            val dampened = seed.chroma * chromaFalloff(lightness)
            oklchToSrgb(lightness, dampened, seed.hueDegrees)
        }
    }

    /** Smooth bell falloff: 1.0 at mid lightness, tapering toward both ends. */
    internal fun chromaFalloff(lightness: Double): Double {
        val bell = 4.0 * lightness * (1.0 - lightness)
        return sqrt(bell.coerceIn(0.0, 1.0))
    }

    /** WCAG relative luminance of a packed ARGB int, for contrast checks. */
    fun relativeLuminance(argb: Int): Double {
        val r = linearize((argb shr 16 and 0xFF) / 255.0)
        val g = linearize((argb shr 8 and 0xFF) / 255.0)
        val b = linearize((argb and 0xFF) / 255.0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /** WCAG contrast ratio between two packed ARGB colors, in 1.0..21.0. */
    fun contrastRatio(argb1: Int, argb2: Int): Double {
        val l1 = relativeLuminance(argb1)
        val l2 = relativeLuminance(argb2)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private data class LinearRgb(val r: Double, val g: Double, val b: Double)

    private fun rgbOf(lightness: Double, chroma: Double, hueDegrees: Double): LinearRgb {
        val hueRad = Math.toRadians(hueDegrees)
        val a = chroma * cos(hueRad)
        val b = chroma * sin(hueRad)

        val lRoot = lightness + 0.3963377774 * a + 0.2158037573 * b
        val mRoot = lightness - 0.1055613458 * a - 0.0638541729 * b
        val sRoot = lightness - 0.0894841775 * a - 1.2914855480 * b

        val l = lRoot * lRoot * lRoot
        val m = mRoot * mRoot * mRoot
        val s = sRoot * sRoot * sRoot

        return LinearRgb(
            r = +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            b = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        )
    }

    private fun inGamut(rgb: LinearRgb): Boolean {
        val epsilon = 1e-9
        return rgb.r in -epsilon..(1.0 + epsilon) &&
            rgb.g in -epsilon..(1.0 + epsilon) &&
            rgb.b in -epsilon..(1.0 + epsilon)
    }

    private fun compose(lightness: Double, chroma: Double, hueDegrees: Double): Int {
        val rgb = rgbOf(lightness, chroma, hueDegrees)
        val r = channelToByte(rgb.r)
        val g = channelToByte(rgb.g)
        val b = channelToByte(rgb.b)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun channelToByte(linear: Double): Int {
        val clamped = linear.coerceIn(0.0, 1.0)
        val encoded = if (clamped <= 0.0031308) {
            12.92 * clamped
        } else {
            1.055 * clamped.pow(1.0 / 2.4) - 0.055
        }
        return (encoded * 255.0 + 0.5).toInt().coerceIn(0, 255)
    }

    private fun linearize(channel: Double): Double =
        if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

    /** True when two packed colors are within per-channel tolerance, alpha ignored. */
    internal fun channelsClose(argb1: Int, argb2: Int, tolerance: Int): Boolean {
        fun diff(shift: Int): Int = abs((argb1 shr shift and 0xFF) - (argb2 shr shift and 0xFF))
        return diff(16) <= tolerance && diff(8) <= tolerance && diff(0) <= tolerance
    }
}
