package dev.mercury.launcher.runtime

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.ProfileType
import dev.mercury.launcher.ui.FolderMemberAction
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * Pure-function coverage for the home-list transforms shared with
 * MainActivity: package->canonical badge mapping and stored-order favorite
 * reordering that preserves entries hidden from the projection.
 */
class HomeListOpsTest {

    private fun entry(pkg: String, activity: String = ".Main", profile: ProfileType = ProfileType.PERSONAL) =
        AppEntry(key = AppKey(pkg, activity, profile), label = "$pkg $activity")

    // -- badgeCountsByCanonicalId -------------------------------------------

    @Test
    fun badgeCountsFanOutToEveryActivityOfPackage() {
        val entries = listOf(
            entry("com.chat"),
            entry("com.chat", ".Dialer", ProfileType.WORK),
            entry("com.mail"),
        )
        val mapped = HomeListOps.badgeCountsByCanonicalId(
            countsByPackage = mapOf("com.chat" to 3),
            entries = entries,
        )
        // Both profile copies of com.chat get the package's count; com.mail has none.
        mapped shouldBe mapOf(
            "com.chat/.Main#PERSONAL" to 3,
            "com.chat/.Dialer#WORK" to 3,
        )
    }

    @Test
    fun badgeCountsIgnorePackagesWithNoAppsAndEmptyInput() {
        val entries = listOf(entry("com.chat"))
        HomeListOps.badgeCountsByCanonicalId(emptyMap(), entries).shouldBeEmpty()
        HomeListOps.badgeCountsByCanonicalId(
            mapOf("com.unknown" to 5),
            entries,
        ).shouldBeEmpty()
    }

    // -- moveFavoriteInStoredOrder -------------------------------------------

    @Test
    fun favoriteMoveDownKeepsHiddenStoredEntriesInPlace() {
        // "hid" is a stored favorite that is not currently projected (hidden).
        val stored = listOf("a#P", "hid#P", "b#P", "c#P")
        val projected = listOf("a#P", "b#P", "c#P")
        val result = HomeListOps.moveFavoriteInStoredOrder(
            storedIds = stored,
            projectedCanonicalIds = projected,
            fromIndex = 0,
            toIndex = 2,
        )
        // Projected order becomes [b, c, a]; the hidden entry keeps slot 1.
        result shouldBe listOf("hid#P", "b#P", "c#P", "a#P")
        result.filter { it in projected } shouldBe listOf("b#P", "c#P", "a#P")
    }

    @Test
    fun favoriteMoveUpReordersAroundHiddenEntries() {
        val stored = listOf("a#P", "hid#P", "b#P", "c#P")
        val projected = listOf("a#P", "b#P", "c#P")
        val result = HomeListOps.moveFavoriteInStoredOrder(
            storedIds = stored,
            projectedCanonicalIds = projected,
            fromIndex = 2,
            toIndex = 0,
        )
        result shouldBe listOf("c#P", "a#P", "hid#P", "b#P")
        result.filter { it in projected } shouldBe listOf("c#P", "a#P", "b#P")
    }

    @Test
    fun favoriteMoveResolvesBarePackageStoredIds() {
        // Imported backups may store bare package names; canonicalOf maps them
        // onto the projected canonical ids.
        val stored = listOf("com.foo", "b#P")
        val projected = listOf("com.foo/.Main#PERSONAL", "b#P")
        val canonicalOf: (String) -> String? = { id ->
            if (id == "com.foo") "com.foo/.Main#PERSONAL" else id
        }
        val result = HomeListOps.moveFavoriteInStoredOrder(
            storedIds = stored,
            projectedCanonicalIds = projected,
            fromIndex = 0,
            toIndex = 1,
            canonicalOf = canonicalOf,
        )
        result shouldBe listOf("b#P", "com.foo")
    }

    @Test
    fun favoriteMoveIsNoOpForBadIndicesOrUnresolvableIds() {
        val stored = listOf("a#P", "b#P")
        val projected = listOf("a#P", "b#P")
        HomeListOps.moveFavoriteInStoredOrder(stored, projected, 0, 0) shouldBe stored
        HomeListOps.moveFavoriteInStoredOrder(stored, projected, 0, 5) shouldBe stored
        HomeListOps.moveFavoriteInStoredOrder(stored, projected, -1, 0) shouldBe stored
        // fromId not present in stored list -> unchanged.
        HomeListOps.moveFavoriteInStoredOrder(
            storedIds = listOf("x#P"),
            projectedCanonicalIds = projected,
            fromIndex = 0,
            toIndex = 1,
        ) shouldBe listOf("x#P")
    }

    // -- canonical-id normalisation helpers (favorite dedupe / unhide / rename)

    private val pkgCanonicalOf: (String) -> String? = { id ->
        when (id) {
            "com.foo" -> "com.foo/.Main#PERSONAL"
            "com.foo/.Main#PERSONAL" -> "com.foo/.Main#PERSONAL"
            else -> id
        }
    }

    @Test
    fun favoriteAddDedupesBarePackageEntries() {
        val stored = listOf("com.foo", "b#P")
        HomeListOps.addFavoriteInStoredOrder(
            stored, "com.foo/.Main#PERSONAL", pkgCanonicalOf,
        ) shouldBe stored
        HomeListOps.addFavoriteInStoredOrder(
            stored, "c#P", pkgCanonicalOf,
        ) shouldBe listOf("com.foo", "b#P", "c#P")
    }

    @Test
    fun favoriteRemoveDropsEveryResolvingEntry() {
        // Un-favouriting must remove the canonical id AND an imported
        // bare-package duplicate — `it - canonicalId` could not do this.
        val stored = listOf("com.foo", "b#P", "com.foo/.Main#PERSONAL")
        HomeListOps.removeFavoriteInStoredOrder(
            stored, "com.foo/.Main#PERSONAL", pkgCanonicalOf,
        ) shouldBe listOf("b#P")
    }

    @Test
    fun hiddenIdRemoveAndSetNormaliseDuplicates() {
        val hidden = setOf("com.foo", "other#P")
        HomeListOps.removeHiddenId(hidden, "com.foo/.Main#PERSONAL", pkgCanonicalOf) shouldBe
            setOf("other#P")
        HomeListOps.setHiddenId(hidden, "com.foo/.Main#PERSONAL", false, pkgCanonicalOf) shouldBe
            setOf("other#P")
        HomeListOps.setHiddenId(hidden, "new#P", true, pkgCanonicalOf) shouldBe
            setOf("com.foo", "other#P", "new#P")
    }

    @Test
    fun renameResetClearsEveryResolvingKey() {
        val renames = mapOf(
            "com.foo" to "Foo",
            "com.foo/.Main#PERSONAL" to "Foo2",
            "keep#P" to "Keep",
        )
        HomeListOps.applyRename(renames, "com.foo/.Main#PERSONAL", null, pkgCanonicalOf) shouldBe
            mapOf("keep#P" to "Keep")
        HomeListOps.applyRename(renames, "com.foo/.Main#PERSONAL", "Bar", pkgCanonicalOf) shouldBe
            mapOf("keep#P" to "Keep", "com.foo/.Main#PERSONAL" to "Bar")
    }

    // -- folderMemberKeysAfter -----------------------------------------------

    @Test
    fun folderMemberRemoveDropsMember() {
        HomeListOps.folderMemberKeysAfter(
            listOf("a", "b", "c"), "b", FolderMemberAction.REMOVE,
        ) shouldBe listOf("a", "c")
    }

    @Test
    fun folderMemberMovesSwapOneSlot() {
        HomeListOps.folderMemberKeysAfter(
            listOf("a", "b", "c"), "b", FolderMemberAction.MOVE_EARLIER,
        ) shouldBe listOf("b", "a", "c")
        HomeListOps.folderMemberKeysAfter(
            listOf("a", "b", "c"), "b", FolderMemberAction.MOVE_LATER,
        ) shouldBe listOf("a", "c", "b")
    }

    @Test
    fun folderMemberMovesAtEdgesAndUnknownIdsAreNoOps() {
        val keys = listOf("a", "b")
        HomeListOps.folderMemberKeysAfter(keys, "a", FolderMemberAction.MOVE_EARLIER) shouldBe keys
        HomeListOps.folderMemberKeysAfter(keys, "b", FolderMemberAction.MOVE_LATER) shouldBe keys
        HomeListOps.folderMemberKeysAfter(keys, "zzz", FolderMemberAction.REMOVE) shouldBe keys
    }
}
