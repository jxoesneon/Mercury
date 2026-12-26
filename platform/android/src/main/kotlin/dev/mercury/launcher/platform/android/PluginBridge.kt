package dev.mercury.launcher.platform.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.os.Build
import android.os.Bundle
import dev.mercury.launcher.pluginsdk.PluginBridgeContract
import dev.mercury.launcher.pluginsdk.PluginCalendarAgendaItem
import dev.mercury.launcher.pluginsdk.PluginCapability
import dev.mercury.launcher.pluginsdk.PluginManifest
import dev.mercury.launcher.pluginsdk.ManifestValidationResult.Invalid
import dev.mercury.launcher.pluginsdk.ManifestValidationResult.Valid
import dev.mercury.launcher.pluginsdk.PluginManifestValidator
import dev.mercury.launcher.pluginsdk.PluginSearchHit
import dev.mercury.launcher.pluginsdk.WeatherSnapshot
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * A plugin provider that passed manifest validation, resolved to concrete
 * package/provider/cert facts the host needs for enablement and calls.
 */
data class DiscoveredPlugin(
    val packageName: String,
    val providerAuthority: String,
    val pluginId: String,
    val displayName: String,
    val versionName: String,
    val capabilities: Set<PluginCapability>,
    val requiresNetwork: Boolean,
    /** Lowercase hex SHA-256 of the package's APK signing certificate. */
    val certSha256: String,
)

/**
 * Discovery result for one exported plugin provider. [Rejected] entries carry
 * the validator's errors so settings can show why a plugin cannot be enabled.
 */
sealed interface PluginDiscoveryEntry {
    data class Valid(val plugin: DiscoveredPlugin) : PluginDiscoveryEntry

    data class Rejected(
        val packageName: String,
        val providerAuthority: String,
        val errors: List<String>,
    ) : PluginDiscoveryEntry
}

/** Parses the raw manifest JSON into a [PluginManifest]; null when malformed. */
object PluginManifestParser {

    fun parse(rawJson: String): PluginManifest? = runCatching {
        val obj = JSONObject(rawJson)
        val capabilities = obj.getJSONArray("capabilities").let { arr ->
            (0 until arr.length()).map { index ->
                PluginCapability.valueOf(arr.getString(index))
            }
        }
        PluginManifest(
            sdkVersion = obj.getInt("sdkVersion"),
            pluginId = obj.getString("pluginId"),
            displayName = obj.getString("displayName"),
            versionName = obj.getString("versionName"),
            capabilities = capabilities.toSet(),
            requiresNetwork = obj.getBoolean("requiresNetwork"),
            minMercuryVersion = obj.optString("minMercuryVersion")
                .takeIf { it.isNotBlank() },
        )
    }.getOrNull()
}

/**
 * Finds plugin ContentProviders via `queryIntentContentProviders`, reads each
 * provider's [PluginBridgeContract.MANIFEST_META_DATA] resource, parses and
 * validates the manifest, and resolves the signing certificate for pinning.
 * Purely local binder calls; performs no network I/O.
 */
object PluginDiscovery {

    fun discover(
        context: Context,
        hostVersion: String = PluginBridgeContract.HOST_VERSION,
    ): List<PluginDiscoveryEntry> {
        val pm = context.packageManager
        val intent = Intent(PluginBridgeContract.PROVIDER_INTENT_ACTION)
        val providers = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentContentProviders(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentContentProviders(intent, PackageManager.GET_META_DATA)
        }.orEmpty()
        return providers
            .mapNotNull { resolve -> resolve.providerInfo }
            .mapNotNull { provider -> entryFor(context, provider, hostVersion) }
    }

    private fun entryFor(
        context: Context,
        provider: ProviderInfo,
        hostVersion: String,
    ): PluginDiscoveryEntry? {
        val authority = provider.authority?.takeIf { it.isNotBlank() } ?: return null
        val packageName = provider.packageName?.takeIf { it.isNotBlank() } ?: return null

        val rawJson = readManifestRaw(context, provider)
            ?: return PluginDiscoveryEntry.Rejected(
                packageName,
                authority,
                listOf("missing or unreadable manifest resource"),
            )
        val manifest = PluginManifestParser.parse(rawJson)
            ?: return PluginDiscoveryEntry.Rejected(
                packageName,
                authority,
                listOf("manifest is not valid JSON"),
            )
        return when (val result = PluginManifestValidator.validate(manifest, hostVersion)) {
            is Valid -> {
                val cert = signingCertSha256(context, packageName)
                    ?: return PluginDiscoveryEntry.Rejected(
                        packageName,
                        authority,
                        listOf("signing certificate unavailable"),
                    )
                PluginDiscoveryEntry.Valid(
                    DiscoveredPlugin(
                        packageName = packageName,
                        providerAuthority = authority,
                        pluginId = manifest.pluginId,
                        displayName = manifest.displayName,
                        versionName = manifest.versionName,
                        capabilities = manifest.capabilities,
                        requiresNetwork = manifest.requiresNetwork,
                        certSha256 = cert,
                    ),
                )
            }
            is Invalid -> PluginDiscoveryEntry.Rejected(
                packageName,
                authority,
                result.errors,
            )
        }
    }

    private fun readManifestRaw(context: Context, provider: ProviderInfo): String? {
        val meta = provider.metaData ?: return null
        val key = PluginBridgeContract.MANIFEST_META_DATA
        if (!meta.containsKey(key)) return null
        // Manifest meta-data may be a raw-resource reference (int) or an
        // inline JSON string; probe the int form first.
        val rawResId = runCatching { meta.getInt(key) }.getOrDefault(0)
        if (rawResId != 0) {
            return runCatching {
                context.packageManager
                    .getResourcesForApplication(provider.packageName)
                    .openRawResource(rawResId)
                    .bufferedReader()
                    .use { it.readText() }
            }.getOrNull()
        }
        return runCatching { meta.getString(key) }.getOrNull()
    }

    /** Lowercase hex SHA-256 of the package's first APK signing certificate. */
    private fun signingCertSha256(context: Context, packageName: String): String? =
        runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(
                        PackageManager.GET_SIGNING_CERTIFICATES.toLong(),
                    ),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
            val signer = info.signingInfo?.apkContentsSigners?.firstOrNull()
                ?: return@runCatching null
            MessageDigest.getInstance("SHA-256")
                .digest(signer.toByteArray())
                .joinToString("") { byte -> "%02x".format(byte) }
        }.getOrNull()
}

/**
 * Decodes [Bundle] responses from `ContentResolver.call` into plugin-sdk
 * types. Every decoder is fail-closed: malformed bundles yield null/empty.
 */
object PluginBundleCodec {

    fun decodeWeather(bundle: Bundle?): WeatherSnapshot? {
        bundle ?: return null
        return runCatching {
            val temperature = bundle.getDouble(PluginBridgeContract.RESULT_TEMPERATURE_CELSIUS, Double.NaN)
            if (temperature.isNaN()) return@runCatching null
            WeatherSnapshot(
                temperatureCelsius = temperature,
                conditionSummary = bundle.getString(PluginBridgeContract.RESULT_CONDITION).orEmpty(),
                locationLabel = bundle.getString(PluginBridgeContract.RESULT_LOCATION).orEmpty(),
            )
        }.getOrNull()
    }

    fun decodeSearchHits(bundle: Bundle?): List<PluginSearchHit> {
        bundle ?: return emptyList()
        return runCatching {
            parcelableBundles(bundle, PluginBridgeContract.RESULT_HITS)
                .mapNotNull { hit ->
                    runCatching {
                        val id = hit.getString(PluginBridgeContract.HIT_ID)?.takeIf { it.isNotBlank() }
                            ?: return@runCatching null
                        PluginSearchHit(
                            id = id,
                            title = hit.getString(PluginBridgeContract.HIT_TITLE).orEmpty(),
                            subtitle = hit.getString(PluginBridgeContract.HIT_SUBTITLE).orEmpty(),
                            deepLinkUri = hit.getString(PluginBridgeContract.HIT_DEEP_LINK).orEmpty(),
                        )
                    }.getOrNull()
                }
                .take(PluginBridgeContract.MAX_HITS_PER_PLUGIN)
        }.getOrDefault(emptyList())
    }

    fun decodeCalendarItems(bundle: Bundle?): List<PluginCalendarAgendaItem> {
        bundle ?: return emptyList()
        return runCatching {
            parcelableBundles(bundle, PluginBridgeContract.RESULT_ITEMS)
                .mapNotNull { item ->
                    runCatching {
                        val title = item.getString(PluginBridgeContract.ITEM_TITLE)
                            ?.takeIf { it.isNotBlank() } ?: return@runCatching null
                        PluginCalendarAgendaItem(
                            title = title,
                            startEpochMs = item.getLong(PluginBridgeContract.ITEM_START_EPOCH_MS),
                            endEpochMs = item.getLong(PluginBridgeContract.ITEM_END_EPOCH_MS),
                        )
                    }.getOrNull()
                }
                .take(PluginBridgeContract.MAX_CALENDAR_ITEMS)
        }.getOrDefault(emptyList())
    }

    @Suppress("DEPRECATION")
    private fun parcelableBundles(bundle: Bundle, key: String): List<Bundle> =
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                bundle.getParcelableArrayList(key, Bundle::class.java).orEmpty()
            } else {
                bundle.getParcelableArrayList<Bundle>(key).orEmpty()
            }
        }.getOrDefault(emptyList())
}

/**
 * Thin `ContentResolver.call` wrapper: off-main dispatcher, hard timeout, and
 * per-plugin failure isolation — any throw or timeout yields null.
 */
object PluginProviderCaller {

    /** Hard timeout wrapper; internal so tests can exercise it without a provider. */
    internal suspend fun <T> withPluginCallTimeout(
        timeoutMs: Long,
        block: suspend () -> T,
    ): T? {
        // Binder calls ignore coroutine cancellation, so the work runs in a
        // detached scope: on timeout the caller moves on without joining it.
        val call = callScope.async { block() }
        return try {
            withTimeoutOrNull(timeoutMs) { call.await() }
        } finally {
            call.cancel()
        }
    }

    private val callScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(8))

    suspend fun call(
        context: Context,
        authority: String,
        method: String,
        extras: Bundle,
        timeoutMs: Long = PluginBridgeContract.PLUGIN_CALL_TIMEOUT_MS,
    ): Bundle? = withPluginCallTimeout(timeoutMs) {
        runCatching { context.contentResolver.call(authority, method, null, extras) }.getOrNull()
    }
}
