package dev.mercury.launcher.core.iconpack

import dev.mercury.launcher.domain.model.AppKey

data class IconPackManifest(
    val packPackage: String,
    val componentToDrawable: Map<String, String>,
    val iconBack: String? = null,
    val iconMask: String? = null,
    val iconUpon: String? = null,
    val scaleFactor: Float = 1.0f,
)

object AppFilterParser {
    private val itemRegex = Regex("""<item\s+[^>]*component="ComponentInfo\{([^}]+)\}"[^>]*drawable="([^"]+)"[^>]*/?>""")
    private val backRegex = Regex("""<iconback\s+[^>]*img1="([^"]+)"[^>]*/?>""")
    private val maskRegex = Regex("""<iconmask\s+[^>]*img1="([^"]+)"[^>]*/?>""")
    private val uponRegex = Regex("""<iconupon\s+[^>]*img1="([^"]+)"[^>]*/?>""")
    private val scaleRegex = Regex("""<scale\s+[^>]*factor="([0-9.]+)"[^>]*/?>""")

    fun parse(packPackage: String, xml: String): IconPackManifest {
        require(packPackage.isNotBlank()) { "packPackage must not be blank" }
        val mappings = LinkedHashMap<String, String>()
        for (match in itemRegex.findAll(xml)) {
            val component = match.groupValues[1].trim()
            val drawable = match.groupValues[2].trim()
            if (component.isNotEmpty() && drawable.isNotEmpty()) {
                mappings[component] = drawable
            }
        }
        val iconBack = backRegex.find(xml)?.let { it.groupValues[1] }
        val iconMask = maskRegex.find(xml)?.let { it.groupValues[1] }
        val iconUpon = uponRegex.find(xml)?.let { it.groupValues[1] }
        val scale = scaleRegex.find(xml)?.let { it.groupValues[1].toFloatOrNull() } ?: 1.0f
        return IconPackManifest(
            packPackage = packPackage,
            componentToDrawable = mappings,
            iconBack = iconBack,
            iconMask = iconMask,
            iconUpon = iconUpon,
            scaleFactor = scale,
        )
    }
}

sealed interface IconResolution {
    data class UserOverride(val packPackage: String, val drawableName: String) : IconResolution
    data class PackDrawable(val packPackage: String, val drawableName: String) : IconResolution
    data class AdaptiveMonochrome(val tintColorArgb: Int) : IconResolution
    data class MonogramFallback(val letter: Char, val maskedWithPack: Boolean) : IconResolution
}

object IconPackResolver {
    fun resolve(
        appKey: AppKey,
        appLabel: String,
        activePack: IconPackManifest?,
        userOverrides: Map<String, IconResolution.UserOverride> = emptyMap(),
        monochromeEnabled: Boolean = false,
        monochromeOptOutPackages: Set<String> = emptySet(),
        hasMonochromeLayer: Boolean = false,
        tintColorArgb: Int = 0xFF222222.toInt(),
    ): IconResolution {
        val canonical = appKey.toCanonicalId()
        userOverrides[canonical]?.let { return it }

        val componentKey = "${appKey.packageName}/${appKey.activityName}"
        if (activePack != null) {
            val drawable = activePack.componentToDrawable[componentKey]
            if (drawable != null) {
                return IconResolution.PackDrawable(activePack.packPackage, drawable)
            }
        }

        if (monochromeEnabled && hasMonochromeLayer && appKey.packageName !in monochromeOptOutPackages) {
            return IconResolution.AdaptiveMonochrome(tintColorArgb)
        }

        val letter = appLabel.trim().firstOrNull()?.uppercaseChar() ?: '#'
        val masked = activePack != null && (activePack.iconMask != null || activePack.iconBack != null)
        return IconResolution.MonogramFallback(letter = letter, maskedWithPack = masked)
    }
}
