package dev.mercury.launcher.platform.android

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import dev.mercury.launcher.domain.model.AppKey
import org.xmlpull.v1.XmlPullParser

/**
 * Platform-friendly icon result: either a real [Drawable] the UI lane can draw,
 * or a small descriptor it can render itself (monogram / missing pack icon).
 */
sealed class AppIconResult {
    /** Default launcher icon (badged for the owning profile). */
    data class DefaultIcon(
        val drawable: Drawable,
        val isAdaptive: Boolean,
        val monochrome: Drawable?,
    ) : AppIconResult()

    /** Icon resolved from an icon pack's resources. */
    data class PackIcon(
        val drawable: Drawable,
        val packPackage: String,
        val drawableName: String,
    ) : AppIconResult()

    /**
     * Default icon masked onto an active pack's `iconback`/`iconmask`/
     * `iconupon` layers for apps the pack does not explicitly map
     * (Niagara-style coverage of unmapped apps). Callers that only unpack
     * [PackIcon]/[DefaultIcon] degrade safely to their default branch.
     */
    data class MaskedPackIcon(
        val drawable: Drawable,
        val packPackage: String,
    ) : AppIconResult()

    /** Icon pack had a mapping but the drawable could not be loaded. */
    data class PackIconUnavailable(
        val packPackage: String,
        val drawableName: String,
    ) : AppIconResult()

    /** Letter fallback when no drawable could be produced. */
    data class Monogram(val letter: Char) : AppIconResult()
}

/** Decomposed layers of an [AdaptiveIconDrawable]. */
data class AdaptiveLayers(
    val background: Drawable?,
    val foreground: Drawable?,
    val monochrome: Drawable?,
)

/**
 * Parsed `appfilter.xml` index of a third-party icon pack. Plain data so the app
 * lane can feed it into `core:iconpack` resolvers if desired.
 */
data class IconPackIndex(
    val packPackage: String,
    /** "pkg/activity" component key -> drawable resource name. */
    val componentToDrawable: Map<String, String>,
    val iconBackName: String? = null,
    val iconMaskName: String? = null,
    val iconUponName: String? = null,
    val scaleFactor: Float = 1.0f,
) {
    fun drawableFor(appKey: AppKey): String? =
        componentToDrawable["${appKey.packageName}/${appKey.activityName}"]

    /** True when the pack declares any masking layer for unmapped apps. */
    val hasMaskLayers: Boolean
        get() = iconBackName != null || iconMaskName != null || iconUponName != null
}

/**
 * Loads default, adaptive, icon-pack and fallback icons. Every PackageManager /
 * Resources call is guarded so missing packs or OEM quirks degrade to a monogram
 * instead of throwing.
 */
class PlatformIconLoader(
    private val context: Context,
    private val composer: IconPackComposer = IconPackComposer(),
    /**
     * Optional override yielding the raw XML contents of a pack's
     * drawable-list documents (`drawables.xml`/`drawable.xml`-style `<item>`
     * lists from res/xml or assets). Null (default) resolves them from the
     * pack's installed resources; tests inject canned XML.
     */
    private val drawableListXmlProvider: ((String) -> List<String>)? = null,
    /**
     * Optional override yielding a pack's appfilter.xml content for
     * [loadIconPackIndex]. Null (default) reads it from pack resources.
     */
    private val appFilterXmlProvider: ((String) -> String?)? = null,
    /** Composites themed (monochrome) icons; injectable for tests. */
    private val themedComposer: ThemedIconComposer = ThemedIconComposer(),
    /**
     * Optional override for decoding pack layer bitmaps (back/mask/upon).
     * Production callers leave it null so layers load via [packDrawable];
     * tests inject it to exercise masked composition without real packs.
     * Must stay the LAST parameter so trailing-lambda call sites keep
     * binding to it.
     */
    private val layerBitmapProvider: ((IconPackIndex, String) -> Bitmap?)? = null,
) {

    /** Decoded pack layer bitmaps, keyed by "packPackage:drawableName". */
    private val layerCache = LruCache<String, Bitmap>(LAYER_CACHE_ENTRIES)

    /** Profile-badged default icon for a launcher activity. */
    fun defaultIcon(info: LauncherActivityInfo, density: Int = 0): Drawable? =
        runCatching { info.getBadgedIcon(density) }.getOrNull()

    fun defaultIconForApp(packageName: String): Drawable? = runCatching {
        context.packageManager.getApplicationIcon(packageName)
    }.getOrNull()

    /** Splits an adaptive icon into background/foreground/monochrome layers. */
    fun decomposeAdaptive(drawable: Drawable?): AdaptiveLayers? {
        val adaptive = drawable as? AdaptiveIconDrawable ?: return null
        val monochrome = if (Build.VERSION.SDK_INT >= 33) {
            runCatching { adaptive.monochrome }.getOrNull()
        } else {
            null
        }
        return AdaptiveLayers(
            background = runCatching { adaptive.background }.getOrNull(),
            foreground = runCatching { adaptive.foreground }.getOrNull(),
            monochrome = monochrome,
        )
    }

    /** Monochrome (themed) layer when the icon is adaptive and exposes one. */
    fun monochromeLayer(drawable: Drawable?): Drawable? =
        decomposeAdaptive(drawable)?.monochrome

    /** First uppercase letter for monogram fallbacks; '#' for blank labels. */
    fun monogramFor(label: String): Char =
        label.trim().firstOrNull()?.uppercaseChar() ?: '#'

    /**
     * Parses `appfilter.xml` from an installed icon pack's resources.
     * Returns null when the pack is missing or its appfilter cannot be read.
     */
    fun loadIconPackIndex(packPackage: String): IconPackIndex? {
        if (packPackage.isBlank()) return null
        appFilterXmlProvider?.invoke(packPackage)
            ?.takeIf { it.isNotBlank() }
            ?.let { return parseAppFilter(packPackage, it) }
        val res = resourcesFor(packPackage) ?: return null
        val xml = readAppFilterXml(res, packPackage) ?: return null
        return parseAppFilter(packPackage, xml)
    }

    /** Pure parser for `appfilter.xml` content (testable without Resources). */
    fun parseAppFilter(packPackage: String, xml: String): IconPackIndex {
        val mappings = LinkedHashMap<String, String>()
        val itemRegex = Regex(
            """<item\s+[^>]*component="ComponentInfo\{([^}]+)\}"[^>]*drawable="([^"]+)"[^>]*/?>""",
        )
        for (match in itemRegex.findAll(xml)) {
            val component = match.groupValues[1].trim()
            val drawable = match.groupValues[2].trim()
            if (component.isNotEmpty() && drawable.isNotEmpty()) {
                mappings[component] = drawable
            }
        }
        fun attr(tag: String, attrName: String): String? =
            Regex("""<$tag\s+[^>]*$attrName="([^"]+)"[^>]*/?>""")
                .find(xml)?.groupValues?.get(1)

        return IconPackIndex(
            packPackage = packPackage,
            componentToDrawable = mappings,
            iconBackName = attr("iconback", "img1"),
            iconMaskName = attr("iconmask", "img1"),
            iconUponName = attr("iconupon", "img1"),
            scaleFactor = attr("scale", "factor")?.toFloatOrNull() ?: 1.0f,
        )
    }

    /** Loads a drawable out of an icon pack's resources by resource name. */
    fun packDrawable(index: IconPackIndex, drawableName: String): Drawable? {
        if (drawableName.isBlank()) return null
        val res = resourcesFor(index.packPackage) ?: return null
        val id = identifier(res, index.packPackage, drawableName, "drawable")
            .takeIf { it != 0 }
            ?: identifier(res, index.packPackage, drawableName, "mipmap")
        if (id == 0) return null
        return runCatching { res.getDrawable(id, null) }.getOrNull()
    }

    /** Convenience overload: load a pack drawable without an [IconPackIndex]. */
    fun packDrawable(packPackage: String, drawableName: String): Drawable? =
        packDrawable(IconPackIndex(packPackage, emptyMap()), drawableName)

    /**
     * Enumerates the drawable names an icon pack ships, for icon-override
     * pickers. `res/drawable-*` entries cannot be enumerated by name, so the
     * list is gathered from the pack's declared drawable-list documents:
     *
     * 1. `res/xml/drawables.xml`, `res/xml/drawable.xml`,
     *    `assets/drawables.xml` and `assets/drawable.xml` — `<item>name</item>`,
     *    `<item drawable="name"/>` or `<drawable name="name"/>` entries.
     * 2. Fallback when no list document exists: every drawable referenced by
     *    the pack's appfilter.xml (component mappings plus iconback/iconmask/
     *    iconupon layer names).
     *
     * Returns sorted distinct names capped at [limit]; an empty list when the
     * pack is missing or declares nothing.
     */
    fun listPackDrawableNames(
        packPackage: String,
        limit: Int = MAX_DRAWABLE_LIST_NAMES,
    ): List<String> {
        if (packPackage.isBlank()) return emptyList()
        val names = LinkedHashSet<String>()
        val xmlDocs = drawableListXmlProvider?.invoke(packPackage)
            ?: drawableListXmls(packPackage)
        for (xml in xmlDocs) {
            names += parseDrawableNamesXml(xml)
        }
        if (names.isEmpty()) {
            loadIconPackIndex(packPackage)?.let { index ->
                names += index.componentToDrawable.values
                names += listOfNotNull(
                    index.iconBackName, index.iconMaskName, index.iconUponName,
                )
            }
        }
        return names.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .take(limit.coerceAtLeast(1))
            .toList()
    }

    /**
     * Decoded drawables behind [listPackDrawableNames] — pairs of drawable
     * name and [Drawable], skipping names that fail to resolve. Icon-override
     * pickers can render this lazily.
     */
    fun listPackDrawables(
        packPackage: String,
        limit: Int = MAX_DRAWABLE_LIST_NAMES,
    ): List<Pair<String, Drawable>> =
        listPackDrawableNames(packPackage, limit).mapNotNull { name ->
            packDrawable(packPackage, name)?.let { name to it }
        }

    /**
     * Pure parser for drawable-list XML: `<item>name</item>` text entries and
     * `<item drawable="name"/>` / `<drawable name="name"/>` attribute forms.
     * Public so tests and the app lane can feed arbitrary XML.
     */
    fun parseDrawableNamesXml(xml: String): List<String> {
        // Single pass preserves document order across both forms:
        //   attribute: <item drawable="ic_a"/>, <drawable name="ic_a"/>
        //   text:      <item>ic_a</item>
        val pattern = Regex(
            """<(?:item|drawable)\s+[^>]*(?:drawable|name)\s*=\s*"([^"]+)"|<item>\s*([^<]+?)\s*</item>""",
        )
        val names = LinkedHashSet<String>()
        for (match in pattern.findAll(xml)) {
            val value = match.groupValues[1].ifEmpty { match.groupValues[2] }
            if (value.isNotBlank()) names += value.trim()
        }
        return names.toList()
    }

    /**
     * Resolves an icon for [appKey] honouring per-app overrides, then the icon
     * pack index, then the caller-provided default drawable, then a monogram.
     *
     * [overrides] maps canonical app ids ("pkg/activity#PROFILE") or
     * "pkg/activity" component keys to "packPackage:drawableName" or a bare
     * drawable name within [activePack].
     */
    fun resolve(
        appKey: AppKey,
        label: String,
        defaultDrawable: Drawable?,
        activePack: IconPackIndex? = null,
        overrides: Map<String, String> = emptyMap(),
        preferMonochrome: Boolean = false,
    ): AppIconResult {
        val canonical = appKey.toCanonicalId()
        val componentKey = "${appKey.packageName}/${appKey.activityName}"
        val overrideSpec = overrides[canonical] ?: overrides[componentKey]
        if (overrideSpec != null) {
            val (pack, name) = parseOverride(overrideSpec, activePack)
            if (pack != null && name != null) {
                packDrawable(pack, name)?.let {
                    return AppIconResult.PackIcon(it, pack.packPackage, name)
                }
                return AppIconResult.PackIconUnavailable(pack.packPackage, name)
            }
        }

        if (activePack != null) {
            val drawableName = activePack.drawableFor(appKey)
            if (drawableName != null) {
                packDrawable(activePack, drawableName)?.let {
                    return AppIconResult.PackIcon(it, activePack.packPackage, drawableName)
                }
                return AppIconResult.PackIconUnavailable(activePack.packPackage, drawableName)
            }

            // Niagara parity: an unmapped app gets its default icon masked onto
            // the pack's back/mask/upon layers so the grid stays consistent.
            if (defaultDrawable != null && activePack.hasMaskLayers) {
                composeMaskedPackIcon(defaultDrawable, activePack)?.let {
                    return AppIconResult.MaskedPackIcon(it, activePack.packPackage)
                }
            }
        }

        if (defaultDrawable != null) {
            val layers = decomposeAdaptive(defaultDrawable)
            if (preferMonochrome && layers?.monochrome != null) {
                // A raw monochrome layer is a white-on-transparent silhouette;
                // drawn as-is it renders as a black blob on the wallpaper.
                // Compose a themed plate+glyph icon instead and fall back to
                // the regular icon when composition is impossible.
                themedMonochromeIcon(layers.monochrome)?.let { themed ->
                    return AppIconResult.DefaultIcon(
                        drawable = themed,
                        isAdaptive = true,
                        monochrome = layers.monochrome,
                    )
                }
            }
            return AppIconResult.DefaultIcon(
                drawable = defaultDrawable,
                isAdaptive = layers != null,
                monochrome = layers?.monochrome,
            )
        }

        return AppIconResult.Monogram(monogramFor(label))
    }

    /**
     * Convenience overload for [LauncherActivityInfo]-based callers: resolves
     * using `info.getBadgedIcon(density)` as the default drawable so the icon
     * carries the owning profile's badge. Equivalent to calling [defaultIcon]
     * and passing the result to [resolve].
     */
    fun resolveForActivity(
        info: LauncherActivityInfo,
        appKey: AppKey,
        label: String,
        density: Int = 0,
        activePack: IconPackIndex? = null,
        overrides: Map<String, String> = emptyMap(),
        preferMonochrome: Boolean = false,
    ): AppIconResult = resolve(
        appKey = appKey,
        label = label,
        defaultDrawable = defaultIcon(info, density),
        activePack = activePack,
        overrides = overrides,
        preferMonochrome = preferMonochrome,
    )

    /**
     * Composites [defaultDrawable] onto [pack]'s back/mask/upon layers.
     * Returns null when none of the declared layers can be decoded, letting
     * the caller degrade to the default icon or a monogram.
     */
    private fun composeMaskedPackIcon(
        defaultDrawable: Drawable,
        pack: IconPackIndex,
    ): Drawable? {
        val back = pack.iconBackName?.let { packLayerBitmap(pack, it) }
        val mask = pack.iconMaskName?.let { packLayerBitmap(pack, it) }
        val upon = pack.iconUponName?.let { packLayerBitmap(pack, it) }
        if (back == null && mask == null && upon == null) return null

        val outputSize = composer.outputSize(back, mask, upon)
        val appBitmap = rasterize(defaultDrawable, outputSize)
        val composed = composer.compose(
            appIcon = appBitmap,
            back = back,
            mask = mask,
            upon = upon,
            scaleFactor = pack.scaleFactor,
            outputSize = outputSize,
        )
        return BitmapDrawable(context.resources, composed)
    }

    /**
     * Decoded bitmap for one pack layer (back/mask/upon drawable name), cached
     * per "packPackage:drawableName" so resolving ~100 apps does not re-decode
     * the same layers for every unmapped icon.
     */
    private fun packLayerBitmap(index: IconPackIndex, drawableName: String): Bitmap? {
        val key = "${index.packPackage}:$drawableName"
        layerCache.get(key)?.let { return it }
        val bitmap = layerBitmapProvider?.invoke(index, drawableName)
            ?: packDrawable(index, drawableName)?.let { rasterize(it) }
        if (bitmap != null) {
            layerCache.put(key, bitmap)
        }
        return bitmap
    }

    /**
     * Renders an adaptive monochrome layer as a themed icon: a background
     * plate in the system accent colour (API 31+, fixed neutrals otherwise)
     * with the glyph silhouette tinted in a contrasting ink colour. Returns
     * null when the layer cannot be rasterized or composed.
     */
    private fun themedMonochromeIcon(monochrome: Drawable): Drawable? {
        val bitmap = runCatching {
            rasterize(monochrome, ThemedIconComposer.DEFAULT_OUTPUT_SIZE)
        }.getOrNull() ?: return null
        val (plate, glyph) = themedIconColors()
        val composed = runCatching {
            themedComposer.compose(bitmap, plate, glyph)
        }.getOrNull() ?: return null
        return BitmapDrawable(context.resources, composed)
    }

    /**
     * Plate/glyph colour pair for themed icons. On API 31+ the plate uses the
     * system accent colour ([android.R.color.system_accent1_500]) and the
     * glyph is the darker or lighter ink whichever contrasts; older releases
     * fall back to fixed neutral colours.
     */
    private fun themedIconColors(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val accent = runCatching {
                context.resources.getColor(
                    android.R.color.system_accent1_500,
                    context.theme,
                )
            }.getOrNull()
            if (accent != null && accent != Color.TRANSPARENT) {
                val glyph = if (relativeLuminance(accent) > LUMINANCE_SPLIT) {
                    INK_ON_LIGHT_SURFACE
                } else {
                    INK_ON_DARK_SURFACE
                }
                return accent to glyph
            }
        }
        return FALLBACK_PLATE to FALLBACK_GLYPH
    }

    /** WCAG-style relative luminance of an ARGB colour, 0f (black) .. 1f (white). */
    private fun relativeLuminance(argb: Int): Float {
        fun channel(shift: Int): Float =
            ((argb shr shift) and 0xFF) / 255f
        // sRGB luma weights.
        return 0.2126f * channel(16) + 0.7152f * channel(8) + 0.0722f * channel(0)
    }

    /** Rasterizes any [Drawable] into a square ARGB bitmap of [size] px. */
    private fun rasterize(drawable: Drawable, size: Int? = null): Bitmap {
        val edge = size
            ?: drawable.intrinsicWidth.takeIf { it > 0 }
            ?: drawable.intrinsicHeight.takeIf { it > 0 }
            ?: IconPackComposer.DEFAULT_OUTPUT_SIZE
        val bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, edge, edge)
        runCatching { drawable.draw(canvas) }
        return bitmap
    }

    private fun parseOverride(
        spec: String,
        activePack: IconPackIndex?,
    ): Pair<IconPackIndex?, String?> {
        val sep = spec.indexOf(':')
        return if (sep > 0) {
            val packPackage = spec.substring(0, sep).trim()
            val name = spec.substring(sep + 1).trim()
            val pack = if (activePack?.packPackage == packPackage) {
                activePack
            } else {
                // Packs without a parseable appfilter still resolve bare
                // drawable names; an empty index keeps packDrawable working.
                loadIconPackIndex(packPackage)
                    ?: IconPackIndex(packPackage, emptyMap())
            }
            pack to name
        } else {
            activePack to spec.trim().takeIf { it.isNotEmpty() }
        }
    }

    private fun resourcesFor(packPackage: String): Resources? = runCatching {
        context.packageManager.getResourcesForApplication(packPackage)
    }.getOrNull()

    private fun identifier(res: Resources, pkg: String, name: String, defType: String): Int =
        runCatching { res.getIdentifier(name, defType, pkg) }.getOrDefault(0)

    private fun readAppFilterXml(res: Resources, packPackage: String): String? {
        // Primary location: res/xml/appfilter.xml
        val xmlId = identifier(res, packPackage, "appfilter", "xml")
        if (xmlId != 0) {
            runCatching {
                res.getXml(xmlId).use { parser -> return parseXmlItems(parser) }
            }
        }
        // Fallback: assets/appfilter.xml
        return runCatching {
            res.assets.open("appfilter.xml").bufferedReader().use { it.readText() }
        }.getOrNull()
    }

    /**
     * Gathers the raw contents of a pack's drawable-list documents: every
     * `res/xml/<base>.xml` and `assets/<base>.xml` for [DRAWABLE_LIST_BASE_NAMES]
     * that resolves. res/xml documents are re-serialized into the pseudo-XML
     * text [parseDrawableNamesXml] understands.
     */
    private fun drawableListXmls(packPackage: String): List<String> {
        val res = resourcesFor(packPackage) ?: return emptyList()
        val docs = ArrayList<String>(DRAWABLE_LIST_BASE_NAMES.size)
        for (base in DRAWABLE_LIST_BASE_NAMES) {
            val xmlId = identifier(res, packPackage, base, "xml")
            if (xmlId != 0) {
                runCatching {
                    res.getXml(xmlId).use { docs += serializeDrawableListXml(it) }
                }
            }
            runCatching {
                res.assets.open("$base.xml").bufferedReader()
                    .use { docs += it.readText() }
            }
        }
        return docs
    }

    /**
     * Re-serializes `<item>`/`<drawable>` tags from a compiled
     * `res/xml/<name>.xml` document — attributes plus text content — into the
     * pseudo-XML form [parseDrawableNamesXml] parses, so the same regex-based
     * parser serves both res/xml and assets sources.
     */
    private fun serializeDrawableListXml(parser: XmlResourceParser): String {
        val sb = StringBuilder()
        var event = runCatching { parser.eventType }
            .getOrDefault(XmlPullParser.END_DOCUMENT)
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name in DRAWABLE_LIST_TAGS) {
                sb.append('<').append(parser.name)
                for (i in 0 until parser.attributeCount) {
                    sb.append(' ')
                        .append(parser.getAttributeName(i))
                        .append("=\"")
                        .append(parser.getAttributeValue(i))
                        .append('"')
                }
                // nextText() lands the parser on the closing END_TAG; failures
                // (mixed content) are ignored and recovered by next() below.
                val text = runCatching { parser.nextText() }.getOrNull()
                if (text.isNullOrBlank()) {
                    sb.append("/>")
                } else {
                    sb.append('>').append(text).append("</")
                        .append(parser.name).append('>')
                }
            }
            event = runCatching { parser.next() }
                .getOrDefault(XmlPullParser.END_DOCUMENT)
        }
        return sb.toString()
    }

    private fun parseXmlItems(parser: XmlResourceParser): String {
        // Re-serialize into the pseudo-XML text parseAppFilter understands so the
        // single regex-based parser serves both res/xml and assets sources.
        val sb = StringBuilder()
        var event = runCatching { parser.eventType }.getOrDefault(XmlPullParser.END_DOCUMENT)
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val tag = parser.name
                sb.append('<').append(tag).append(' ')
                val attrs = (0 until parser.attributeCount)
                    .associate { parser.getAttributeName(it) to parser.getAttributeValue(it) }
                // Emit attributes in the order parseAppFilter's regex expects:
                // component before drawable, so reordering in the source XML is safe.
                val ordered = listOf("component", "drawable") +
                    attrs.keys.filter { it != "component" && it != "drawable" }
                for (name in ordered) {
                    sb.append(name).append("=\"").append(attrs[name]).append("\" ")
                }
                sb.append("/>")
            }
            event = runCatching { parser.next() }.getOrDefault(XmlPullParser.END_DOCUMENT)
        }
        return sb.toString()
    }

    private companion object {
        /** ~4 layers per pack x a handful of active/override packs. */
        const val LAYER_CACHE_ENTRIES = 32

        /** Default cap for [listPackDrawableNames]/[listPackDrawables]. */
        const val MAX_DRAWABLE_LIST_NAMES = 500

        /**
         * Base names of icon-pack drawable-list documents, probed in both
         * `res/xml/<base>.xml` and `assets/<base>.xml`.
         */
        val DRAWABLE_LIST_BASE_NAMES = listOf("drawables", "drawable")

        /** Tags that carry drawable names inside drawable-list documents. */
        val DRAWABLE_LIST_TAGS = setOf("item", "drawable")

        /** Plate luminance above which the glyph switches to dark ink. */
        const val LUMINANCE_SPLIT = 0.5f

        /** Near-black ink for light accent plates. */
        const val INK_ON_LIGHT_SURFACE = 0xFF1A1C1E.toInt()

        /** Near-white ink for dark accent plates. */
        const val INK_ON_DARK_SURFACE = 0xFFF5F6F7.toInt()

        /** Neutral dark plate used pre-S or when the accent colour is missing. */
        const val FALLBACK_PLATE = 0xFF2E3236.toInt()

        /** Near-white glyph paired with [FALLBACK_PLATE]. */
        const val FALLBACK_GLYPH = 0xFFF2F4F6.toInt()
    }
}

/** An icon pack installed on the device, discovered via theme intent filters. */
data class InstalledIconPack(
    val packageName: String,
    val label: String,
)

/**
 * Installed icon packs advertise theme intent filters on their activities.
 * Shared by the settings icon-pack picker and the per-app icon override
 * picker so both surfaces see the same pack list.
 */
fun Context.queryInstalledIconPacks(): List<InstalledIconPack> {
    val pm = packageManager
    val packs = LinkedHashMap<String, String>()
    for (action in ICON_PACK_THEME_ACTIONS) {
        val infos = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(Intent(action), PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(Intent(action), 0)
            }
        }.getOrDefault(emptyList())
        infos.forEach { info ->
            val pkg = info.activityInfo?.packageName ?: return@forEach
            if (pkg != packageName) {
                packs.putIfAbsent(pkg, runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg))
            }
        }
    }
    return packs.map { (pkg, label) -> InstalledIconPack(pkg, label) }
        .sortedBy { it.label.lowercase() }
}

private val ICON_PACK_THEME_ACTIONS = listOf(
    "org.adw.launcher.THEMES",
    "com.gau.go.launcherex.theme",
    "com.anddoes.launcher.THEME",
    "app.lawnchair.icons.THEMED_ICON",
    "com.novalauncher.THEME",
)
