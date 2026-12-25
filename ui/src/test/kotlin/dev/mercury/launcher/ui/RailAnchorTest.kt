package dev.mercury.launcher.ui

import dev.mercury.launcher.domain.model.PopupFolder
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * @MER-WID-01 anchor math: rail buckets must land on the LazyColumn row that
 * actually holds the section, with the single widget-pager row shifting every
 * anchor by at most one.
 */
class RailAnchorTest {

    private fun folder(id: String) = PopupFolder(id = id, name = id)

    @Test
    fun `favorites bucket anchors to widget pager row`() {
        val rows = listOf(HomeRow.SectionHeaderRow('#'))
        // No widgets -> favorites anchor 0; with pager -> anchor 1.
        computeRailAnchors(rows, widgetRowCount = 0)[MERCURY_FAVORITES_BUCKET] shouldBe 0
        computeRailAnchors(rows, widgetRowCount = 1)[MERCURY_FAVORITES_BUCKET] shouldBe 1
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
        computeRailAnchors(rows, widgetRowCount = 1) shouldContainExactly mapOf(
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
        computeRailAnchors(rows, widgetRowCount = 0)['A'] shouldBe 0
    }

    @Test
    fun `non letter rows are not anchored`() {
        val rows = listOf(
            HomeRow.PrivateSectionHeaderRow,
            HomeRow.PrivateSpaceRow,
            HomeRow.WorkProfileRow,
        )
        computeRailAnchors(rows, widgetRowCount = 0) shouldContainExactly
            mapOf(MERCURY_FAVORITES_BUCKET to 0)
    }
}
