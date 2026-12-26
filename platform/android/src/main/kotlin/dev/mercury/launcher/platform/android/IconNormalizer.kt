package dev.mercury.launcher.platform.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import dev.mercury.launcher.domain.model.IconShape
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Bitmap pipeline that rebuilds adaptive or legacy artwork on one shaped,
 * uniformly sized silhouette. All methods return a new bitmap and leave their
 * inputs untouched.
 */
class IconNormalizer {

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /**
     * Normalizes a non-adaptive bitmap. With [generateBackplate], the source
     * artwork is fitted into the shape's safe content box over a toned plate;
     * otherwise it is scaled full-bleed and only clipped to the silhouette.
     */
    fun normalizeLegacy(
        source: Bitmap,
        shape: IconShape,
        outputSize: Int,
        generateBackplate: Boolean = true,
    ): Bitmap {
        require(outputSize > 0) { "outputSize must be positive" }
        val content = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(content)
        if (generateBackplate) {
            canvas.drawColor(backplateColorFor(source))
            drawBitmapInside(canvas, source, IconShapeGeometry.safeContentBox(shape, outputSize))
        } else {
            drawBitmapCover(canvas, source, outputSize)
        }
        return clipToShape(content, shape, outputSize)
    }

    /** Compatibility convenience for callers that only have one flattened bitmap. */
    fun normalize(
        source: Bitmap,
        shape: IconShape,
        outputSize: Int,
        normalizeUnthemed: Boolean = true,
    ): Bitmap = normalizeLegacy(
        source = source,
        shape = shape,
        outputSize = outputSize,
        generateBackplate = normalizeUnthemed,
    )

    /**
     * Rebuilds adaptive layers inside [shape]. A colourful background layer is
     * preserved full-bleed; neutral or missing backgrounds are replaced by a
     * generated light plate. Foreground content is trimmed of transparent
     * padding and fitted into the shape's safe content box.
     */
    fun normalizeAdaptive(
        foreground: Bitmap?,
        background: Bitmap?,
        shape: IconShape,
        outputSize: Int,
    ): Bitmap {
        require(outputSize > 0) { "outputSize must be positive" }
        require(foreground != null || background != null) {
            "at least one adaptive layer is required"
        }
        val content = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(content)
        canvas.drawColor(backplateColorFor(foreground ?: background))
        if (background != null && isColorful(background)) {
            drawBitmapCover(canvas, background, outputSize)
        }
        val contentLayer = foreground ?: background
        if (contentLayer != null) {
            drawBitmapInside(canvas, contentLayer, IconShapeGeometry.safeContentBox(shape, outputSize))
        }
        return clipToShape(content, shape, outputSize)
    }

    /** Clips [source] exactly to [shape], returning a transparent-cornered square bitmap. */
    fun clipToShape(source: Bitmap, shape: IconShape, outputSize: Int): Bitmap {
        require(outputSize > 0) { "outputSize must be positive" }
        val content = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        drawBitmapCover(Canvas(content), source, outputSize)

        val mask = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        Canvas(mask).drawPath(
            IconShapeGeometry.pathFor(shape, outputSize),
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK },
        )
        Canvas(content).drawBitmap(
            mask,
            0f,
            0f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            },
        )
        return content
    }

    /**
     * Dominant opaque colour of [source], toned toward a light neutral surface:
     * saturation is dampened by 60% and lightness is moved into the 0.85..0.92
     * band. Fully transparent or unreadable sources use a warm grey fallback.
     */
    fun backplateColorFor(source: Bitmap?): Int {
        val dominant = dominantColor(source) ?: return FALLBACK_BACKPLATE
        val hsl = rgbToHsl(dominant)
        hsl[1] = hsl[1] * 0.4f
        hsl[2] = (TARGET_PLATE_LIGHTNESS * 0.75f + hsl[2] * 0.25f)
            .coerceIn(MIN_PLATE_LIGHTNESS, MAX_PLATE_LIGHTNESS)
        return hslToColor(hsl[0], hsl[1], hsl[2])
    }

    /** True when at least a fifth of sampled opaque pixels carry noticeable chroma. */
    internal fun isColorful(bitmap: Bitmap): Boolean {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return false
        val sampleEdge = DOMINANT_SAMPLE_EDGE
        val xSteps = min(sampleEdge, width)
        val ySteps = min(sampleEdge, height)
        var opaque = 0
        var colorful = 0
        for (yIndex in 0 until ySteps) {
            val y = sampleCoordinate(yIndex, ySteps, height)
            for (xIndex in 0 until xSteps) {
                val x = sampleCoordinate(xIndex, xSteps, width)
                val pixel = bitmap.getPixel(x, y)
                if (Color.alpha(pixel) < MIN_VISIBLE_ALPHA) continue
                opaque++
                val r = Color.red(pixel) / 255f
                val g = Color.green(pixel) / 255f
                val b = Color.blue(pixel) / 255f
                val chroma = maxOf(r, g, b) - minOf(r, g, b)
                if (chroma >= COLORFUL_CHROMA_THRESHOLD) colorful++
            }
        }
        return opaque > 0 && colorful.toFloat() / opaque >= COLORFUL_PIXEL_FRACTION
    }

    private fun dominantColor(bitmap: Bitmap?): Int? {
        if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) return null
        val xSteps = min(DOMINANT_SAMPLE_EDGE, bitmap.width)
        val ySteps = min(DOMINANT_SAMPLE_EDGE, bitmap.height)
        val buckets = HashMap<Int, IntArray>()
        val counts = HashMap<Int, Int>()
        for (yIndex in 0 until ySteps) {
            val y = sampleCoordinate(yIndex, ySteps, bitmap.height)
            for (xIndex in 0 until xSteps) {
                val x = sampleCoordinate(xIndex, xSteps, bitmap.width)
                val pixel = bitmap.getPixel(x, y)
                val alpha = Color.alpha(pixel)
                if (alpha < MIN_VISIBLE_ALPHA) continue
                val key = ((Color.red(pixel) shr 4) shl 8) or
                    ((Color.green(pixel) shr 4) shl 4) or
                    (Color.blue(pixel) shr 4)
                counts[key] = (counts[key] ?: 0) + 1
                val totals = buckets.getOrPut(key) { IntArray(3) }
                totals[0] += Color.red(pixel)
                totals[1] += Color.green(pixel)
                totals[2] += Color.blue(pixel)
            }
        }
        val dominantKey = counts.maxByOrNull { it.value }?.key ?: return null
        val count = counts[dominantKey] ?: return null
        val totals = buckets[dominantKey] ?: return null
        return Color.rgb(
            (totals[0] / count).coerceIn(0, 255),
            (totals[1] / count).coerceIn(0, 255),
            (totals[2] / count).coerceIn(0, 255),
        )
    }

    private fun sampleCoordinate(index: Int, steps: Int, edge: Int): Int =
        if (steps <= 1) 0 else ((index * (edge - 1).toFloat()) / (steps - 1)).roundToInt()

    private fun drawBitmapCover(canvas: Canvas, bitmap: Bitmap, outputSize: Int) {
        if (bitmap.width <= 0 || bitmap.height <= 0) return
        val scale = max(
            outputSize.toFloat() / bitmap.width,
            outputSize.toFloat() / bitmap.height,
        )
        val width = bitmap.width * scale
        val height = bitmap.height * scale
        val left = (outputSize - width) / 2f
        val top = (outputSize - height) / 2f
        canvas.drawBitmap(
            bitmap,
            null,
            RectF(left, top, left + width, top + height),
            bitmapPaint,
        )
    }

    private fun drawBitmapInside(canvas: Canvas, bitmap: Bitmap, destination: RectF) {
        val bounds = opaqueBounds(bitmap) ?: Rect(0, 0, bitmap.width, bitmap.height)
        val sourceWidth = bounds.width().coerceAtLeast(1)
        val sourceHeight = bounds.height().coerceAtLeast(1)
        val scale = min(
            destination.width() / sourceWidth,
            destination.height() / sourceHeight,
        )
        val width = sourceWidth * scale
        val height = sourceHeight * scale
        val left = destination.centerX() - width / 2f
        val top = destination.centerY() - height / 2f
        canvas.drawBitmap(
            bitmap,
            bounds,
            RectF(left, top, left + width, top + height),
            bitmapPaint,
        )
    }

    private fun opaqueBounds(bitmap: Bitmap): Rect? {
        var left = bitmap.width
        var top = bitmap.height
        var right = -1
        var bottom = -1
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                if (Color.alpha(bitmap.getPixel(x, y)) <= MIN_VISIBLE_ALPHA) continue
                if (x < left) left = x
                if (y < top) top = y
                if (x > right) right = x
                if (y > bottom) bottom = y
            }
        }
        if (right < left || bottom < top) return null
        return Rect(left, top, right + 1, bottom + 1)
    }

    private fun rgbToHsl(color: Int): FloatArray {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        val maxChannel = maxOf(r, g, b)
        val minChannel = minOf(r, g, b)
        val lightness = (maxChannel + minChannel) / 2f
        if (maxChannel == minChannel) return floatArrayOf(0f, 0f, lightness)
        val delta = maxChannel - minChannel
        val saturation = if (lightness > 0.5f) {
            delta / (2f - maxChannel - minChannel)
        } else {
            delta / (maxChannel + minChannel)
        }
        val hue = when (maxChannel) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return floatArrayOf(hue, saturation, lightness)
    }

    private fun hslToColor(hue: Float, saturation: Float, lightness: Float): Int {
        if (saturation <= 0f) {
            val channel = (lightness.coerceIn(0f, 1f) * 255f).roundToInt()
            return Color.rgb(channel, channel, channel)
        }
        val q = if (lightness < 0.5f) {
            lightness * (1f + saturation)
        } else {
            lightness + saturation - lightness * saturation
        }
        val p = 2f * lightness - q
        fun channel(offset: Float): Int {
            var t = hue / 360f + offset
            if (t < 0f) t += 1f
            if (t > 1f) t -= 1f
            val value = when {
                t < 1f / 6f -> p + (q - p) * 6f * t
                t < 1f / 2f -> q
                t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
                else -> p
            }
            return (value.coerceIn(0f, 1f) * 255f).roundToInt()
        }
        return Color.rgb(channel(1f / 3f), channel(0f), channel(-1f / 3f))
    }

    companion object {
        const val FALLBACK_BACKPLATE = 0xFFE7E2DC.toInt()
        private const val DOMINANT_SAMPLE_EDGE = 32
        private const val MIN_VISIBLE_ALPHA = 24
        private const val COLORFUL_CHROMA_THRESHOLD = 0.12f
        private const val COLORFUL_PIXEL_FRACTION = 0.2f
        private const val TARGET_PLATE_LIGHTNESS = 0.88f
        private const val MIN_PLATE_LIGHTNESS = 0.85f
        private const val MAX_PLATE_LIGHTNESS = 0.92f
    }
}
