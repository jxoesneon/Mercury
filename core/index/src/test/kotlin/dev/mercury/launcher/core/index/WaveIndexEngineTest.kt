package dev.mercury.launcher.core.index

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.PopupFolder
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class WaveIndexEngineTest {

    private fun app(pkg: String, label: String) = AppEntry(AppKey(pkg, "Main"), label)

    @Test
    fun `orders favorites star bucket first, non-alpha bucket second, then A-Z`() {
        val fav = app("com.fav", "FavApp")
        val numeric = app("com.num", "1Password")
        val apple = app("com.apple", "Apple")
        val zebra = app("com.zebra", "Zebra")
        val folder = PopupFolder("f1", "Tools", listOf(zebra.key.toCanonicalId()))

        val surface = WaveIndexEngine.build(
            apps = listOf(zebra, numeric, apple, fav),
            favoriteKeys = listOf(fav.key.toCanonicalId()),
            folders = listOf(folder),
        )

        // favorites stay in the A-Z list too, like Niagara: '★', '#', 'A', 'F', 'Z'
        surface.scrollbarKeys shouldContainExactly listOf('★', '#', 'A', 'F', 'Z')
        surface.buckets.map { it.kind } shouldContainExactly listOf(
            WaveBucketKind.FAVORITES,
            WaveBucketKind.NON_ALPHA,
            WaveBucketKind.LETTER,
            WaveBucketKind.LETTER,
            WaveBucketKind.LETTER,
        )

        // star bucket rows: favorites in user order then folder rows
        surface.rows[0] shouldBe WaveRow.AppRow(fav)
        surface.rows[1] shouldBe WaveRow.FolderRow(folder)
        surface.buckets[0].anchorRowIndex shouldBe 0
        surface.buckets[0].rowCount shouldBe 2

        // '#' precedes 'A'.. anchors are strictly increasing
        surface.buckets[1].key shouldBe '#'
        (surface.rows[2] as WaveRow.AppRow).app shouldBe numeric
        surface.buckets[2].key shouldBe 'A'
        (surface.rows[3] as WaveRow.AppRow).app shouldBe apple
        surface.buckets[3].key shouldBe 'F'
        (surface.rows[4] as WaveRow.AppRow).app shouldBe fav
        surface.buckets[4].key shouldBe 'Z'
        (surface.rows[5] as WaveRow.AppRow).app shouldBe zebra
        surface.anchorRowIndexes shouldContainExactly listOf(0, 2, 3, 4, 5)
    }

    @Test
    fun `anchor lookups and row-to-bucket mapping support scrollbar scrolling`() {
        val a1 = app("com.a1", "Alpha")
        val a2 = app("com.a2", "Avocado")
        val b1 = app("com.b1", "Beta")
        val surface = WaveIndexEngine.build(
            apps = listOf(a1, a2, b1),
            favoriteKeys = emptyList(),
            folders = emptyList(),
        )

        surface.scrollbarKeys shouldContainExactly listOf('A', 'B')
        surface.anchorRowIndexForKey('B') shouldBe 2
        surface.anchorRowIndexForKey('Q') shouldBe null

        // rows before first anchor clamp to bucket 0; trailing rows clamp to last bucket
        surface.bucketIndexForRow(-5) shouldBe 0
        surface.bucketIndexForRow(0) shouldBe 0
        surface.bucketIndexForRow(1) shouldBe 0
        surface.bucketIndexForRow(2) shouldBe 1
        surface.bucketIndexForRow(99) shouldBe 1
    }

    @Test
    fun `omits star bucket when there are no favorites or folders and handles empty surface`() {
        val apps = listOf(app("com.x", "Xenia"))
        val noStar = WaveIndexEngine.build(apps, emptyList(), emptyList())
        noStar.scrollbarKeys shouldContainExactly listOf('X')
        noStar.buckets.single().kind shouldBe WaveBucketKind.LETTER

        val empty = WaveIndexEngine.build(emptyList(), emptyList(), emptyList())
        empty.buckets shouldBe emptyList()
        empty.rows shouldBe emptyList()
        empty.bucketIndexForRow(0) shouldBe -1
        empty.anchorRowIndexForKey('A') shouldBe null
    }

    @Test
    fun `hand-built empty sections fail soft instead of violating bucket invariants`() {
        val projection = HomeProjection(
            favorites = emptyList(),
            popupFolders = emptyList(),
            allAppsSections = listOf(AppSection('A', emptyList())),
            hiddenCount = 0,
        )
        val surface = WaveIndexEngine.build(projection)
        surface.buckets shouldBe emptyList()
        surface.rows shouldBe emptyList()
    }

    @Test
    fun `WaveBucket enforces invariants and computes end index`() {
        val bucket = WaveBucket('A', WaveBucketKind.LETTER, anchorRowIndex = 3, rowCount = 4)
        bucket.endRowIndexExclusive shouldBe 7
        shouldThrow<IllegalArgumentException> { WaveBucket('A', WaveBucketKind.LETTER, -1, 1) }
        shouldThrow<IllegalArgumentException> { WaveBucket('A', WaveBucketKind.LETTER, 0, 0) }
    }
}
