package dev.mercury.launcher.runtime

import android.content.Context
import android.os.Bundle
import dev.mercury.launcher.platform.android.DiscoveredPlugin
import dev.mercury.launcher.platform.android.PluginBundleCodec
import dev.mercury.launcher.platform.android.PluginDiscovery
import dev.mercury.launcher.platform.android.PluginDiscoveryEntry
import dev.mercury.launcher.platform.android.PluginProviderCaller
import dev.mercury.launcher.pluginsdk.PluginBridgeContract
import dev.mercury.launcher.pluginsdk.PluginCalendarAgendaItem
import dev.mercury.launcher.pluginsdk.PluginCapability
import dev.mercury.launcher.pluginsdk.PluginEnablementPolicy
import dev.mercury.launcher.pluginsdk.PluginSearchHit
import dev.mercury.launcher.pluginsdk.WeatherSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One search hit plus the plugin that produced it, for namespacing/launch. */
data class PluginSearchOutcome(
    val plugin: DiscoveredPlugin,
    val hit: PluginSearchHit,
)

/**
 * Owns plugin discovery, enablement, and provider calls for the app process.
 *
 * Every plugin is OFF until the user enables it in Settings; enabling pins the
 * signing-certificate SHA-256 in [LauncherStateStore] and a certificate change
 * disables the plugin again ([PluginEnablementPolicy]). All provider calls go
 * through [PluginProviderCaller] — off-main, 1.5 s timeout, per-plugin failure
 * isolation.
 */
class PluginController(
    private val context: Context,
    private val store: LauncherStateStore,
    private val scope: CoroutineScope,
) {

    private val _entries = MutableStateFlow<List<PluginDiscoveryEntry>>(emptyList())

    /** All discovered providers (valid + rejected) for the Settings list. */
    val entries: StateFlow<List<PluginDiscoveryEntry>> = _entries

    private val _weather = MutableStateFlow<WeatherSnapshot?>(null)

    /** Latest weather snapshot from the first enabled weather plugin. */
    val weather: StateFlow<WeatherSnapshot?> = _weather

    private val _agenda = MutableStateFlow<List<PluginCalendarAgendaItem>>(emptyList())

    /** Upcoming calendar items reported by enabled calendar plugins. */
    val agenda: StateFlow<List<PluginCalendarAgendaItem>> = _agenda

    @Volatile
    private var activePlugins: List<DiscoveredPlugin> = emptyList()

    /**
     * Latest-call-wins refresh serialization: overlapping [refresh] invocations
     * cancel the in-flight job, so a slow provider fetch started before a
     * plugin disable can never overwrite state after the disable lands.
     */
    @Volatile
    private var refreshJob: Job? = null

    /** Re-discovers providers, prunes stale cert pins, and refreshes data. */
    fun refresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            withContext(Dispatchers.IO) { discoverAndPrunePins() }
            val weather = fetchWeather()
            val agenda = fetchAgenda()
            // Publish only when this refresh is still the latest — a superseded
            // job that raced past cancellation must not resurrect stale data.
            ensureActive()
            _weather.value = weather
            _agenda.value = agenda
        }
    }

    /** Enable (pin cert) or disable (unpin) a valid plugin. */
    fun setEnabled(plugin: DiscoveredPlugin, enabled: Boolean) {
        val pins = store.enabledPluginPins.value.toMutableMap()
        if (enabled) pins[plugin.pluginId] = plugin.certSha256 else pins.remove(plugin.pluginId)
        store.setEnabledPluginPins(pins)
        refresh()
    }

    private suspend fun discoverAndPrunePins() {
        // A failed scan must not be mistaken for "all plugins uninstalled".
        val discovered = runCatching { PluginDiscovery.discover(context) }.getOrNull() ?: return
        _entries.value = discovered

        val valid = discovered
            .filterIsInstance<PluginDiscoveryEntry.Valid>()
            .map { it.plugin }
        val pins = store.enabledPluginPins.value

        // Drop pins for plugins that vanished or whose certificate no longer
        // matches — either way the plugin must stay off until re-enabled.
        val staleKeys = pins.keys.filter { pluginId ->
            valid.none { it.pluginId == pluginId && PluginEnablementPolicy.isActive(pins[pluginId], it.certSha256) }
        }
        if (staleKeys.isNotEmpty()) {
            store.setEnabledPluginPins(pins - staleKeys.toSet())
        }
        activePlugins = valid.filter { plugin ->
            PluginEnablementPolicy.isActive(pins[plugin.pluginId], plugin.certSha256)
        }
    }

    /** Search hits from every enabled SEARCH_PROVIDER plugin (<=10 each). */
    suspend fun search(query: String): List<PluginSearchOutcome> {
        if (query.isBlank()) return emptyList()
        return activePlugins
            .filter { PluginCapability.SEARCH_PROVIDER in it.capabilities }
            .mapNotNull { plugin ->
                val extras = Bundle().apply {
                    putString(PluginBridgeContract.EXTRA_QUERY, query)
                    putInt(PluginBridgeContract.EXTRA_LIMIT, PluginBridgeContract.MAX_HITS_PER_PLUGIN)
                }
                val bundle = PluginProviderCaller.call(
                    context,
                    plugin.providerAuthority,
                    PluginBridgeContract.METHOD_SEARCH,
                    extras,
                ) ?: return@mapNotNull null
                PluginBundleCodec.decodeSearchHits(bundle)
                    .take(PluginBridgeContract.MAX_HITS_PER_PLUGIN)
                    .map { hit -> PluginSearchOutcome(plugin, hit) }
            }
            .flatten()
    }

    private suspend fun fetchWeather(): WeatherSnapshot? =
        activePlugins
            .firstOrNull { PluginCapability.WEATHER_PROVIDER in it.capabilities }
            ?.let { plugin ->
                val bundle = PluginProviderCaller.call(
                    context,
                    plugin.providerAuthority,
                    PluginBridgeContract.METHOD_WEATHER,
                    Bundle(),
                )
                PluginBundleCodec.decodeWeather(bundle)
            }

    private suspend fun fetchAgenda(): List<PluginCalendarAgendaItem> {
        val now = System.currentTimeMillis()
        return activePlugins
            .filter { PluginCapability.CALENDAR_PROVIDER in it.capabilities }
            .flatMap { plugin ->
                val extras = Bundle().apply {
                    putLong(PluginBridgeContract.EXTRA_NOW_EPOCH_MS, now)
                    putInt(PluginBridgeContract.EXTRA_LIMIT, PluginBridgeContract.MAX_CALENDAR_ITEMS)
                }
                val bundle = PluginProviderCaller.call(
                    context,
                    plugin.providerAuthority,
                    PluginBridgeContract.METHOD_CALENDAR,
                    extras,
                )
                PluginBundleCodec.decodeCalendarItems(bundle)
            }
            .sortedBy { it.startEpochMs }
    }
}
