package dev.mercury.launcher.core.iconpack

import dev.mercury.launcher.domain.model.AppKey
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class IconPackResolverTest {

    private val sampleXml = """
        <resources>
            <iconback img1="icon_back" />
            <iconmask img1="icon_mask" />
            <iconupon img1="icon_upon" />
            <scale factor="0.85" />
            <item component="ComponentInfo{com.maps/com.maps.Main}" drawable="ic_maps" />
            <item component="ComponentInfo{ }" drawable="ic_empty" />
            <item component="ComponentInfo{com.blank/com.blank.Main}" drawable=" " />
        </resources>
    """.trimIndent()

    @Test
    fun `parses appfilter xml metadata and component mappings`() {
        val manifest = AppFilterParser.parse("dev.icons.minimal", sampleXml)
        manifest.packPackage shouldBe "dev.icons.minimal"
        manifest.iconBack shouldBe "icon_back"
        manifest.iconMask shouldBe "icon_mask"
        manifest.iconUpon shouldBe "icon_upon"
        manifest.scaleFactor shouldBe 0.85f
        manifest.componentToDrawable shouldBe mapOf("com.maps/com.maps.Main" to "ic_maps")

        val minimal = AppFilterParser.parse("dev.icons.empty", "<resources/>")
        minimal.scaleFactor shouldBe 1.0f
        minimal.iconBack shouldBe null
        minimal.iconMask shouldBe null
        minimal.iconUpon shouldBe null

        val badScale = AppFilterParser.parse("dev.icons.bad", """<resources><scale factor=".." /></resources>""")
        badScale.scaleFactor shouldBe 1.0f

        shouldThrow<IllegalArgumentException> { AppFilterParser.parse(" ", sampleXml) }
    }

    @Test
    fun `resolves user override, pack drawable, adaptive monochrome with opt-out, and monogram fallback`() {
        val manifest = AppFilterParser.parse("dev.icons.minimal", sampleXml)
        val mapsKey = AppKey("com.maps", "com.maps.Main")
        val notesKey = AppKey("com.notes", "com.notes.Main")

        val override = IconResolution.UserOverride("dev.icons.custom", "ic_custom_maps")
        IconPackResolver.resolve(
            appKey = mapsKey,
            appLabel = "Maps",
            activePack = manifest,
            userOverrides = mapOf(mapsKey.toCanonicalId() to override),
        ) shouldBe override

        IconPackResolver.resolve(
            appKey = mapsKey,
            appLabel = "Maps",
            activePack = manifest,
        ) shouldBe IconResolution.PackDrawable("dev.icons.minimal", "ic_maps")

        IconPackResolver.resolve(
            appKey = notesKey,
            appLabel = "Notes",
            activePack = manifest,
            monochromeEnabled = true,
            hasMonochromeLayer = true,
            tintColorArgb = 0xFF00AAFF.toInt(),
        ) shouldBe IconResolution.AdaptiveMonochrome(0xFF00AAFF.toInt())

        IconPackResolver.resolve(
            appKey = notesKey,
            appLabel = "Notes",
            activePack = manifest,
            monochromeEnabled = true,
            monochromeOptOutPackages = setOf("com.notes"),
            hasMonochromeLayer = true,
        ) shouldBe IconResolution.MonogramFallback('N', maskedWithPack = true)

        IconPackResolver.resolve(
            appKey = notesKey,
            appLabel = "   ",
            activePack = null,
            monochromeEnabled = true,
            hasMonochromeLayer = false,
        ) shouldBe IconResolution.MonogramFallback('#', maskedWithPack = false)

        val maskOnly = IconPackManifest("dev.icons.m", emptyMap(), iconBack = null, iconMask = "m")
        IconPackResolver.resolve(notesKey, "Notes", maskOnly) shouldBe
            IconResolution.MonogramFallback('N', maskedWithPack = true)

        val backOnly = IconPackManifest("dev.icons.b", emptyMap(), iconBack = "b", iconMask = null)
        IconPackResolver.resolve(notesKey, "Notes", backOnly) shouldBe
            IconResolution.MonogramFallback('N', maskedWithPack = true)

        val noMask = IconPackManifest("dev.icons.n", emptyMap())
        IconPackResolver.resolve(notesKey, "Notes", noMask) shouldBe
            IconResolution.MonogramFallback('N', maskedWithPack = false)
    }
}
