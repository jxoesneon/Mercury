package dev.mercury.launcher.platform.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import dev.mercury.launcher.domain.model.IconShape
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IconShapeGeometryTest {

    private fun rasterize(path: Path, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawPath(
            path,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE },
        )
        return bitmap
    }

    @Test
    fun `all shape paths stay inside the requested square`() {
        val size = 128
        val bounds = RectF()
        for (shape in IconShape.entries) {
            val path = IconShapeGeometry.pathFor(shape, size)
            path.computeBounds(bounds, true)
            (bounds.left >= -0.01f).shouldBeTrue()
            (bounds.top >= -0.01f).shouldBeTrue()
            (bounds.right <= size + 0.01f).shouldBeTrue()
            (bounds.bottom <= size + 0.01f).shouldBeTrue()
        }
    }

    @Test
    fun `shape centres are filled and shape corners are transparent`() {
        val size = 128
        for (shape in listOf(
            IconShape.SQUIRCLE,
            IconShape.CIRCLE,
            IconShape.ROUNDED_SQUARE,
            IconShape.HEXAGON,
        )) {
            val bitmap = rasterize(IconShapeGeometry.pathFor(shape, size), size)
            Color.alpha(bitmap.getPixel(size / 2, size / 2)) shouldBe 255
            Color.alpha(bitmap.getPixel(0, 0)) shouldBe 0
        }

        val teardrop = rasterize(
            IconShapeGeometry.pathFor(IconShape.TEARDROP, size),
            size,
        )
        Color.alpha(teardrop.getPixel(0, 0)) shouldBe 255
        Color.alpha(teardrop.getPixel(size - 1, size - 1)) shouldBe 0
    }

    @Test
    fun `safe content fractions are ordered by usable silhouette area`() {
        val ordered = listOf(
            IconShape.ROUNDED_SQUARE,
            IconShape.SQUIRCLE,
            IconShape.CIRCLE,
            IconShape.TEARDROP,
            IconShape.HEXAGON,
        )
        val fractions = ordered.map(IconShapeGeometry::safeContentFraction)
        fractions.zipWithNext().forEach { (larger, smaller) ->
            (larger >= smaller).shouldBeTrue()
        }
        fractions.forEach { fraction ->
            (fraction in 0.66f..0.78f).shouldBeTrue()
        }
    }

    @Test
    fun `safe content box is centred and inset from the canvas`() {
        val box = IconShapeGeometry.safeContentBox(IconShape.CIRCLE, 100)
        box.centerX() shouldBe 50f
        box.centerY() shouldBe 50f
        (box.left > 0f).shouldBeTrue()
        (box.right < 100f).shouldBeTrue()
        box.width() shouldBe box.height()
    }
}
