package dev.mercury.launcher.platform.android

import android.content.ComponentName
import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import dev.mercury.launcher.pluginsdk.PluginBridgeContract
import dev.mercury.launcher.pluginsdk.PluginCapability
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * @MER-PLG-01 bridge tests: manifest parsing, bundle decoding, call timeout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PluginBridgeTest {

    // region manifest parser

    @Test
    fun `valid manifest parses`() {
        val json = """
            {
              "sdkVersion": 1,
              "pluginId": "com.example.weather",
              "displayName": "Weather",
              "versionName": "1.0.0",
              "capabilities": ["WEATHER_PROVIDER", "SEARCH_PROVIDER"],
              "requiresNetwork": true,
              "minMercuryVersion": "1.0.0"
            }
        """.trimIndent()
        val manifest = PluginManifestParser.parse(json)
        manifest.shouldNotBeNull()
        manifest.pluginId shouldBe "com.example.weather"
        manifest.capabilities shouldBe setOf(
            PluginCapability.WEATHER_PROVIDER,
            PluginCapability.SEARCH_PROVIDER,
        )
        manifest.requiresNetwork shouldBe true
    }

    @Test
    fun `malformed manifest rejected`() {
        PluginManifestParser.parse("not json").shouldBeNull()
        PluginManifestParser.parse("{}").shouldBeNull()
        PluginManifestParser.parse(
            """{"sdkVersion":1,"pluginId":"x","displayName":"x","versionName":"1.0.0","capabilities":["NOPE"],"requiresNetwork":false}""",
        ).shouldBeNull()
    }

    // endregion

    // region bundle codec

    @Test
    fun `weather bundle decodes`() {
        val bundle = Bundle().apply {
            putDouble(PluginBridgeContract.RESULT_TEMPERATURE_CELSIUS, 21.5)
            putString(PluginBridgeContract.RESULT_CONDITION, "Clear")
            putString(PluginBridgeContract.RESULT_LOCATION, "Berlin")
        }
        val weather = PluginBundleCodec.decodeWeather(bundle)
        weather.shouldNotBeNull()
        weather.temperatureCelsius shouldBe 21.5
        weather.conditionSummary shouldBe "Clear"
        PluginBundleCodec.decodeWeather(null).shouldBeNull()
        PluginBundleCodec.decodeWeather(Bundle()).shouldBeNull()
    }

    @Test
    fun `search hits decode and cap at ten`() {
        val hits = Bundle().apply {
            putParcelableArrayList(
                PluginBridgeContract.RESULT_HITS,
                ArrayList<Bundle>().apply {
                    repeat(12) { i ->
                        add(
                            Bundle().apply {
                                putString(PluginBridgeContract.HIT_ID, "h$i")
                                putString(PluginBridgeContract.HIT_TITLE, "Hit $i")
                                putString(PluginBridgeContract.HIT_SUBTITLE, "sub")
                                putString(PluginBridgeContract.HIT_DEEP_LINK, "https://x/$i")
                            },
                        )
                    }
                },
            )
        }
        val decoded = PluginBundleCodec.decodeSearchHits(hits)
        decoded shouldHaveSize PluginBridgeContract.MAX_HITS_PER_PLUGIN
        decoded.first().id shouldBe "h0"
        PluginBundleCodec.decodeSearchHits(null).shouldBeEmpty()
    }

    @Test
    fun `calendar items decode`() {
        val items = Bundle().apply {
            putParcelableArrayList(
                PluginBridgeContract.RESULT_ITEMS,
                arrayListOf(
                    Bundle().apply {
                        putString(PluginBridgeContract.ITEM_TITLE, "Standup")
                        putLong(PluginBridgeContract.ITEM_START_EPOCH_MS, 1000L)
                        putLong(PluginBridgeContract.ITEM_END_EPOCH_MS, 2000L)
                    },
                ),
            )
        }
        val decoded = PluginBundleCodec.decodeCalendarItems(items)
        decoded shouldHaveSize 1
        decoded.first().title shouldBe "Standup"
        decoded.first().startEpochMs shouldBe 1000L
        PluginBundleCodec.decodeCalendarItems(null).shouldBeEmpty()
    }

    // endregion

    // region discovery

    @Test
    @Config(sdk = [32]) // Robolectric does not shadow the API 33 query overload.
    fun `discovery requests meta-data and reads the plugin manifest`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val component = ComponentName("com.example.plugin", "com.example.plugin.Provider")
        val shadow = shadowOf(context.packageManager)
        shadow.installPackage(PackageInfo().apply { packageName = component.packageName })
        shadow.addOrUpdateProvider(
            ProviderInfo().apply {
                packageName = component.packageName
                name = component.className
                authority = "com.example.plugin.bridge"
                metaData = Bundle().apply {
                    putString(PluginBridgeContract.MANIFEST_META_DATA, "{}")
                }
            },
        )
        shadow.addIntentFilterForProvider(
            component,
            IntentFilter(PluginBridgeContract.PROVIDER_INTENT_ACTION),
        )
        val entry = PluginDiscovery.discover(context).single() as PluginDiscoveryEntry.Rejected
        entry.errors shouldBe listOf("manifest is not valid JSON")
    }

    // endregion

    // region timeout

    @Test
    fun `timeout releases the caller while the binder call is still blocked`() = runBlocking<Unit> {
        val started = System.nanoTime()
        val result = PluginProviderCaller.withPluginCallTimeout(100) {
            Thread.sleep(3_000)
            "unreachable"
        }
        result.shouldBeNull()
        ((System.nanoTime() - started) / 1_000_000 < 1_500) shouldBe true
    }

    @Test
    fun `plugin call returns value within timeout`() = runBlocking<Unit> {
        PluginProviderCaller.withPluginCallTimeout(5_000) { "ok" } shouldBe "ok"
    }

    // endregion
}
