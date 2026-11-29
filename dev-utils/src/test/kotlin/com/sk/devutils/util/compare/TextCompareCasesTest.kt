package com.sk.devutils.util.compare

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import kotlin.test.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class TextCompareCasesTest {
    private val tool = TextCompareTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("countCases")
    fun lineCountsMatchDetailsPreviewAndInlineMarkers(case: CountCase) {
        val result = tool.run(request(case.left, case.right))
        assertCounts(case.expected, result)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ignoreCases")
    fun ignoreOptionsNormalizeLinesBeforeComparing(case: IgnoreCase) {
        val result = tool.run(request(case.left, case.right, case.options))
        assertCounts(case.expected, result)
        assertEquals(case.options[TextCompareTool.OPTION_IGNORE_WHITESPACE] ?: "false", result.details["ignoreWhitespace"])
        assertEquals(case.options[TextCompareTool.OPTION_IGNORE_CASE] ?: "false", result.details["ignoreCase"])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("wordSpanCases")
    fun wordSpansMarkTheChangedTokenRuns(case: SpanCase) {
        assertSpans(case, DiffOptions(case.ignoreWhitespace, case.ignoreCase, DiffGranularity.WORD))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("characterSpanCases")
    fun characterSpansMarkTheChangedCodePoints(case: SpanCase) {
        assertSpans(case, DiffOptions(case.ignoreWhitespace, case.ignoreCase, DiffGranularity.CHARACTER))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("inlineCases")
    fun inlineOutputIsTheExactMarkedText(case: InlineCase) {
        DiffGranularity.entries.forEach { granularity ->
            val options = case.options + (TextCompareTool.OPTION_GRANULARITY to granularity.name)
            val output = String(tool.run(request(case.left, case.right, options)).output, Charsets.UTF_8)
            assertEquals(case.expected, output, granularity.name)
        }
    }

    private fun assertCounts(expected: Counts, result: UtilityResult) {
        val details = result.details
        assertEquals(PreviewModel.DiffResult(expected.added, expected.removed, expected.changed), result.preview)
        assertEquals(expected.added.toString(), details[TextCompareTool.DETAIL_ADDED])
        assertEquals(expected.removed.toString(), details[TextCompareTool.DETAIL_REMOVED])
        assertEquals(expected.changed.toString(), details[TextCompareTool.DETAIL_CHANGED])
        assertEquals(expected.differences.toString(), details[TextCompareTool.DETAIL_DIFFERENCES])
        assertEquals((expected.differences == 0).toString(), details[TextCompareTool.DETAIL_IDENTICAL])
        assertEquals(expected.leftLines.toString(), details[TextCompareTool.DETAIL_LEFT_LINES])
        assertEquals(expected.rightLines.toString(), details[TextCompareTool.DETAIL_RIGHT_LINES])
        val text = String(result.output, Charsets.UTF_8)
        val markers = if (text.isEmpty()) emptyList() else text.split("\n").map { it.take(2) }
        assertEquals(expected.added + expected.changed, markers.count { it == "+ " })
        assertEquals(expected.removed + expected.changed, markers.count { it == "- " })
        assertEquals(expected.leftLines - expected.removed - expected.changed, markers.count { it == "  " })
    }

    private fun assertSpans(case: SpanCase, options: DiffOptions) {
        assertEquals(case.leftSpans to case.rightSpans, DiffEngine.changedSpans(case.left, case.right, options))
        val row = DiffEngine.compare(case.left, case.right, options).rows.single()
        val unchanged = case.leftSpans.isEmpty() && case.rightSpans.isEmpty()
        assertEquals(if (unchanged) DiffLineKind.EQUAL else DiffLineKind.CHANGED, row.kind)
        assertEquals(if (unchanged) emptyList() else case.leftSpans, row.left?.spans)
        assertEquals(if (unchanged) emptyList() else case.rightSpans, row.right?.spans)
    }

    private fun request(left: String, right: String, options: Map<String, String> = emptyMap()) = UtilityRequest(
        left.toByteArray(Charsets.UTF_8),
        right.toByteArray(Charsets.UTF_8),
        options,
        Charsets.UTF_8,
        CancellationToken.NEVER,
        ProgressSink.IGNORED
    )

    data class Counts(
        val added: Int,
        val removed: Int,
        val changed: Int,
        val differences: Int,
        val leftLines: Int,
        val rightLines: Int
    )

    data class CountCase(val label: String, val left: String, val right: String, val expected: Counts) {
        override fun toString(): String = label
    }

    data class IgnoreCase(
        val label: String,
        val left: String,
        val right: String,
        val options: Map<String, String>,
        val expected: Counts
    ) {
        override fun toString(): String = label
    }

    data class SpanCase(
        val label: String,
        val left: String,
        val right: String,
        val leftSpans: List<DiffSpan>,
        val rightSpans: List<DiffSpan>,
        val ignoreWhitespace: Boolean = false,
        val ignoreCase: Boolean = false
    ) {
        override fun toString(): String = label
    }

    data class InlineCase(
        val label: String,
        val left: String,
        val right: String,
        val expected: String,
        val options: Map<String, String> = emptyMap()
    ) {
        override fun toString(): String = label
    }

    companion object {
        private val WS = mapOf(TextCompareTool.OPTION_IGNORE_WHITESPACE to "true")
        private val IC = mapOf(TextCompareTool.OPTION_IGNORE_CASE to "true")
        private val BOTH = WS + IC
        private val INLINE_VIEW = mapOf(TextCompareTool.OPTION_VIEW to TextCompareTool.View.INLINE.name)

        private fun same(lines: Int) = Counts(0, 0, 0, 0, lines, lines)

        private fun oneChanged() = Counts(0, 0, 1, 1, 1, 1)

        private fun spans(vararg bounds: Pair<Int, Int>): List<DiffSpan> = bounds.map { DiffSpan(it.first, it.second) }

        @JvmStatic
        fun countCases(): List<CountCase> = listOf(
            CountCase("identical", "a\nb\nc", "a\nb\nc", same(3)),
            CountCase("empty left", "", "x\ny", Counts(2, 0, 0, 1, 0, 2)),
            CountCase("empty right", "x\ny", "", Counts(0, 2, 0, 1, 2, 0)),
            CountCase("both empty", "", "", same(0)),
            CountCase("insert at start", "b\nc", "a\nb\nc", Counts(1, 0, 0, 1, 2, 3)),
            CountCase("insert in middle", "a\nc", "a\nb\nc", Counts(1, 0, 0, 1, 2, 3)),
            CountCase("insert at end", "a\nb", "a\nb\nc", Counts(1, 0, 0, 1, 2, 3)),
            CountCase("delete in middle", "a\nb\nc", "a\nc", Counts(0, 1, 0, 1, 3, 2)),
            CountCase("delete one repeated line", "x\nx\nx", "x\nx", Counts(0, 1, 0, 1, 3, 2)),
            CountCase("replace one line", "a\nb\nc", "a\nX\nc", Counts(0, 0, 1, 1, 3, 3)),
            CountCase("replace two lines with three", "a\nb\nc\nd", "a\nX\nY\nZ\nd", Counts(1, 0, 2, 1, 4, 5)),
            CountCase("block moved to the end", "a\nb\nc\nd", "c\nd\na\nb", Counts(2, 2, 0, 2, 4, 4)),
            CountCase("two lines swapped", "a\nb", "b\na", Counts(1, 1, 0, 2, 2, 2)),
            CountCase("trailing newline only on left", "a\nb\n", "a\nb", same(2)),
            CountCase("extra blank last line", "a\nb\n\n", "a\nb", Counts(0, 1, 0, 1, 3, 2)),
            CountCase("crlf versus lf", "a\r\nb\r\nc", "a\nb\nc", same(3)),
            CountCase("cr versus lf", "a\rb\rc\r", "a\nb\nc", same(3)),
            CountCase("mixed endings with one change", "a\r\nb\rc\n", "a\nB\r\nc", Counts(0, 0, 1, 1, 3, 3)),
            CountCase("emoji line changed", "café\n😀 smile\n中文", "café\n😁 smile\n中文", Counts(0, 0, 1, 1, 3, 3)),
            CountCase("precomposed versus combining accent", "caf\u00E9", "cafe\u0301", oneChanged())
        )

        @JvmStatic
        fun ignoreCases(): List<IgnoreCase> = listOf(
            IgnoreCase("leading spaces", "  a", "a", WS, same(1)),
            IgnoreCase("trailing spaces", "a  ", "a", WS, same(1)),
            IgnoreCase("internal run of spaces", "a   b", "a b", WS, same(1)),
            IgnoreCase("internal space removed entirely", "a b", "ab", WS, same(1)),
            IgnoreCase("space difference without option", "a b", "ab", emptyMap(), oneChanged()),
            IgnoreCase("tabs versus spaces", "\ta\tb", "a b", WS, same(1)),
            IgnoreCase("no-break space", "a\u00A0b", "a b", WS, same(1)),
            IgnoreCase("zero-width space is not whitespace", "a\u200Bb", "ab", WS, oneChanged()),
            IgnoreCase("whitespace-only line versus empty", "a\n \t \nb", "a\n\nb", WS, same(3)),
            IgnoreCase("whitespace-only line is still a line", "a\n  \nb", "a\nb", WS, Counts(0, 1, 0, 1, 3, 2)),
            IgnoreCase("ascii case", "Hello World", "hELLO wORLD", IC, same(1)),
            IgnoreCase("case difference without option", "Hello World", "hELLO wORLD", emptyMap(), oneChanged()),
            IgnoreCase("turkish dotted and dotless i", "İstanbul ılık", "istanbul ILIK", IC, same(1)),
            IgnoreCase("sharp s is not folded to ss", "straße", "STRASSE", IC, oneChanged()),
            IgnoreCase("sharp s matches capital sharp s", "straße", "STRAẞE", IC, same(1)),
            IgnoreCase("greek final sigma", "ΟΔΟΣ", "οδος", IC, same(1)),
            IgnoreCase("accents are not ignored", "café", "CAFE", IC, oneChanged()),
            IgnoreCase("whitespace and case combined", "  Hello\tWORLD ", "hello world", BOTH, same(1)),
            IgnoreCase("combined texts with case only", "  Hello\tWORLD ", "hello world", IC, oneChanged()),
            IgnoreCase("combined texts with whitespace only", "  Hello\tWORLD ", "hello world", WS, oneChanged())
        )

        @JvmStatic
        fun wordSpanCases(): List<SpanCase> = listOf(
            SpanCase("word appended", "a b", "a b c", emptyList(), spans(3 to 5)),
            SpanCase("word removed at start", "x y z", "y z", spans(0 to 2), emptyList()),
            SpanCase("punctuation replaced", "a,b", "a;b", spans(1 to 2), spans(1 to 2)),
            SpanCase("identifier with underscore and digit", "var_1 = 10", "var_2 = 10", spans(0 to 5), spans(0 to 5)),
            SpanCase("whitespace run shortened", "a  b", "a b", spans(1 to 3), spans(1 to 2)),
            SpanCase("whitespace run ignored", "a  b", "a b", emptyList(), emptyList(), ignoreWhitespace = true),
            SpanCase("tab replaces space", "a\tb", "a b", spans(1 to 2), spans(1 to 2)),
            SpanCase("case difference highlighted", "Foo bar", "foo bar", spans(0 to 3), spans(0 to 3)),
            SpanCase("case ignored in words", "Foo BAR", "foo bar", emptyList(), emptyList(), ignoreCase = true),
            SpanCase(
                "two separate words",
                "one two three four",
                "one 2 three 4",
                spans(4 to 7, 14 to 18),
                spans(4 to 5, 12 to 13)
            ),
            SpanCase("adjacent words split by spaces", "a b c", "a x y", spans(2 to 3, 4 to 5), spans(2 to 3, 4 to 5)),
            SpanCase("ignored spaces join one span", "a b c", "a x y", spans(2 to 5), spans(2 to 5), ignoreWhitespace = true),
            SpanCase("accented word is one token", "naïve café", "naive café", spans(0 to 5), spans(0 to 5)),
            SpanCase("cjk run is one token", "中文 text", "中国 text", spans(0 to 2), spans(0 to 2)),
            SpanCase("emoji is its own token", "hi 😀", "hi 😁", spans(3 to 5), spans(3 to 5)),
            SpanCase("trailing punctuation added", "end", "end.", emptyList(), spans(3 to 4)),
            SpanCase("whole line replaced", "abc", "xyz", spans(0 to 3), spans(0 to 3))
        )

        @JvmStatic
        fun characterSpanCases(): List<SpanCase> = listOf(
            SpanCase("kitten to sitting", "kitten", "sitting", spans(0 to 1, 4 to 5), spans(0 to 1, 4 to 5, 6 to 7)),
            SpanCase("emoji spans two utf-16 units", "a😀b", "a😁b", spans(1 to 3), spans(1 to 3)),
            SpanCase("emoji deleted", "x😀", "x", spans(1 to 3), emptyList()),
            SpanCase("combining mark removed", "e\u0301", "e", spans(1 to 2), emptyList()),
            SpanCase("case ignored per character", "AbC", "abd", spans(2 to 3), spans(2 to 3), ignoreCase = true),
            SpanCase("ignored whitespace skipped", "a b c", "abd", spans(4 to 5), spans(2 to 3), ignoreWhitespace = true),
            SpanCase("no-break space versus space", "a\u00A0b", "a b", spans(1 to 2), spans(1 to 2)),
            SpanCase("no-break space ignored", "a\u00A0b", "a b", emptyList(), emptyList(), ignoreWhitespace = true),
            SpanCase("dotless i folded", "kılıç", "KILIÇ", emptyList(), emptyList(), ignoreCase = true),
            SpanCase("sharp s versus double s", "ß", "SS", spans(0 to 1), spans(0 to 2), ignoreCase = true),
            SpanCase("greek final sigma folded", "ς", "Σ", emptyList(), emptyList(), ignoreCase = true)
        )

        @JvmStatic
        fun inlineCases(): List<InlineCase> = listOf(
            InlineCase("identical", "a\nb", "a\nb", "  a\n  b"),
            InlineCase("both empty", "", "", ""),
            InlineCase("all added", "", "x\ny", "+ x\n+ y"),
            InlineCase("all removed", "x\ny", "", "- x\n- y", INLINE_VIEW),
            InlineCase("insert at start", "b", "a\nb", "+ a\n  b"),
            InlineCase("crlf change uses lf output", "a\r\nb\r\n", "a\nc\n", "  a\n- b\n+ c"),
            InlineCase("uneven change lists left first", "a\nb\nc", "x", "- a\n- b\n- c\n+ x", INLINE_VIEW),
            InlineCase("ignored case shows left text", "Hello\nX", "hello\nY", "  Hello\n- X\n+ Y", IC),
            InlineCase("ignored whitespace-only line", "a\n  \nb", "a\n\nb", "  a\n    \n  b", WS)
        )
    }
}
