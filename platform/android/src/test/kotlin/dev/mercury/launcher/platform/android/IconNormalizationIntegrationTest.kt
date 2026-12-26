package dev.mercury.launcher.platform.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import androidx.test.core.app.ApplicationProvider
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.IconShape
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IconNormalizationIntegrationTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun solid(size: Int, color: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(color)
        return bitmap
    }

    @Test
    fun `pack composer applies layers before final shape clip`() {
        val composed = IconPackComposer().compose(
            appIcon = solid(48, Color.RED),
            back = solid(96, Color.BLUE),
            mask = null,
            upon = null,
            scaleFactor = 0.75f,
            outputSize = 96,
            shape = IconShape.CIRCLE,
        )

        composed.width shouldBe 96
        composed.height shouldBe 96
        Color.alpha(composed.getPixel(0, 0)) shouldBe 0
        Color.red(composed.getPixel(48, 48)) shouldBeGreaterThan 180
        Color.blue(composed.getPixel(48, 4)) shouldBeGreaterThan 150
    }

    @Test
    fun `loader normalizes legacy default icons onto shaped backplate`() {
        val result = PlatformIconLoader(context).resolve(
            appKey = AppKey("com.legacy", "com.legacy.Main"),
            label = "Legacy",
            defaultDrawable = ColorDrawable(Color.RED),
            targetDensityDpi = 320,
            shape = IconShape.CIRCLE,
            normalizeUnthemed = true,
        )

        result.shouldBeInstanceOf<AppIconResult.DefaultIcon>()
        val drawable = (result as AppIconResult.DefaultIcon).drawable
        drawable.shouldBeInstanceOf<BitmapDrawable>()
        val bitmap = (drawable as BitmapDrawable).bitmap
        bitmap.width shouldBe 96
        bitmap.height shouldBe 96
        Color.alpha(bitmap.getPixel(0, 0)) shouldBe 0
        Color.alpha(bitmap.getPixel(48, 48)) shouldBe 255
        result.isAdaptive.shouldBeFalse()
    }

    @Test
    fun `loader leaves unthemed defaults raw when normalization is disabled`() {
        val raw = ColorDrawable(Color.RED)
        val result = PlatformIconLoader(context).resolve(
            appKey = AppKey("com.raw", "com.raw.Main"),
            label = "Raw",
            defaultDrawable = raw,
            targetDensityDpi = 320,
            shape = IconShape.CIRCLE,
            normalizeUnthemed = false,
        )

        result.shouldBeInstanceOf<AppIconResult.DefaultIcon>()
        (result as AppIconResult.DefaultIcon).drawable shouldBe raw
    }

    @Test
    fun `loader normalizes adaptive default layers and reports bitmap output`() {
        val adaptive = AdaptiveIconDrawable(
            ColorDrawable(Color.BLUE),
            ColorDrawable(Color.RED),
        )
        val result = PlatformIconLoader(context).resolve(
            appKey = AppKey("com.adaptive", "com.adaptive.Main"),
            label = "Adaptive",
            defaultDrawable = adaptive,
            targetDensityDpi = 320,
            shape = IconShape.SQUIRCLE,
            normalizeUnthemed = true,
        )

        result.shouldBeInstanceOf<AppIconResult.DefaultIcon>()
        val typed = result as AppIconResult.DefaultIcon
        typed.isAdaptive.shouldBeFalse()
        val bitmap = (typed.drawable as BitmapDrawable).bitmap
        bitmap.width shouldBe 96
        bitmap.height shouldBe 96
        Color.alpha(bitmap.getPixel(0, 0)) shouldBe 0
        Color.alpha(bitmap.getPixel(48, 48)) shouldBe 255
    }

    @Test
    fun `themed composer uses exact shape when supplied`() {
        val glyph = solid(108, Color.WHITE)
        val output = ThemedIconComposer().compose(
            glyph = glyph,
            plateArgb = Color.BLACK,
            glyphArgb = Color.WHITE,
            outputSize = 80,
            shape = IconShape.HEXAGON,
        )

        output.width shouldBe 80
        output.height shouldBe 80
        Color.alpha(output.getPixel(0, 0)) shouldBe 0
        Color.alpha(output.getPixel(40, 40)) shouldBe 255
    }
}
