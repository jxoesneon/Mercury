package dev.mercury.launcher.runtime

import dev.mercury.launcher.domain.model.DisplayPosture
import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * @MER-PROF-02: device-state -> posture mapping used by MainActivity's
 * WindowInfoTracker collector. The cover display must win over the generic
 * desktop/non-default-display mapping.
 */
class ProfilePostureMappingTest {

    @Test
    fun `plain phone resolves to portrait`() {
        ProfileStateController.resolveDevicePosture(
            hasHinge = false,
            deskMode = false,
            nonDefaultDisplay = false,
            onCoverDisplay = false,
        ) shouldBe DisplayPosture.PHONE_PORTRAIT
    }

    @Test
    fun `desk mode and non-default display resolve to desktop`() {
        ProfileStateController.resolveDevicePosture(
            hasHinge = false,
            deskMode = true,
            nonDefaultDisplay = false,
            onCoverDisplay = false,
        ) shouldBe DisplayPosture.DESKTOP_CONNECTED
        ProfileStateController.resolveDevicePosture(
            hasHinge = true,
            deskMode = false,
            nonDefaultDisplay = true,
            onCoverDisplay = false,
        ) shouldBe DisplayPosture.DESKTOP_CONNECTED
    }

    @Test
    fun `hinge without cover resolves to inner`() {
        ProfileStateController.resolveDevicePosture(
            hasHinge = true,
            deskMode = false,
            nonDefaultDisplay = false,
            onCoverDisplay = false,
        ) shouldBe DisplayPosture.FOLDABLE_INNER
    }

    @Test
    fun `cover display wins over desktop signals`() {
        // updatePosture(posture, onCoverDisplay=true) then maps INNER -> COVER.
        ProfileStateController.resolveDevicePosture(
            hasHinge = true,
            deskMode = true,
            nonDefaultDisplay = true,
            onCoverDisplay = true,
        ) shouldBe DisplayPosture.FOLDABLE_INNER
    }
}
