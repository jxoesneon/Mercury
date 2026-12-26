package dev.mercury.launcher.ui

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.PopupFolder
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * @MER-WID-01 anchor math: rail buckets must land on the LazyColumn row that
 * actually holds the section, with the single leading media/widget/pin row
 * shifting every anchor by at most one.
 */
class RailAnchorTest {

    private fun folder(id: String) = PopupFolder(id = id, name = id)

    @Test
    fun `favorites bucket anchors after optional leading row`() {
        val rows = listOf(HomeRow.SectionHeaderRow('#'))
        // No leading row -> favorites anchor 0; with leading row -> anchor 1.
        computeRailAnchors(rows, leadingRowCount = 0)[MERCURY_FAVORITES_BUCKET] shouldBe 0
        computeRailAnchors(rows, leadingRowCount = 1)[MERCURY_FAVORITES_BUCKET] shouldBe 1
    }

    @Test
    fun `section headers anchor at row index plus widget offset`() {
        val rows = listOf(
            HomeRow.FolderRow(folder("f1")),
            HomeRow.SectionHeaderRow('#'),
            HomeRow.SectionHeaderRow('A'),
            HomeRow.FolderRow(folder("f2")),
            HomeRow.SectionHeaderRow('B'),
        )
        computeRailAnchors(rows, leadingRowCount = 1) shouldContainExactly mapOf(
            MERCURY_FAVORITES_BUCKET to 1,
            '#' to 2,
            'A' to 3,
            'B' to 5,
        )
    }

    @Test
    fun `first duplicate header wins`() {
        val rows = listOf(
            HomeRow.SectionHeaderRow('A'),
            HomeRow.SectionHeaderRow('A'),
        )
        computeRailAnchors(rows, leadingRowCount = 0)['A'] shouldBe 0
    }

    @Test
    fun `non letter rows are not anchored`() {
        val rows = listOf(
            HomeRow.PrivateSectionHeaderRow,
            HomeRow.PrivateSpaceRow,
            HomeRow.WorkProfileRow,
        )
        computeRailAnchors(rows, leadingRowCount = 0) shouldContainExactly
            mapOf(MERCURY_FAVORITES_BUCKET to 0)
    }

    private fun app(id: String) = AppEntry(
        key = AppKey(packageName = "dev.test$id", activityName = ".Main"),
        label = id,
    )

    @Test
    fun `single column chunking returns rows unchanged`() {
        val rows = listOf(
            HomeRow.SectionHeaderRow('A'),
            HomeRow.SectionAppRow(app("one")),
        )
        chunkHomeRowsForColumns(rows, columnCount = 1) shouldBe rows
    }

    @Test
    fun `section apps chunk only within contiguous runs`() {
        val rows = listOf(
            HomeRow.SectionHeaderRow('A'),
            HomeRow.SectionAppRow(app("one")),
            HomeRow.SectionAppRow(app("two")),
            HomeRow.SectionAppRow(app("three")),
            HomeRow.SectionHeaderRow('B'),
            HomeRow.SectionAppRow(app("four")),
        )
        val chunked = chunkHomeRowsForColumns(rows, columnCount = 2)
        chunked.size shouldBe 5
        (chunked[1] as HomeRow.SectionAppChunkRow).apps.map { it.label } shouldBe listOf("one", "two")
        (chunked[2] as HomeRow.SectionAppChunkRow).apps.map { it.label } shouldBe listOf("three")
        (chunked[4] as HomeRow.SectionAppChunkRow).apps.map { it.label } shouldBe listOf("four")
    }

    @Test
    fun `letter anchors use chunked lazy row indices`() {
        val rows = chunkHomeRowsForColumns(
            listOf(
                HomeRow.SectionHeaderRow('A'),
                HomeRow.SectionAppRow(app("one")),
                HomeRow.SectionAppRow(app("two")),
                HomeRow.SectionAppRow(app("three")),
                HomeRow.SectionHeaderRow('B'),
                HomeRow.SectionAppRow(app("four")),
            ),
            columnCount = 2,
        )
        computeRailAnchors(rows, leadingRowCount = 1) shouldContainExactly mapOf(
            MERCURY_FAVORITES_BUCKET to 1,
            'A' to 1,
            'B' to 4,
        )
    }
}
