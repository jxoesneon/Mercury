package dev.mercury.launcher.core.index

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.HomeConfiguration
import dev.mercury.launcher.domain.model.PopupFolder
import dev.mercury.launcher.domain.model.PrivateSpacePreference
import dev.mercury.launcher.domain.model.ProfileType
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HomeSessionProjectionTest {

    private fun app(pkg: String, label: String, profile: ProfileType = ProfileType.PERSONAL) =
        AppEntry(AppKey(pkg, "Main", profile), label)

    @Test
    fun `applies config renames and hidden keys, then projects session surface`() {
        val mail = app("com.mail", "Mail")
        val bank = app("com.bank", "Bank")
        val bloat = app("com.bloat", "Bloatware")
        val folder = PopupFolder(
            "f1",
            "Finance",
            listOf(bank.key.toCanonicalId()),
            hideMembersFromAllApps = true,
        )
        val home = HomeConfiguration(
            favoriteKeys = listOf(mail.key.toCanonicalId()),
            folders = listOf(folder),
            hiddenAppKeys = setOf(bloat.key.toCanonicalId()),
            renamedApps = mapOf(mail.key.toCanonicalId() to "Inbox"),
        )

        val session = HomeProjectionEngine.projectSession(
            apps = listOf(mail, bank, bloat),
            home = home,
        )

        session.home.favorites.map { it.effectiveLabel } shouldContainExactly listOf("Inbox")
        session.home.hiddenCount shouldBe 1
        // bank auto-hidden via folder, bloat hidden via config
        session.home.allAppsSections.flatMap { it.apps }.map { it.key } shouldContainExactly
            listOf(mail.key)
        session.waveSurface.scrollbarKeys shouldContainExactly listOf('★', 'I')
        session.privateSpaceHiddenCount shouldBe 0
        session.showPrivateSpaceEntryPoint shouldBe false
    }

    @Test
    fun `locked private space removes PRIVATE apps and gates the entry point`() {
        val personal = app("com.a", "Alpha")
        val priv = app("com.p", "PrivateApp", ProfileType.PRIVATE)
        val home = HomeConfiguration()

        val locked = HomeProjectionEngine.projectSession(
            apps = listOf(personal, priv),
            home = home,
            privateSpace = PrivateSpacePreference(
                hasPrivateProfile = true,
                isLocked = true,
                entryPointHiddenWhenLocked = true,
            ),
        )
        locked.privateSpaceHiddenCount shouldBe 1
        locked.showPrivateSpaceEntryPoint shouldBe false
        locked.home.allAppsSections.flatMap { it.apps }.map { it.key } shouldContainExactly
            listOf(personal.key)

        val lockedVisibleEntry = HomeProjectionEngine.projectSession(
            apps = listOf(priv),
            home = home,
            privateSpace = PrivateSpacePreference(
                hasPrivateProfile = true,
                isLocked = true,
                entryPointHiddenWhenLocked = false,
            ),
        )
        lockedVisibleEntry.showPrivateSpaceEntryPoint shouldBe true
        lockedVisibleEntry.home.allAppsSections shouldBe emptyList()

        val unlocked = HomeProjectionEngine.projectSession(
            apps = listOf(personal, priv),
            home = home,
            privateSpace = PrivateSpacePreference(hasPrivateProfile = true, isLocked = false),
        )
        unlocked.privateSpaceHiddenCount shouldBe 0
        unlocked.showPrivateSpaceEntryPoint shouldBe true
        unlocked.home.allAppsSections.flatMap { it.apps }.map { it.key } shouldContainExactly
            listOf(personal.key, priv.key)
    }

    @Test
    fun `per-posture favorite overrides replace the persisted default order`() {
        val a = app("com.a", "Alpha")
        val b = app("com.b", "Beta")
        val home = HomeConfiguration(
            favoriteKeys = listOf(a.key.toCanonicalId(), b.key.toCanonicalId()),
        )

        val session = HomeProjectionEngine.projectSession(
            apps = listOf(a, b),
            home = home,
            favoriteKeys = listOf(b.key.toCanonicalId()),
        )
        session.home.favorites.map { it.key } shouldContainExactly listOf(b.key)
        session.waveSurface.rows.first() shouldBe WaveRow.AppRow(b)
    }

    @Test
    fun `applyConfiguration keeps inline labels and flags when config has no entry`() {
        val entry = app("com.a", "Alpha").copy(customLabel = "Inline", isHidden = true)
        val configured = HomeProjectionEngine.applyConfiguration(listOf(entry), HomeConfiguration())
        configured.single().effectiveLabel shouldBe "Inline"
        configured.single().isHidden shouldBe true
    }
}
