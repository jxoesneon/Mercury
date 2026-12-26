package dev.mercury.launcher.runtime

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.ui.FolderMemberAction

/**
 * Pure transforms shared by [dev.mercury.launcher.MainActivity] and its unit
 * tests: badge-count key mapping and stored-order favorite reordering.
 */
object HomeListOps {

    /**
     * Notification triage counts are keyed by package name, but the UI looks
     * them up by canonical app id. Every activity of a package receives the
     * package's count — the same notifications would otherwise be counted once
     * per profile/activity. Note: personal and work copies of a package share
     * one package key, so both show the same badge; the platform does not
     * expose per-profile notification counts.
     */
    fun badgeCountsByCanonicalId(
        countsByPackage: Map<String, Int>,
        entries: List<AppEntry>,
    ): Map<String, Int> {
        if (countsByPackage.isEmpty()) return emptyMap()
        return buildMap {
            for (entry in entries) {
                val count = countsByPackage[entry.key.packageName] ?: continue
                put(entry.key.toCanonicalId(), count)
            }
        }
    }

    /**
     * Profile-aware variant keyed `packageName#PROFILETYPE`: a count only fans
     * out to activities of the same package AND profile, so a personal
     * notification never badges the work copy of the same app.
     */
    fun badgeCountsByCanonicalIdPerProfile(
        countsByProfileKey: Map<String, Int>,
        entries: List<AppEntry>,
    ): Map<String, Int> {
        if (countsByProfileKey.isEmpty()) return emptyMap()
        return buildMap {
            for (entry in entries) {
                val profileKey = entry.key.packageName + "#" + entry.key.profileType.name
                val count = countsByProfileKey[profileKey] ?: continue
                put(entry.key.toCanonicalId(), count)
            }
        }
    }

    /**
     * Moves the favorite at projected index [fromIndex] to [toIndex], editing
     * the *stored* id list [storedIds] rather than the projected one. Stored
     * entries that are not currently projected (hidden or uninstalled apps)
     * keep their positions, so invisible favorites are preserved.
     *
     * [canonicalOf] maps a stored id to the canonical id it currently
     * resolves to (identity for canonical ids; package-name lookups for
     * imported bare-package entries). Indices outside
     * [projectedCanonicalIds] or unresolvable ids leave the list unchanged.
     */
    fun moveFavoriteInStoredOrder(
        storedIds: List<String>,
        projectedCanonicalIds: List<String>,
        fromIndex: Int,
        toIndex: Int,
        canonicalOf: (String) -> String? = { it },
    ): List<String> {
        if (fromIndex == toIndex) return storedIds
        if (fromIndex !in projectedCanonicalIds.indices ||
            toIndex !in projectedCanonicalIds.indices
        ) {
            return storedIds
        }
        val fromId = projectedCanonicalIds[fromIndex]
        val toId = projectedCanonicalIds[toIndex]
        val movingDown = toIndex > fromIndex

        val fromStoredIndex = storedIds.indexOfFirst { canonicalOf(it) == fromId }
        if (fromStoredIndex < 0) return storedIds

        val without = storedIds.toMutableList().apply { removeAt(fromStoredIndex) }
        val anchorIndex = without.indexOfFirst { canonicalOf(it) == toId }
        if (anchorIndex < 0) return storedIds

        // Drop onto the target's slot: below it when moving down the list,
        // above it when moving up, matching on-screen reorder semantics.
        val insertIndex = if (movingDown) anchorIndex + 1 else anchorIndex
        without.add(insertIndex, storedIds[fromStoredIndex])
        return without
    }

    /**
     * Adds [canonicalId] to [storedIds] unless an entry already resolves to it.
     * Stored ids may be canonical ids, component keys or bare package names
     * (imported backups); [canonicalOf] maps each stored id to the canonical
     * id it resolves to so a bare-package favourite cannot duplicate the
     * canonical one.
     */
    fun addFavoriteInStoredOrder(
        storedIds: List<String>,
        canonicalId: String,
        canonicalOf: (String) -> String? = { it },
    ): List<String> {
        if (storedIds.any { canonicalOf(it) == canonicalId }) return storedIds
        return storedIds + canonicalId
    }

    /**
     * Removes EVERY stored favourite resolving to [canonicalId] — including
     * imported bare-package entries — so un-favouriting an app cannot leave a
     * duplicate behind.
     */
    fun removeFavoriteInStoredOrder(
        storedIds: List<String>,
        canonicalId: String,
        canonicalOf: (String) -> String? = { it },
    ): List<String> = storedIds.filterNot { canonicalOf(it) == canonicalId }

    /**
     * Hidden-id variant of [removeFavoriteInStoredOrder]: drops every stored
     * hidden id resolving to [canonicalId] so unhiding an app clears both its
     * canonical entry and any bare-package/component duplicates.
     */
    fun removeHiddenId(
        hiddenIds: Set<String>,
        canonicalId: String,
        canonicalOf: (String) -> String? = { it },
    ): Set<String> = hiddenIds.filterNot { canonicalOf(it) == canonicalId }.toSet()

    /**
     * Sets the hidden flag for [canonicalId] while normalising duplicates:
     * hiding removes any stored ids resolving to the app and adds the
     * canonical id; unhiding removes all of them.
     */
    fun setHiddenId(
        hiddenIds: Set<String>,
        canonicalId: String,
        hidden: Boolean,
        canonicalOf: (String) -> String? = { it },
    ): Set<String> {
        val cleaned = removeHiddenId(hiddenIds, canonicalId, canonicalOf)
        return if (hidden) cleaned + canonicalId else cleaned
    }

    /**
     * Applies a rename to the renames map for [canonicalId]: first removes
     * every key resolving to that app (bare-package and component duplicates
     * from imports), then sets [newLabel] under the canonical key — or drops
     * the rename entirely when [newLabel] is null/blank.
     */
    fun applyRename(
        renames: Map<String, String>,
        canonicalId: String,
        newLabel: String?,
        canonicalOf: (String) -> String? = { it },
    ): Map<String, String> {
        val next = renames
            .filterKeys { canonicalOf(it) != canonicalId }
            .toMutableMap()
        if (newLabel.isNullOrBlank()) {
            next.remove(canonicalId)
        } else {
            next[canonicalId] = newLabel
        }
        return next
    }

    /**
     * Applies a folder member action to the folder's stored [keys], returning
     * the new member order. REMOVE drops the member (the app stays in All
     * Apps); MOVE_EARLIER/LATER swap it one slot inside the folder. Unknown
     * ids and out-of-range moves return the input unchanged.
     */
    fun folderMemberKeysAfter(
        keys: List<String>,
        canonicalId: String,
        action: FolderMemberAction,
    ): List<String> {
        val mutable = keys.toMutableList()
        val index = mutable.indexOf(canonicalId)
        if (index < 0) return keys
        when (action) {
            FolderMemberAction.REMOVE -> mutable.removeAt(index)
            FolderMemberAction.MOVE_EARLIER ->
                if (index > 0) {
                    val tmp = mutable[index]
                    mutable[index] = mutable[index - 1]
                    mutable[index - 1] = tmp
                }
            FolderMemberAction.MOVE_LATER ->
                if (index < mutable.size - 1) {
                    val tmp = mutable[index]
                    mutable[index] = mutable[index + 1]
                    mutable[index + 1] = tmp
                }
        }
        return mutable
    }
}
