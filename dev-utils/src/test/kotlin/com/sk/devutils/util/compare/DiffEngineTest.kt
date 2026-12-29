package com.sk.devutils.util.compare

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.spi.PreviewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DiffEngineTest {

    @Test
    fun identicalTextsHaveNoDifferences() {
        val report = DiffEngine.compare("alpha\nbeta", "alpha\nbeta")
        assertTrue(report.identical)
        assertEquals(PreviewModel.DiffResult(0, 0, 0), report.toPreviewModel())
        assertEquals(listOf(DiffLineKind.EQUAL, DiffLineKind.EQUAL), report.rows.map { it.kind })
    }

    @Test
    fun identicalInputMatchesEquivalentLineEndingsWithNormalization() {
        val options = DiffOptions(ignoreCase = true, ignoreWhitespace = true, granularity = DiffGranularity.CHARACTER)
        val text = " Alpha \r\n\r\nbeta\r\n"
        assertEquals(DiffEngine.compare(text, " Alpha \n\nbeta\n", options), DiffEngine.compare(text, text, options))
    }

    @Test
    fun lineDeltasAreClassifiedAndCounted() {
        val report = DiffEngine.compare("keep\nold\nkeep2\ngone\nend", "keep\nnew\nkeep2\nend\nextra")
        assertEquals(
            listOf(
                DiffLineKind.EQUAL,
                DiffLineKind.CHANGED,
                DiffLineKind.EQUAL,
                DiffLineKind.REMOVED,
                DiffLineKind.EQUAL,
                DiffLineKind.ADDED
            ),
            report.rows.map { it.kind }
        )
        assertEquals(PreviewModel.DiffResult(added = 1, removed = 1, changed = 1), report.toPreviewModel())
        assertEquals(listOf(DiffHunk(1, 1), DiffHunk(3, 1), DiffHunk(5, 1)), report.hunks)
        assertEquals(DiffRow(DiffLineKind.EQUAL, DiffLine(5, "end"), DiffLine(4, "end")), report.rows[4])
        assertEquals(DiffRow(DiffLineKind.REMOVED, DiffLine(4, "gone"), null), report.rows[3])
        assertEquals(DiffRow(DiffLineKind.ADDED, null, DiffLine(5, "extra")), report.rows[5])
        assertEquals(5, report.leftLineCount)
        assertEquals(5, report.rightLineCount)
    }

    @Test
    fun unevenChangePairsLinesAndReportsTheRemainder() {
        val report = DiffEngine.compare("start\na\nb\nc\nend", "start\nx\nend")
        assertEquals(1, report.hunks.size)
        assertEquals(PreviewModel.DiffResult(added = 0, removed = 2, changed = 1), report.toPreviewModel())
        assertEquals(DiffLine(2, "a"), report.rows[1].left)
        assertEquals(DiffLine(2, "x"), report.rows[1].right)
    }

    @Test
    fun ignoreWhitespaceExcludesWhitespaceOnlyDifferences() {
        val left = "a b\n  c\nd"
        val right = "ab\nc\t\nd"
        assertEquals(2, DiffEngine.compare(left, right).changed)
        val ignored = DiffEngine.compare(left, right, DiffOptions(ignoreWhitespace = true))
        assertTrue(ignored.identical)
        assertEquals("  c", ignored.rows[1].left?.text)
    }

    @Test
    fun ignoreCaseExcludesLetterCaseDifferences() {
        val left = "Hello\nWORLD"
        val right = "hello\nworld"
        assertEquals(2, DiffEngine.compare(left, right).changed)
        assertTrue(DiffEngine.compare(left, right, DiffOptions(ignoreCase = true)).identical)
    }

    @Test
    fun lineEndingsAndTrailingTerminatorDoNotCreateDifferences() {
        assertTrue(DiffEngine.compare("a\r\nb\r\n", "a\nb").identical)
        assertEquals(emptyList(), DiffEngine.splitLines(""))
        assertEquals(listOf("a", ""), DiffEngine.splitLines("a\n\n"))
        assertEquals(listOf("a", "b", "c"), DiffEngine.splitLines("a\rb\r\nc"))
    }

    @Test
    fun emptySideReportsEveryLineAsAddedOrRemoved() {
        assertEquals(PreviewModel.DiffResult(2, 0, 0), DiffEngine.compare("", "x\ny").toPreviewModel())
        assertEquals(PreviewModel.DiffResult(0, 2, 0), DiffEngine.compare("x\ny", "").toPreviewModel())
    }

    @Test
    fun lineGranularityLeavesChangedLinesWithoutSpans() {
        val row = DiffEngine.compare("the quick fox", "the slow fox").rows.single()
        assertEquals(DiffLineKind.CHANGED, row.kind)
        assertEquals(emptyList(), row.left?.spans)
        assertEquals(emptyList(), row.right?.spans)
    }

    @Test
    fun wordGranularityHighlightsChangedWords() {
        val options = DiffOptions(granularity = DiffGranularity.WORD)
        val row = DiffEngine.compare("the quick fox", "the slow fox", options).rows.single()
        assertEquals(listOf(DiffSpan(4, 9)), row.left?.spans)
        assertEquals(listOf(DiffSpan(4, 8)), row.right?.spans)
    }

    @Test
    fun characterGranularityHighlightsChangedCharacters() {
        val options = DiffOptions(granularity = DiffGranularity.CHARACTER)
        val row = DiffEngine.compare("color", "colour", options).rows.single()
        assertEquals(emptyList(), row.left?.spans)
        assertEquals(listOf(DiffSpan(4, 5)), row.right?.spans)
        val emoji = DiffEngine.changedSpans("a\uD83D\uDE00", "a\uD83D\uDE01", options)
        assertEquals(listOf(DiffSpan(1, 3)) to listOf(DiffSpan(1, 3)), emoji)
    }

    @Test
    fun wordSpansRespectIgnoreCaseAndIgnoreWhitespace() {
        val caseless = DiffOptions(ignoreCase = true, granularity = DiffGranularity.WORD)
        val caseRow = DiffEngine.compare("Foo bar", "foo baz", caseless).rows.single()
        assertEquals(listOf(DiffSpan(4, 7)), caseRow.left?.spans)
        assertEquals(listOf(DiffSpan(4, 7)), caseRow.right?.spans)
        val spaceless = DiffOptions(ignoreWhitespace = true, granularity = DiffGranularity.WORD)
        val spaceRow = DiffEngine.compare("a  b c", "a b d", spaceless).rows.single()
        assertEquals(listOf(DiffSpan(5, 6)), spaceRow.left?.spans)
        assertEquals(listOf(DiffSpan(4, 5)), spaceRow.right?.spans)
    }

    @Test
    fun wordTokensKeepPunctuationSeparate() {
        val options = DiffOptions(granularity = DiffGranularity.WORD)
        val spans = DiffEngine.changedSpans("call(a_b, c);", "call(a_b; c);", options)
        assertEquals(listOf(DiffSpan(8, 9)) to listOf(DiffSpan(8, 9)), spans)
    }

    @Test
    fun normalizeLineAppliesOnlyTheSelectedOptions() {
        assertEquals(" A b ", DiffEngine.normalizeLine(" A b ", DiffOptions()))
        assertEquals("Ab", DiffEngine.normalizeLine(" A\u00A0b ", DiffOptions(ignoreWhitespace = true)))
        assertEquals(" a b ", DiffEngine.normalizeLine(" A b ", DiffOptions(ignoreCase = true)))
    }

    @Test
    fun cancelledTokenStopsTheComparison() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<DiffCancelledException> { DiffEngine.compare("a", "b", DiffOptions(), cancelled) }
        assertFailsWith<DiffCancelledException> { DiffEngine.compare("", "", DiffOptions(), cancelled) }
    }
}
