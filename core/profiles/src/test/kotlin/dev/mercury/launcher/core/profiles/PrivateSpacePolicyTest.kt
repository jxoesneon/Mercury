package dev.mercury.launcher.core.profiles

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.ProfileType
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test

class PrivateSpacePolicyTest {

    @Test
    fun `enforces Android 15-16 Private Space locking and hidden entry-point visibility`() {
        val personal = AppEntry(AppKey("com.mail", "Main", ProfileType.PERSONAL), "Mail")
        val privateApp = AppEntry(AppKey("com.vault", "Main", ProfileType.PRIVATE), "Vault")
        val all = listOf(personal, privateApp)

        val lockedHidden = PrivateSpacePolicy.filterApps(
            all,
            PrivateSpaceState(hasPrivateProfile = true, isLocked = true, entryPointHiddenWhenLocked = true),
        )
        lockedHidden.visibleApps shouldContainExactly listOf(personal)
        lockedHidden.showPrivateSpaceEntryPoint.shouldBeFalse()

        val lockedVisible = PrivateSpacePolicy.filterApps(
            all,
            PrivateSpaceState(hasPrivateProfile = true, isLocked = true, entryPointHiddenWhenLocked = false),
        )
        lockedVisible.visibleApps shouldContainExactly listOf(personal)
        lockedVisible.showPrivateSpaceEntryPoint.shouldBeTrue()

        val unlocked = PrivateSpacePolicy.filterApps(
            all,
            PrivateSpaceState(hasPrivateProfile = true, isLocked = false, entryPointHiddenWhenLocked = true),
        )
        unlocked.visibleApps shouldContainExactly all
        unlocked.showPrivateSpaceEntryPoint.shouldBeTrue()

        val noProfile = PrivateSpacePolicy.filterApps(
            listOf(personal),
            PrivateSpaceState(hasPrivateProfile = false, isLocked = false, entryPointHiddenWhenLocked = false),
        )
        noProfile.showPrivateSpaceEntryPoint.shouldBeFalse()
    }
}
