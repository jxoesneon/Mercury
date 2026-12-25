package dev.mercury.launcher.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * @MER-PLG-01: plugin enablement pins (pluginId -> cert SHA-256) persist in
 * [LauncherStateStore] and start empty — plugins are off until enabled.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LauncherStateStorePluginPinsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences(
            LauncherStateStore.PREFS_NAME,
            Context.MODE_PRIVATE,
        ).edit().clear().commit()
    }

    @Test
    fun `plugin pins are empty by default`() {
        LauncherStateStore(context).enabledPluginPins.value.shouldBeEmpty()
    }

    @Test
    fun `plugin pins persist across store instances`() {
        LauncherStateStore(context)
            .setEnabledPluginPins(mapOf("com.example.weather" to "aabbcc"))
        LauncherStateStore(context)
            .enabledPluginPins.value
            .shouldContainExactly(mapOf("com.example.weather" to "aabbcc"))

        // Disabling removes the pin entirely.
        LauncherStateStore(context).setEnabledPluginPins(emptyMap())
        LauncherStateStore(context).enabledPluginPins.value.shouldBeEmpty()
    }

    @Test
    fun `blank plugin ids are filtered out`() {
        LauncherStateStore(context)
            .setEnabledPluginPins(mapOf("" to "aa", "com.ok" to "bb"))
        LauncherStateStore(context).enabledPluginPins.value shouldBe
            mapOf("com.ok" to "bb")
    }
}
