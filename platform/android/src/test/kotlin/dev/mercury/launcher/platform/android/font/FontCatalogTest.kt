package dev.mercury.launcher.platform.android.font

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.Test
import java.net.URL

class FontCatalogTest {

    @Test
    fun allFontIdsAreUniqueAcrossBundledAndDownloadable() {
        val ids = FontCatalog.bundledFonts.map { it.fontId } +
            FontCatalog.downloadableFonts.map { it.fontId }
        ids.distinct() shouldHaveSize ids.size
    }

    @Test
    fun bundledEntriesCoverTheContractedFourFaces() {
        FontCatalog.bundledFonts.map { it.name }.toSet() shouldBe
            setOf("bebas-neue", "manrope", "lexend", "nunito")
    }

    @Test
    fun bundledAssetPathsFollowTheNameConvention() {
        FontCatalog.bundledFonts.forEach { font ->
            font.assetPath shouldBe "fonts/bundled/${font.name}.ttf"
        }
    }

    @Test
    fun downloadableEntriesCoverTheContractedEightFamilies() {
        FontCatalog.downloadableFonts.map { it.name }.toSet() shouldBe
            setOf(
                "montserrat", "poppins", "space-grotesk", "josefin-sans",
                "playfair-display", "dm-sans", "roboto-condensed", "sacramento",
            )
    }

    @Test
    fun downloadableUrlsAreWellFormedPreEncodedGoogleFontsRawUrls() {
        FontCatalog.downloadableFonts.forEach { font ->
            font.downloadUrl shouldStartWith "https://raw.githubusercontent.com/google/fonts/main/ofl/"
            // Brackets in variable-font file names must already be percent-encoded.
            font.downloadUrl shouldNotContain "["
            font.downloadUrl shouldNotContain "]"
            // Must parse as a valid absolute URL.
            URL(font.downloadUrl).host shouldBe "raw.githubusercontent.com"
            font.downloadUrl shouldMatch Regex("https://raw\\.githubusercontent\\.com/google/fonts/main/ofl/[a-z0-9]+/.+\\.ttf")
        }
    }

    @Test
    fun downloadableByteWindowsArePositiveAndOrdered() {
        FontCatalog.downloadableFonts.forEach { font ->
            font.minBytes shouldBeLessThan font.maxBytes
            font.minBytes shouldBeLessThan 2_000_000
        }
    }

    @Test
    fun lookupHelpersRoundTrip() {
        FontCatalog.bundledFonts.forEach { font ->
            FontCatalog.bundledFor(font.fontId) shouldBe font
            FontCatalog.downloadableFor(font.fontId) shouldBe null
        }
        FontCatalog.downloadableFonts.forEach { font ->
            FontCatalog.downloadableFor(font.fontId) shouldBe font
            FontCatalog.bundledFor(font.fontId) shouldBe null
        }
        FontCatalog.bundledFor("system") shouldBe null
        FontCatalog.isKnown("system") shouldBe true
        FontCatalog.isKnown("bundled:manrope") shouldBe true
        FontCatalog.isKnown("dl:montserrat") shouldBe true
        FontCatalog.isKnown("dl:nonsense") shouldBe false
    }
}
