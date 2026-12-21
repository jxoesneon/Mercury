package dev.mercury.launcher.pluginsdk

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

    fun validate(manifest: PluginManifest): ManifestValidationResult {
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
        }
        return if (errors.isEmpty()) ManifestValidationResult.Valid else ManifestValidationResult.Invalid(errors)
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
