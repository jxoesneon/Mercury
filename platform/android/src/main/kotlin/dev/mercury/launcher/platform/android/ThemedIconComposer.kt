package dev.mercury.launcher.platform.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import dev.mercury.launcher.domain.model.IconShape

/**
 * Composites a themed (monochrome) app icon: a solid background plate with the
 * app's monochrome glyph silhouette tinted on top, both clipped to the
 * adaptive-icon mask shape (approximated by a rounded rect).
 *
 * Adaptive monochrome layers are authored on the 108dp layer canvas whose
 * 72dp viewport the system mask crops, so the glyph bitmap is drawn
 * full-bleed — no extra scaling — and the mask supplies the icon silhouette.
 *
 * Touches only [Bitmap]/[Canvas] primitives so it is unit-testable without
 * real launcher icons.
 */
class ThemedIconComposer {

    /**
     * Renders [glyph] tinted [glyphArgb] over a [plateArgb] plate of
     * [outputSize] px. Only the glyph's alpha channel matters; its colours are
     * replaced by [glyphArgb] via a `SRC_IN` color filter. A null [shape]
     * preserves the historical rounded-rectangle mask; non-null shapes use the
     * exact [IconShapeGeometry] silhouette.
     */
    fun compose(
        glyph: Bitmap,
        plateArgb: Int,
        glyphArgb: Int,
        outputSize: Int = DEFAULT_OUTPUT_SIZE,
        shape: IconShape? = null,
    ): Bitmap {
        require(outputSize > 0) { "outputSize must be positive" }
        val full = Rect(0, 0, outputSize, outputSize)
        val mask = shape?.let { IconShapeGeometry.pathFor(it, outputSize) }
            ?: roundedRectPath(outputSize)

        val out = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // Plate: solid colour clipped to the icon mask.
        canvas.drawPath(mask, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = plateArgb })

        // Glyph: alpha silhouette tinted with the glyph colour, clipped to the
        // same mask so it can never paint outside the icon shape.
        canvas.save()
        canvas.clipPath(mask)
        canvas.drawBitmap(
            glyph,
            null,
            full,
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = PorterDuffColorFilter(glyphArgb, PorterDuff.Mode.SRC_IN)
            },
        )
        canvas.restore()

        return out
    }

    /** Squircle-ish adaptive mask: rounded rect at [MASK_CORNER_RADIUS_FRACTION]. */
    private fun roundedRectPath(size: Int): Path {
        val radius = size * MASK_CORNER_RADIUS_FRACTION
        return Path().apply {
            addRoundRect(
                RectF(0f, 0f, size.toFloat(), size.toFloat()),
                radius,
                radius,
                Path.Direction.CW,
            )
        }
    }

    companion object {
        /** Tile size used for themed icons; matches the icon bitmap pipeline cap. */
        const val DEFAULT_OUTPUT_SIZE = 192

        /** Corner radius as a fraction of the tile edge (adaptive squircle approx). */
        const val MASK_CORNER_RADIUS_FRACTION = 0.25f
    }
}
