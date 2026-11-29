package com.sk.devutils.util.compare

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DiffReportTest {

    @Test
    fun inlineViewListsRemovedLinesBeforeAddedLinesPerHunk() {
        val report = DiffEngine.compare("keep\nold\nkeep2\ngone\nend", "keep\nnew\nkeep2\nend\nextra")
        val inline = report.inlineView()
        assertEquals(
            listOf(
                InlineRow(DiffLineKind.EQUAL, 1, 1, "keep"),
                InlineRow(DiffLineKind.CHANGED, 2, null, "old"),
                InlineRow(DiffLineKind.CHANGED, null, 2, "new"),
                InlineRow(DiffLineKind.EQUAL, 3, 3, "keep2"),
                InlineRow(DiffLineKind.REMOVED, 4, null, "gone"),
                InlineRow(DiffLineKind.EQUAL, 5, 4, "end"),
                InlineRow(DiffLineKind.ADDED, null, 5, "extra")
            ),
            inline.rows
        )
        assertEquals(listOf(1..2, 4..4, 6..6), inline.hunkRanges)
    }

    @Test
    fun inlineViewGroupsMultiLineChanges() {
        val inline = DiffEngine.compare("a\nb", "x\ny").inlineView()
        assertEquals(listOf("a", "b", "x", "y"), inline.rows.map { it.text })
        assertEquals(listOf(0..3), inline.hunkRanges)
    }

    @Test
    fun emptyReportHasNoRowsOrDifferences() {
        assertTrue(DiffReport.EMPTY.identical)
        assertEquals(InlineView(emptyList(), emptyList()), DiffReport.EMPTY.inlineView())
        assertEquals(0, DiffReport.EMPTY.leftLineCount)
    }

    @Test
    fun hunkEndRowAndSpanBoundsAreConsistent() {
        assertEquals(5, DiffHunk(2, 3).endRow)
        assertFailsWith<IllegalArgumentException> { DiffSpan(3, 2) }
        assertFailsWith<IllegalArgumentException> { DiffSpan(-1, 2) }
    }
}
