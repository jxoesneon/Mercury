package dev.mercury.launcher.pluginsdk

/**
 * Cross-process bridge contract between Mercury and out-of-process plugins.
 *
 * A plugin is an ordinary Android app that exports a `ContentProvider` with an
 * `<intent-filter>` for [PROVIDER_INTENT_ACTION] and a `<meta-data>` entry named
 * [MANIFEST_META_DATA] pointing at a raw JSON resource that validates against
 * `mercury-plugin-manifest-v1.schema.json`.
 *
 * Discovery: the host queries `PackageManager.queryIntentContentProviders` for
 * [PROVIDER_INTENT_ACTION], reads the manifest resource, and validates it with
 * [PluginManifestValidator]. Invalid manifests are shown but can never be
 * enabled.
 *
 * Enablement: every plugin is OFF by default. Enabling pins the plugin's
 * signing-certificate SHA-256; if the certificate changes the pin no longer
 * matches and the plugin is disabled again ([PluginEnablementPolicy]).
 *
 * Calls: the host calls `ContentResolver.call(authority, method, null, extras)`
 * off the main thread with a [PLUGIN_CALL_TIMEOUT_MS] timeout. Methods:
 * [METHOD_WEATHER], [METHOD_SEARCH], [METHOD_CALENDAR]. Bundles carry the
 * extras/keys below; search and calendar return `ArrayList<Bundle>` payloads
 * capped at [MAX_HITS_PER_PLUGIN] / [MAX_CALENDAR_ITEMS] entries per plugin.
 * Per-plugin failures are isolated: one throwing or timing-out plugin never
 * affects the others.
 *
 * Deep links returned by plugins are opened only via `ACTION_VIEW` and only for
 * `http`, `https`, `geo`, `content`, or the plugin package's own explicit scheme
 * ([isAllowedDeepLink]); `intent:`, `file:`, `javascript:` and everything else
 * is rejected.
 */
object PluginBridgeContract {

    /** Intent-filter action a plugin ContentProvider must declare. */
    const val PROVIDER_INTENT_ACTION = "dev.mercury.launcher.plugin.PROVIDER"

    /** `<meta-data>` name on the provider holding the manifest JSON resource. */
    const val MANIFEST_META_DATA = "dev.mercury.launcher.plugin.MANIFEST"

    const val METHOD_WEATHER = "weather"
    const val METHOD_SEARCH = "search"
    const val METHOD_CALENDAR = "calendar"

    // Request extras.
    const val EXTRA_QUERY = "query"
    const val EXTRA_NOW_EPOCH_MS = "nowEpochMs"
    const val EXTRA_LIMIT = "limit"

    // Weather response keys.
    const val RESULT_TEMPERATURE_CELSIUS = "temperatureCelsius"
    const val RESULT_CONDITION = "condition"
    const val RESULT_LOCATION = "location"

    // Search response keys: RESULT_HITS -> ArrayList<Bundle>.
    const val RESULT_HITS = "hits"
    const val HIT_ID = "id"
    const val HIT_TITLE = "title"
    const val HIT_SUBTITLE = "subtitle"
    const val HIT_DEEP_LINK = "deepLinkUri"

    // Calendar response keys: RESULT_ITEMS -> ArrayList<Bundle>.
    const val RESULT_ITEMS = "items"
    const val ITEM_TITLE = "title"
    const val ITEM_START_EPOCH_MS = "startEpochMs"
    const val ITEM_END_EPOCH_MS = "endEpochMs"

    const val PLUGIN_CALL_TIMEOUT_MS = 1_500L
    const val MAX_HITS_PER_PLUGIN = 10
    const val MAX_CALENDAR_ITEMS = 5

    /**
     * Semantic version of the host bridge contract. Kept in the SDK so hosts
     * and plugins compare `minMercuryVersion` against the same default.
     */
    const val HOST_VERSION = "1.0.0"

    private val ALLOWED_DEEP_LINK_SCHEMES = setOf("http", "https", "geo", "content")
    private val URI_SCHEME_REGEX = Regex("[a-z][a-z0-9+.-]*")

    /**
     * True when [deepLink] may be handed to `ACTION_VIEW` for results coming
     * from a plugin installed as [pluginPackageName]. Allowed: `http`, `https`,
     * `geo`, `content`, or a scheme equal to the plugin's own package name.
     * Everything else — including `intent:`, `file:` and `javascript:` — is
     * rejected. A missing scheme is rejected as well.
     */
    fun isAllowedDeepLink(deepLink: String?, pluginPackageName: String): Boolean {
        if (deepLink.isNullOrBlank()) return false
        val colon = deepLink.indexOf(':')
        if (colon <= 0) return false
        val scheme = deepLink.substring(0, colon).lowercase()
        if (!URI_SCHEME_REGEX.matches(scheme)) return false
        return scheme in ALLOWED_DEEP_LINK_SCHEMES ||
            scheme == pluginPackageName.lowercase()
    }
}

/**
 * Enablement policy for discovered plugins. A plugin is active only while the
 * pinned signing-certificate SHA-256 still matches the certificate the package
 * currently carries; a certificate change (re-signed update) disables it.
 */
object PluginEnablementPolicy {

    /**
     * Active iff a pin exists and equals [currentCertSha256] (case-insensitive
     * hex). A null pin means the plugin was never enabled — disabled by
     * default.
     */
    fun isActive(pinnedCertSha256: String?, currentCertSha256: String?): Boolean =
        pinnedCertSha256 != null &&
            currentCertSha256 != null &&
            pinnedCertSha256.equals(currentCertSha256, ignoreCase = true)
}
