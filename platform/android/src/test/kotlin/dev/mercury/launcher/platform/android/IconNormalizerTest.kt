package dev.mercury.launcher.platform.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import dev.mercury.launcher.domain.model.IconShape
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IconNormalizerTest {

    private fun solid(width: Int, height: Int, color: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(color)
        return bitmap
    }

    @Test
    fun `legacy normalization emits exact size transparent corners and opaque centre`() {
        val source = solid(48, 48, Color.RED)
        val output = IconNormalizer().normalizeLegacy(
            source = source,
            shape = IconShape.CIRCLE,
            outputSize = 96,
            generateBackplate = true,
        )

        output.width shouldBe 96
        output.height shouldBe 96
        Color.alpha(output.getPixel(0, 0)) shouldBe 0
        Color.alpha(output.getPixel(48, 48)) shouldBe 255
        Color.red(output.getPixel(48, 48)) shouldBeGreaterThan 180
    }

    @Test
    fun `legacy backplate is light and derived from the source hue`() {
        val source = solid(32, 32, Color.RED)
        val output = IconNormalizer().normalizeLegacy(
            source = source,
            shape = IconShape.CIRCLE,
            outputSize = 96,
            generateBackplate = true,
        )
        val plate = output.getPixel(48, 5)

        Color.alpha(plate) shouldBe 255
        Color.red(plate) shouldBeGreaterThan Color.green(plate)
        Color.green(plate) shouldBeGreaterThan 170
    }

    @Test
    fun `transparent source falls back to warm neutral backplate`() {
        val transparent = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        IconNormalizer().backplateColorFor(transparent) shouldBe IconNormalizer.FALLBACK_BACKPLATE
    }

    @Test
    fun `adaptive normalization preserves colourful background and clips everything`() {
        val background = solid(64, 64, Color.BLUE)
        val foreground = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        Canvas(foreground).drawRect(
            Rect(24, 24, 40, 40),
            Paint().apply { color = Color.RED },
        )

        val output = IconNormalizer().normalizeAdaptive(
            foreground = foreground,
            background = background,
            shape = IconShape.CIRCLE,
            outputSize = 96,
        )

        output.width shouldBe 96
        output.height shouldBe 96
        Color.alpha(output.getPixel(0, 0)) shouldBe 0
        Color.red(output.getPixel(48, 48)) shouldBeGreaterThan 180
        Color.blue(output.getPixel(48, 5)) shouldBeGreaterThan 150
    }

    @Test
    fun `neutral adaptive background is replaced by generated plate`() {
        val background = solid(64, 64, Color.WHITE)
        val foreground = solid(64, 64, Color.RED)
        val output = IconNormalizer().normalizeAdaptive(
            foreground = foreground,
            background = background,
            shape = IconShape.SQUIRCLE,
            outputSize = 96,
        )
        val plate = output.getPixel(48, 3)

        Color.alpha(plate) shouldBe 255
        Color.green(plate) shouldBeGreaterThan 150
    }

    @Test
    fun `clip to shape does not mutate source and clips non rectangular silhouettes`() {
        val source = solid(32, 32, Color.GREEN)
        val output = IconNormalizer().clipToShape(source, IconShape.HEXAGON, 80)

        output.width shouldBe 80
        output.height shouldBe 80
        Color.alpha(output.getPixel(0, 0)) shouldBe 0
        Color.alpha(output.getPixel(40, 40)) shouldBe 255
        Color.alpha(source.getPixel(0, 0)) shouldBe 255
    }
}
