package dev.mercury.launcher.platform.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import dev.mercury.launcher.domain.model.IconShape
import kotlin.math.roundToInt

/**
 * Pure bitmap compositor for Nova/ADW-style icon-pack layers.
 *
 * Icon packs ship three optional layer drawables plus a scale factor:
 *  - `iconback`: drawn underneath, fills the whole tile.
 *  - `iconmask`: alpha silhouette the app icon is clipped to (DST_IN).
 *  - `iconupon`: drawn on top of everything.
 *
 * The composition happens in two passes so the mask clips only the app icon
 * and never the back layer:
 *   1. The app icon is drawn scaled by `scaleFactor` and centered on a
 *      transparent layer, then `iconmask` is applied with
 *      [PorterDuff.Mode.DST_IN].
 *   2. `iconback` is drawn into the output, the masked icon layer on top of
 *      it, and finally `iconupon` over everything.
 *
 * This class touches only [Bitmap]/[Canvas] primitives so it is unit-testable
 * without real pack resources.
 */
class IconPackComposer {

    private val normalizer = IconNormalizer()
    private val srcPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    /**
     * Centered destination rect for an app icon inside a [outputSize] square,
     * scaled by [scaleFactor]. Factors outside `(0, 1]` clamp so packs cannot
     * overflow the tile; a non-positive factor falls back to 1.0.
     */
    fun iconRect(outputSize: Int, scaleFactor: Float): Rect {
        val factor = scaleFactor.takeIf { it > 0f }?.coerceAtMost(1f) ?: 1f
        val scaled = (outputSize * factor).roundToInt().coerceIn(0, outputSize)
        val inset = (outputSize - scaled) / 2
        return Rect(inset, inset, inset + scaled, inset + scaled)
    }

    /** Largest layer dimension, or [fallback] when every layer is null/empty. */
    fun outputSize(vararg layers: Bitmap?, fallback: Int = DEFAULT_OUTPUT_SIZE): Int {
        val largest = layers.filterNotNull()
            .maxOfOrNull { maxOf(it.width, it.height) } ?: 0
        return if (largest > 0) largest else fallback
    }

    /**
     * Composites [appIcon] with the pack layers into a square [Bitmap] of
     * [outputSize]. All layer bitmaps may be null; they are scaled to the
     * output square when present. When [shape] is supplied, pack composition is
     * completed first and the final tile is clipped to that silhouette.
     * [normalizeUnthemed] adds a generated plate only when the pack has no back
     * layer of its own.
     */
    fun compose(
        appIcon: Bitmap,
        back: Bitmap?,
        mask: Bitmap?,
        upon: Bitmap?,
        scaleFactor: Float = 1.0f,
        outputSize: Int = outputSize(back, mask, upon),
        shape: IconShape? = null,
        normalizeUnthemed: Boolean = false,
    ): Bitmap {
        require(outputSize > 0) { "outputSize must be positive" }
        val full = Rect(0, 0, outputSize, outputSize)

        // Pass 1: icon layer = scaled app icon clipped by the mask silhouette.
        val iconLayer = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val iconCanvas = Canvas(iconLayer)
        iconCanvas.drawBitmap(appIcon, null, iconRect(outputSize, scaleFactor), srcPaint)
        if (mask != null) {
            iconCanvas.drawBitmap(mask, null, full, maskPaint)
        }

        // Pass 2: back underneath, masked icon in the middle, upon on top.
        val output = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(output)
        if (back != null) {
            outCanvas.drawBitmap(back, null, full, srcPaint)
        } else if (shape != null && normalizeUnthemed) {
            outCanvas.drawColor(normalizer.backplateColorFor(appIcon))
        }
        outCanvas.drawBitmap(iconLayer, 0f, 0f, srcPaint)
        if (upon != null) {
            outCanvas.drawBitmap(upon, null, full, srcPaint)
        }
        return shape?.let { normalizer.clipToShape(output, it, outputSize) } ?: output
    }

    companion object {
        /** Tile size used when no pack layer reports a usable dimension. */
        const val DEFAULT_OUTPUT_SIZE = 192
    }
}
