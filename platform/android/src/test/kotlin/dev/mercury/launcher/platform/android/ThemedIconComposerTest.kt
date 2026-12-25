package dev.mercury.launcher.platform.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * @MER-ICN-01: themed (monochrome) icons must render a tinted glyph over a
 * plate that differs in luminance — a single-colour blob is the defect this
 * guards against.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedIconComposerTest {

    private fun luminance(argb: Int): Double {
        val r = Color.red(argb) / 255.0
        val g = Color.green(argb) / 255.0
        val b = Color.blue(argb) / 255.0
        return 0.299 * r + 0.587 * g + 0.114 * b
    }

    @Test
    fun `glyph and plate differ in luminance`() {
        // Monochrome layer: opaque centred square on a transparent canvas —
        // only the alpha silhouette matters to the composer.
        val glyph = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        Canvas(glyph).drawRect(
            Rect(27, 27, 81, 81),
            Paint().apply { color = Color.WHITE },
        )

        val size = 96
        val out = ThemedIconComposer().compose(
            glyph = glyph,
            plateArgb = 0xFF10182B.toInt(), // dark navy plate
            glyphArgb = 0xFFF2F5FA.toInt(), // near-white glyph
            outputSize = size,
        )

        val glyphPixel = out.getPixel(size / 2, size / 2) // inside the glyph
        val platePixel = out.getPixel(size / 2, 6) // top-centre: plate, inside mask

        abs(luminance(glyphPixel) - luminance(platePixel)) shouldBeGreaterThan 0.3
    }

    @Test
    fun `output honours requested size and mask clips corners`() {
        val glyph = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        Canvas(glyph).drawRect(
            Rect(0, 0, 108, 108),
            Paint().apply { color = Color.WHITE },
        )
        val out = ThemedIconComposer().compose(
            glyph = glyph,
            plateArgb = 0xFF112233.toInt(),
            glyphArgb = 0xFFFFFFFF.toInt(),
            outputSize = 64,
        )
        out.width shouldBe 64
        out.height shouldBe 64
        // Corner pixel sits outside the rounded-rect mask -> transparent.
        Color.alpha(out.getPixel(0, 0)) shouldBe 0
    }
}
