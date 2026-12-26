package dev.mercury.launcher.pluginsdk

import java.math.BigInteger

enum class PluginCapability {
    WEATHER_PROVIDER,
    SEARCH_PROVIDER,
    CALENDAR_PROVIDER,
    WIDGET_CARD,
    CONTEXT_TRIGGER,
}

data class PluginManifest(
    val sdkVersion: Int,
    val pluginId: String,
    val displayName: String,
    val versionName: String,
    val capabilities: Set<PluginCapability>,
    val requiresNetwork: Boolean,
    val minMercuryVersion: String? = null,
)

sealed interface ManifestValidationResult {
    data object Valid : ManifestValidationResult
    data class Invalid(val errors: List<String>) : ManifestValidationResult
}

object PluginManifestValidator {
    private val pluginIdRegex = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")
    private val semverRegex = Regex("^\\d+\\.\\d+\\.\\d+$")

    fun validate(
        manifest: PluginManifest,
        hostVersion: String = PluginBridgeContract.HOST_VERSION,
    ): ManifestValidationResult {
        val errors = mutableListOf<String>()
        if (manifest.sdkVersion != 1) {
            errors += "sdkVersion must be 1"
        }
        if (!pluginIdRegex.matches(manifest.pluginId)) {
            errors += "pluginId must be valid reverse-DNS lowercase identifier"
        }
        if (manifest.displayName.isBlank() || manifest.displayName.length > 64) {
            errors += "displayName must be 1..64 non-blank characters"
        }
        if (manifest.versionName.isBlank()) {
            errors += "versionName must not be blank"
        }
        if (manifest.capabilities.isEmpty()) {
            errors += "capabilities must contain at least one capability"
        }
        val minVer = manifest.minMercuryVersion
        if (minVer != null && !semverRegex.matches(minVer)) {
            errors += "minMercuryVersion must match major.minor.patch"
        } else if (minVer != null) {
            if (!semverRegex.matches(hostVersion)) {
                errors += "hostVersion must match major.minor.patch"
            } else if (compareSemanticVersions(minVer, hostVersion) > 0) {
                errors += "minMercuryVersion $minVer exceeds host version $hostVersion"
            }
        }
        return if (errors.isEmpty()) ManifestValidationResult.Valid else ManifestValidationResult.Invalid(errors)
    }

    /** Lexicographic-by-number semver comparison for strict major.minor.patch values. */
    private fun compareSemanticVersions(left: String, right: String): Int {
        val l = left.split('.').map(::BigInteger)
        val r = right.split('.').map(::BigInteger)
        for (index in 0..2) {
            val cmp = l[index].compareTo(r[index])
            if (cmp != 0) return cmp
        }
        return 0
    }
}

data class WeatherSnapshot(
    val temperatureCelsius: Double,
    val conditionSummary: String,
    val locationLabel: String,
)

data class PluginSearchHit(
    val id: String,
    val title: String,
    val subtitle: String,
    val deepLinkUri: String,
)

data class PluginCalendarAgendaItem(
    val title: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
)

/** Kind hint for plugin-supplied searchable content; hosts map it onto search document kinds. */
enum class PluginDocumentKind {
    SHORTCUT,
    CONTACT,
    CALENDAR_EVENT,
    LOCAL_FILE,
    PLUGIN_ITEM,
}

/**
 * Searchable content a plugin contributes to universal search. The host maps
 * fields onto its internal search document type (plugin-sdk cannot depend on
 * core:search), namespacing [id] by pluginId.
 */
data class PluginContentDocument(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val kind: PluginDocumentKind = PluginDocumentKind.PLUGIN_ITEM,
    val deepLinkUri: String = "",
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(title.isNotBlank()) { "title must not be blank" }
    }
}

interface MercuryPlugin {
    val manifest: PluginManifest
}

interface WeatherProvider : MercuryPlugin {
    fun currentWeather(): WeatherSnapshot?
}

interface SearchProvider : MercuryPlugin {
    fun query(input: String): List<PluginSearchHit>
}

interface CalendarProvider : MercuryPlugin {
    fun upcomingEvents(nowEpochMs: Long, limit: Int): List<PluginCalendarAgendaItem>
}

class PluginRegistry {
    private val registered = LinkedHashMap<String, MercuryPlugin>()

    fun register(plugin: MercuryPlugin): ManifestValidationResult {
        val result = PluginManifestValidator.validate(plugin.manifest)
        if (result is ManifestValidationResult.Valid) {
            registered[plugin.manifest.pluginId] = plugin
        }
        return result
    }

    fun unregister(pluginId: String): Boolean = registered.remove(pluginId) != null

    fun pluginsWithCapability(capability: PluginCapability): List<MercuryPlugin> =
        registered.values.filter { capability in it.manifest.capabilities }
}
