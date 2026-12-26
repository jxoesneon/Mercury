package dev.mercury.launcher.platform.android

import android.graphics.Path
import android.graphics.RectF
import dev.mercury.launcher.domain.model.IconShape
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure geometry for the shaped silhouette every normalized icon is clipped to. */
object IconShapeGeometry {

    /**
     * Builds the closed silhouette path for [shape] inside a `[0, size]` square.
     * Squircles are superellipses sampled densely enough that consecutive chord
     * error stays sub-pixel at launcher-icon sizes.
     */
    fun pathFor(shape: IconShape, size: Int): Path {
        require(size > 0) { "size must be positive" }
        return when (shape) {
            IconShape.SQUIRCLE -> superellipsePath(size, SQUIRCLE_EXPONENT)
            IconShape.CIRCLE -> superellipsePath(size, 2.0)
            IconShape.ROUNDED_SQUARE -> roundedSquarePath(size)
            IconShape.TEARDROP -> teardropPath(size)
            IconShape.HEXAGON -> hexagonPath(size)
        }
    }

    /**
     * Conservative centered-square content fraction for each silhouette. The
     * ordering follows usable silhouette area: squarer shapes tolerate larger
     * content, while teardrops and hexagons need tighter foreground insets.
     */
    fun safeContentFraction(shape: IconShape): Float = when (shape) {
        IconShape.ROUNDED_SQUARE -> 0.78f
        IconShape.SQUIRCLE -> 0.76f
        IconShape.CIRCLE -> 0.7071f
        IconShape.TEARDROP -> 0.69f
        IconShape.HEXAGON -> 0.66f
    }

    /** Centered square inside which foreground artwork is always safe to draw. */
    fun safeContentBox(shape: IconShape, size: Int): RectF {
        require(size > 0) { "size must be positive" }
        val edge = size * safeContentFraction(shape)
        val inset = (size - edge) / 2f
        return RectF(inset, inset, inset + edge, inset + edge)
    }

    private fun superellipsePath(size: Int, exponent: Double): Path {
        val center = size / 2f
        val radius = size / 2f
        val path = Path()
        for (step in 0 until SUPERELLIPSE_SAMPLES) {
            val angle = step * TAU / SUPERELLIPSE_SAMPLES
            val cosine = cos(angle)
            val sine = sin(angle)
            val x = center + radius * sign(cosine).toFloat() *
                abs(cosine).pow(2.0 / exponent).toFloat()
            val y = center + radius * sign(sine).toFloat() *
                abs(sine).pow(2.0 / exponent).toFloat()
            if (step == 0) {
                path.moveTo(x, y)
            } else {
                path.lineTo(x, y)
            }
        }
        path.close()
        return path
    }

    private fun roundedSquarePath(size: Int): Path {
        val radius = size * ROUNDED_SQUARE_CORNER_FRACTION
        return Path().apply {
            addRoundRect(
                RectF(0f, 0f, size.toFloat(), size.toFloat()),
                radius,
                radius,
                Path.Direction.CW,
            )
        }
    }

    private fun teardropPath(size: Int): Path {
        val edge = size.toFloat()
        val radius = edge * TEARDROP_CORNER_FRACTION
        val diameter = radius * 2f
        return Path().apply {
            moveTo(0f, 0f)
            lineTo(edge - radius, 0f)
            arcTo(RectF(edge - diameter, 0f, edge, diameter), -90f, 90f)
            lineTo(edge, edge - radius)
            arcTo(RectF(edge - diameter, edge - diameter, edge, edge), 0f, 90f)
            lineTo(radius, edge)
            arcTo(RectF(0f, edge - diameter, diameter, edge), 90f, 90f)
            close()
        }
    }

    private fun hexagonPath(size: Int): Path {
        // A regular flat-top hexagon inscribed by width in the square canvas.
        // Its vertical radius is sqrt(3)/2 times its horizontal radius, leaving
        // equal transparent margins above and below rather than distorting it.
        val center = size / 2f
        val radius = size / 2f
        val path = Path()
        for (vertex in 0 until HEXAGON_VERTICES) {
            val angle = vertex * TAU / HEXAGON_VERTICES
            val x = center + radius * cos(angle).toFloat()
            val y = center + radius * sqrt(3.0).toFloat() / 2f * sin(angle).toFloat()
            if (vertex == 0) {
                path.moveTo(x, y)
            } else {
                path.lineTo(x, y)
            }
        }
        path.close()
        return path
    }

    const val SQUIRCLE_EXPONENT = 4.5
    private const val SUPERELLIPSE_SAMPLES = 360
    private const val ROUNDED_SQUARE_CORNER_FRACTION = 0.22f
    private const val TEARDROP_CORNER_FRACTION = 0.28f
    private const val HEXAGON_VERTICES = 6
    private const val TAU = Math.PI * 2.0
}
