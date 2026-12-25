package dev.mercury.launcher.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.mercury.launcher.core.backup.BackupProfile
import dev.mercury.launcher.domain.model.DisplayPosture
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * @MER-PROF-01 regression: while a context-profile layout is active the home
 * screen renders that profile's `favoriteKeys`, so favorite edits must route
 * through [ProfileStateController.updateFavorites] — writing the global
 * favorites list would appear to do nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProfileFavoritesRoutingTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun favoriteEditsRouteToActiveProfileWhenLayoutIsActive() {
        val store = LauncherStateStore(context)
        val controller = ProfileStateController(context, store)
        store.setFavorites(listOf("global#P"))
        store.setProfiles(
            listOf(
                BackupProfile(
                    id = "work",
                    name = "Work",
                    posture = DisplayPosture.PHONE_PORTRAIT,
                    favoriteKeys = listOf("w1", "w2"),
                ),
            ),
        )
        store.setActiveProfileId("work")
        controller.refresh()

        controller.layout.value.shouldNotBeNull()

        controller.updateFavorites { it + "w3" }
        store.profiles.value.single().favoriteKeys shouldContainExactly listOf("w1", "w2", "w3")
        // The global favorites list must remain untouched.
        store.favorites.value shouldContainExactly listOf("global#P")

        controller.updateFavorites { listOf("w9") }
        store.profiles.value.single().favoriteKeys shouldContainExactly listOf("w9")
        store.favorites.value shouldContainExactly listOf("global#P")
    }

    @Test
    fun favoriteEditsGoToGlobalStoreWhenNoLayoutIsActive() {
        val store = LauncherStateStore(context)
        val controller = ProfileStateController(context, store)
        controller.refresh()
        controller.layout.value shouldBe null

        controller.updateFavorites { it + "g1" }
        store.favorites.value shouldContainExactly listOf("g1")
        store.profiles.value.shouldBeEmpty()
    }
}
