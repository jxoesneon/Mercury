package dev.mercury.launcher.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.mercury.launcher.domain.model.PopupFolder
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Folder-store correctness: upsert must preserve the folder's position in the
 * raw stored list (no order scrambling on edit), dedupe member keys, and keep
 * members that are temporarily unresolvable verbatim.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LauncherStateStoreFolderTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences(
            LauncherStateStore.PREFS_NAME,
            Context.MODE_PRIVATE,
        ).edit().clear().commit()
    }

    private fun folder(id: String, keys: List<String> = emptyList()) =
        PopupFolder(id = id, name = "Folder $id", appKeys = keys)

    @Test
    fun `upsert preserves position of existing folder`() {
        val store = LauncherStateStore(context)
        store.setFolders(listOf(folder("a"), folder("b"), folder("c")))
        store.upsertFolder(folder("b", listOf("com.x/.Main#PERSONAL")))
        store.folders.value.map { it.id } shouldBe listOf("a", "b", "c")
        store.folders.value[1].appKeys shouldBe listOf("com.x/.Main#PERSONAL")
    }

    @Test
    fun `upsert appends genuinely new folders`() {
        val store = LauncherStateStore(context)
        store.setFolders(listOf(folder("a")))
        store.upsertFolder(folder("z"))
        store.folders.value.map { it.id } shouldBe listOf("a", "z")
    }

    @Test
    fun `upsert dedupes and trims member keys`() {
        val store = LauncherStateStore(context)
        store.upsertFolder(
            folder(
                "a",
                listOf(
                    "com.x/.Main#PERSONAL",
                    "com.x/.Main#PERSONAL",
                    "  ",
                    "com.y",
                ),
            ),
        )
        store.folders.value.single().appKeys shouldBe
            listOf("com.x/.Main#PERSONAL", "com.y")
    }

    @Test
    fun `unresolvable members survive unrelated edits`() {
        val store = LauncherStateStore(context)
        // Locked-private-space member: present in storage, absent from catalog.
        store.upsertFolder(
            folder("a", listOf("com.private/.Main#PRIVATE", "com.x/.Main#PERSONAL")),
        )
        store.upsertFolder(folder("a", listOf("com.private/.Main#PRIVATE", "com.x/.Main#PERSONAL")).copy(name = "Renamed"))
        store.folders.value.single().appKeys shouldBe
            listOf("com.private/.Main#PRIVATE", "com.x/.Main#PERSONAL")
        store.folders.value.single().name shouldBe "Renamed"
    }

    @Test
    fun `updateFolder mutates in place preserving position`() {
        val store = LauncherStateStore(context)
        store.setFolders(listOf(folder("a"), folder("b"), folder("c")))
        store.updateFolder("b") { it.copy(name = "Renamed B") }
        store.folders.value.map { it.id } shouldBe listOf("a", "b", "c")
        store.folders.value[1].name shouldBe "Renamed B"
    }

    @Test
    fun `updateFolder is a no-op for unknown ids`() {
        val store = LauncherStateStore(context)
        store.setFolders(listOf(folder("a")))
        store.updateFolder("missing") { it.copy(name = "nope") }
        store.folders.value.map { it.id } shouldBe listOf("a")
    }

    @Test
    fun `folder order persists across store instances`() {
        LauncherStateStore(context).setFolders(listOf(folder("a"), folder("b"), folder("c")))
        LauncherStateStore(context).upsertFolder(folder("a").copy(name = "A2"))
        LauncherStateStore(context).folders.value.map { it.id } shouldBe listOf("a", "b", "c")
    }
}
