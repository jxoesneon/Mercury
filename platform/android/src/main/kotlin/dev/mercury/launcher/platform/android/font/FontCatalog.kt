package dev.mercury.launcher.platform.android.font

/**
 * Static, data-driven registry of every typeface Mercury knows about.
 *
 * Font ids follow the [dev.mercury.launcher.domain.model.ThemePreference.fontId] contract:
 *  - `"system"`          -> no entry here; callers fall back to the platform default typeface
 *  - `"bundled:<name>"`  -> an OFL font shipped inside the APK assets (offline, always available)
 *  - `"dl:<name>"`       -> an OFL font fetched lazily from the google/fonts GitHub mirror
 *
 * Adding a new font is a matter of appending one entry to [bundledFonts] or
 * [downloadableFonts]; no other code needs to change.
 */
object FontCatalog {

    const val SYSTEM_FONT_ID = "system"
    const val BUNDLED_PREFIX = "bundled:"
    const val DOWNLOADABLE_PREFIX = "dl:"

    /**
     * A typeface packaged in `app/src/main/assets/fonts/bundled/`.
     *
     * @param name the `<name>` part of the `bundled:<name>` font id (also the asset file stem)
     * @param displayName human-readable label for the settings UI
     * @param assetPath path relative to the assets root
     * @param designNotes guidance for UI lanes about where the face shines
     */
    data class BundledFont(
        val name: String,
        val displayName: String,
        val assetPath: String,
        val designNotes: String,
    ) {
        val fontId: String get() = "$BUNDLED_PREFIX$name"
    }

    /**
     * A typeface downloaded on demand into app-private storage.
     *
     * @param name the `<name>` part of the `dl:<name>` font id (also the local file stem)
     * @param displayName human-readable label for the settings UI
     * @param downloadUrl pre-encoded direct raw file URL in the google/fonts GitHub repo
     * @param minBytes / [maxBytes] accepted byte-size window used to validate downloads and
     *   cached files; the window is intentionally wide (upstream variable fonts are re-generated
     *   occasionally) — corruption is caught separately by TTF magic validation
     * @param designNotes guidance for UI lanes about where the face shines
     */
    data class DownloadableFont(
        val name: String,
        val displayName: String,
        val downloadUrl: String,
        val minBytes: Long,
        val maxBytes: Long,
        val designNotes: String,
    ) {
        val fontId: String get() = "$DOWNLOADABLE_PREFIX$name"

        fun sizeWithinBounds(bytes: Long): Boolean = bytes in minBytes..maxBytes
    }

    private const val RAW_BASE = "https://raw.githubusercontent.com/google/fonts/main/ofl"

    val bundledFonts: List<BundledFont> = listOf(
        BundledFont(
            name = "bebas-neue",
            displayName = "Bebas Neue",
            assetPath = "fonts/bundled/bebas-neue.ttf",
            designNotes = "Condensed all-caps display face; ideal for the BOLD_CONDENSED clock " +
                "and large hero numerals. Poor below ~14sp — no lowercase.",
        ),
        BundledFont(
            name = "manrope",
            displayName = "Manrope",
            assetPath = "fonts/bundled/manrope.ttf",
            designNotes = "Modern geometric sans with open apertures; great general-purpose " +
                "label face, crisp at small sizes.",
        ),
        BundledFont(
            name = "lexend",
            displayName = "Lexend",
            assetPath = "fonts/bundled/lexend.ttf",
            designNotes = "Readability-optimised sans (designed for dyslexia-friendly legibility); " +
                "best default for dense label grids and accessibility-conscious users.",
        ),
        BundledFont(
            name = "nunito",
            displayName = "Nunito",
            assetPath = "fonts/bundled/nunito.ttf",
            designNotes = "Rounded, friendly sans; softens minimal themes, works well for " +
                "labels paired with a condensed clock face.",
        ),
    )

    val downloadableFonts: List<DownloadableFont> = listOf(
        DownloadableFont(
            name = "montserrat",
            displayName = "Montserrat",
            downloadUrl = "$RAW_BASE/montserrat/Montserrat%5Bwght%5D.ttf",
            minBytes = 350_000,
            maxBytes = 1_150_000,
            designNotes = "Variable geometric sans inspired by Buenos Aires signage; the classic " +
                "Niagara-style clean label face.",
        ),
        DownloadableFont(
            name = "poppins",
            displayName = "Poppins",
            downloadUrl = "$RAW_BASE/poppins/Poppins-Regular.ttf",
            minBytes = 80_000,
            maxBytes = 250_000,
            designNotes = "Geometric sans with circular forms and even colour; friendly modern " +
                "labels. Static regular weight (upstream ships no variable build).",
        ),
        DownloadableFont(
            name = "space-grotesk",
            displayName = "Space Grotesk",
            downloadUrl = "$RAW_BASE/spacegrotesk/SpaceGrotesk%5Bwght%5D.ttf",
            minBytes = 65_000,
            maxBytes = 210_000,
            designNotes = "Variable tech-flavoured grotesque; quirky but controlled — strong pick " +
                "for clock digits with personality.",
        ),
        DownloadableFont(
            name = "josefin-sans",
            displayName = "Josefin Sans",
            downloadUrl = "$RAW_BASE/josefinsans/JosefinSans%5Bwght%5D.ttf",
            minBytes = 55_000,
            maxBytes = 180_000,
            designNotes = "Variable art-deco geometric sans with a tall x-height; elegant thin " +
                "weights suit minimal clock layouts.",
        ),
        DownloadableFont(
            name = "playfair-display",
            displayName = "Playfair Display",
            downloadUrl = "$RAW_BASE/playfairdisplay/PlayfairDisplay%5Bwght%5D.ttf",
            minBytes = 140_000,
            maxBytes = 460_000,
            designNotes = "Variable high-contrast transitional serif; the dressy option — pairs " +
                "with editorial / monochrome themes for clock and date lines.",
        ),
        DownloadableFont(
            name = "dm-sans",
            displayName = "DM Sans",
            downloadUrl = "$RAW_BASE/dmsans/DMSans%5Bopsz,wght%5D.ttf",
            minBytes = 110_000,
            maxBytes = 370_000,
            designNotes = "Variable low-contrast geometric sans with optical sizing; extremely " +
                "legible at label sizes, neutral enough for any theme.",
        ),
        DownloadableFont(
            name = "roboto-condensed",
            displayName = "Roboto Condensed",
            downloadUrl = "$RAW_BASE/robotocondensed/RobotoCondensed%5Bwght%5D.ttf",
            minBytes = 175_000,
            maxBytes = 570_000,
            designNotes = "Variable condensed grotesque; the system-flavoured alternative to " +
                "Bebas for the BOLD_CONDENSED clock when lowercase is needed.",
        ),
        DownloadableFont(
            name = "sacramento",
            displayName = "Sacramento",
            downloadUrl = "$RAW_BASE/sacramento/Sacramento-Regular.ttf",
            minBytes = 38_000,
            maxBytes = 125_000,
            designNotes = "Monoline casual script; accent face for date lines or greeting text — " +
                "too decorative for dense labels.",
        ),
    )

    val bundledByName: Map<String, BundledFont> = bundledFonts.associateBy { it.name }
    val downloadableByName: Map<String, DownloadableFont> = downloadableFonts.associateBy { it.name }

    fun bundledFor(fontId: String): BundledFont? =
        if (fontId.startsWith(BUNDLED_PREFIX)) bundledByName[fontId.removePrefix(BUNDLED_PREFIX)] else null

    fun downloadableFor(fontId: String): DownloadableFont? =
        if (fontId.startsWith(DOWNLOADABLE_PREFIX)) downloadableByName[fontId.removePrefix(DOWNLOADABLE_PREFIX)] else null

    /** True when [fontId] is a syntactically valid id this catalog can resolve. */
    fun isKnown(fontId: String): Boolean =
        fontId == SYSTEM_FONT_ID || bundledFor(fontId) != null || downloadableFor(fontId) != null
}
