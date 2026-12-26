package dev.mercury.launcher.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.mercury.launcher.core.backup.BackupProfile
import dev.mercury.launcher.domain.model.DisplayPosture
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * @MER-PROF-01 regression: foldable posture switching must actually re-resolve
 * the layout — previously each profile carried a 1-entry postureLayouts map so
 * currentLayout() could never switch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProfilePostureSwitchingTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences(
            LauncherStateStore.PREFS_NAME,
            Context.MODE_PRIVATE,
        ).edit().clear().commit()
    }

    private fun controllerWithProfile(): Pair<LauncherStateStore, ProfileStateController> {
        val store = LauncherStateStore(context)
        store.setProfiles(
            listOf(
                BackupProfile(
                    id = "main",
                    name = "Main",
                    posture = DisplayPosture.PHONE_PORTRAIT,
                    favoriteKeys = listOf("a", "b"),
                ),
            ),
        )
        store.setActiveProfileId("main")
        val controller = ProfileStateController(context, store)
        controller.refresh()
        return store to controller
    }

    @Test
    fun `posture switch changes the resolved layout posture`() {
        val (_, controller) = controllerWithProfile()
        controller.layout.value.shouldNotBeNull()
        controller.layout.value!!.posture shouldBe DisplayPosture.PHONE_PORTRAIT

        controller.updatePosture(DisplayPosture.FOLDABLE_INNER)
        controller.layout.value.shouldNotBeNull()
        controller.layout.value!!.posture shouldBe DisplayPosture.FOLDABLE_INNER
    }

    @Test
    fun `posture switch adjusts column count per posture`() {
        val (_, controller) = controllerWithProfile()
        controller.layout.value!!.columnCount shouldBe 1
        controller.updatePosture(DisplayPosture.FOLDABLE_INNER)
        controller.layout.value!!.columnCount shouldBe 2
        controller.updatePosture(DisplayPosture.FOLDABLE_COVER)
        controller.layout.value!!.columnCount shouldBe 1
    }

    @Test
    fun `favorites survive posture switches`() {
        val (_, controller) = controllerWithProfile()
        controller.updatePosture(DisplayPosture.FOLDABLE_INNER)
        controller.layout.value!!.favoriteKeys shouldBe listOf("a", "b")
    }

    @Test
    fun `cover display mapping resolves through the two-arg update`() {
        val (_, controller) = controllerWithProfile()
        controller.updatePosture(DisplayPosture.FOLDABLE_INNER, onCoverDisplay = true)
        controller.posture.value shouldBe DisplayPosture.FOLDABLE_COVER
        controller.layout.value!!.posture shouldBe DisplayPosture.FOLDABLE_COVER
    }

    @Test
    fun `refreshProfileStates rebuilds engine and keeps posture`() {
        val (_, controller) = controllerWithProfile()
        controller.updatePosture(DisplayPosture.FOLDABLE_INNER)
        controller.refreshProfileStates()
        // The engine rebuilds against the CURRENT posture, not a static one.
        controller.layout.value!!.posture shouldBe DisplayPosture.FOLDABLE_INNER
    }
}
