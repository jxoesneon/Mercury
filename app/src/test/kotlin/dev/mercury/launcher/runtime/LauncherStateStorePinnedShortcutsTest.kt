package dev.mercury.launcher.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.mercury.launcher.domain.model.PinnedShortcutEntry
import dev.mercury.launcher.domain.model.ProfileType
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Pinned-shortcut persistence: JSON round-trip, keyed upsert, unpin, package pruning. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LauncherStateStorePinnedShortcutsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences(
            LauncherStateStore.PREFS_NAME,
            Context.MODE_PRIVATE,
        ).edit().clear().commit()
    }

    private fun entry(
        id: String = "sc1",
        pkg: String = "com.example.dialer",
        label: String = "Call Mom",
        profile: ProfileType = ProfileType.PERSONAL,
    ) = PinnedShortcutEntry(shortcutId = id, packageName = pkg, label = label, profileType = profile)

    @Test
    fun `pinned shortcuts are empty by default`() {
        LauncherStateStore(context).pinnedShortcuts.value.shouldBeEmpty()
    }

    @Test
    fun `pins persist across store instances`() {
        LauncherStateStore(context).addPinnedShortcut(entry())
        LauncherStateStore(context).pinnedShortcuts.value.shouldContainExactly(entry())
    }

    @Test
    fun `re-pinning the same shortcut updates in place instead of duplicating`() {
        val store = LauncherStateStore(context)
        store.addPinnedShortcut(entry(label = "Old"))
        store.addPinnedShortcut(entry(label = "New"))
        store.pinnedShortcuts.value.shouldContainExactly(entry(label = "New"))
    }

    @Test
    fun `same shortcut id in different profiles coexist`() {
        val store = LauncherStateStore(context)
        store.addPinnedShortcut(entry(profile = ProfileType.PERSONAL))
        store.addPinnedShortcut(entry(profile = ProfileType.WORK))
        store.pinnedShortcuts.value.size shouldBe 2
    }

    @Test
    fun `removePinnedShortcut drops the pin`() {
        val store = LauncherStateStore(context)
        store.addPinnedShortcut(entry())
        store.addPinnedShortcut(entry(id = "sc2", pkg = "com.example.other"))
        store.removePinnedShortcut("com.example.dialer", "sc1")
        store.pinnedShortcuts.value.shouldContainExactly(entry(id = "sc2", pkg = "com.example.other"))
    }

    @Test
    fun `removePinnedShortcutsForPackage prunes all pins of the package`() {
        val store = LauncherStateStore(context)
        store.addPinnedShortcut(entry(id = "a"))
        store.addPinnedShortcut(entry(id = "b"))
        store.addPinnedShortcut(entry(id = "c", pkg = "com.example.other"))
        store.removePinnedShortcutsForPackage("com.example.dialer")
        store.pinnedShortcuts.value.shouldContainExactly(entry(id = "c", pkg = "com.example.other"))
    }

    @Test
    fun `corrupt persisted value fails closed to empty`() {
        context.getSharedPreferences(LauncherStateStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("pinned_shortcuts", "{not-json").commit()
        LauncherStateStore(context).pinnedShortcuts.value.shouldBeEmpty()
    }

    @Test
    fun `unknown profile type falls back to personal`() {
        context.getSharedPreferences(LauncherStateStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(
                "pinned_shortcuts",
                """[{"shortcutId":"x","packageName":"com.x","label":"L","profileType":"GONE"}]""",
            ).commit()
        LauncherStateStore(context).pinnedShortcuts.value.shouldContainExactly(
            entry(id = "x", pkg = "com.x", label = "L", profile = ProfileType.PERSONAL),
        )
    }

    @Test
    fun `snapshotPreferences defaults to phone portrait posture`() {
        LauncherStateStore(context).snapshotPreferences().activePosture shouldBe
            dev.mercury.launcher.domain.model.DisplayPosture.PHONE_PORTRAIT
    }

    @Test
    fun `snapshotPreferences reflects the fed current posture`() {
        val store = LauncherStateStore(context)
        store.setCurrentPosture(dev.mercury.launcher.domain.model.DisplayPosture.FOLDABLE_INNER)
        store.snapshotPreferences().activePosture shouldBe
            dev.mercury.launcher.domain.model.DisplayPosture.FOLDABLE_INNER
    }
}
