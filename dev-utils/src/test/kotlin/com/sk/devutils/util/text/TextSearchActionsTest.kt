package com.sk.devutils.util.text

import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TextSearchActionsTest {

    private val catalog = TextSearchActions.catalog()
    private val runner = TextActionRunner()

    private fun run(id: String, input: String, params: Map<String, String>, selection: IntRange? = null): TextRunOutcome =
        runner.run(assertNotNull(catalog.find(id), id), input, selection, params)

    private fun output(id: String, input: String, params: Map<String, String>, selection: IntRange? = null): String =
        assertIs<TextRunOutcome.Completed>(run(id, input, params, selection)).output

    @Test
    fun `replace all supports groups and case modifiers in regex mode`() {
        val result = output(
            "search.replace.all", "hello world",
            mapOf("pattern" to "(\\w+) (\\w+)", "mode" to "regex", "replacement" to "\\U$1\\E \\L$2\\E-\\1")
        )
        assertEquals("HELLO world-hello", result)
    }

    @Test
    fun `extended mode unescapes search and replacement`() {
        val result = output(
            "search.replace.all", "a,b", mapOf("pattern" to ",", "mode" to "extended", "replacement" to "\\t\\x41\\n")
        )
        assertEquals("a\tA\nb", result)
    }

    @Test
    fun `literal replace with identical term leaves input unchanged`() {
        val input = "a.b a.b\nA.B"
        val params = mapOf("pattern" to "a.b", "replacement" to "a.b")
        assertEquals(input, output("search.replace.all", input, params))
    }

    @Test
    fun `find all lists line column and line text`() {
        val result = output("search.find.all", "one\ntwo one", mapOf("pattern" to "one"))
        assertEquals("Find All: 2 matches\n1:1\tone\n2:5\ttwo one", result)
    }

    @Test
    fun `invalid regex reports position and whole word option applies`() {
        val outcome = run("search.replace.all", "abc", mapOf("pattern" to "a(b", "mode" to "regex"))
        assertIs<TextRunOutcome.InvalidRegex>(outcome)
        assertEquals("1 match", output("search.count", "cat concat", mapOf("pattern" to "cat", "wholeWord" to "true")).substringAfter(": ").substringBefore('\n'))
    }

    @Test
    fun `find next wraps and find previous goes backwards`() {
        val params = mapOf("pattern" to "x")
        assertTrue(output("search.find.next", "x.x", params + ("from" to "1")).contains("offset 2-3"))
        assertTrue(output("search.find.next", "x.y", params + ("from" to "1")).contains("offset 0-1"))
        assertTrue(output("search.find.previous", "x.x", params + ("from" to "2")).contains("offset 0-1"))
    }

    @Test
    fun `line filters, extraction and statistics`() {
        val input = "apple 12\nbanana\ncherry 3.5\n"
        assertEquals("banana\n", output("extract.lines.delete.matching", input, mapOf("pattern" to "\\d", "mode" to "regex")))
        assertEquals("banana", output("extract.lines.copy.nonmatching", input, mapOf("pattern" to "\\d", "mode" to "regex")))
        assertEquals("12\n3.5", output("extract.numbers", input, emptyMap()))
        assertEquals("a@b.io", output("extract.emails", "mail a@b.io.", emptyMap()))
        assertTrue(output("stats.all", input, emptyMap()).contains("Lines: 3"))
        assertTrue(output("stats.all", "a b", emptyMap()).contains("1\ta\n1\tb"))
        val statistics = catalog.byGroup(TextActionGroup.STATISTICS)
        assertEquals(listOf("Statistics"), statistics.map { it.name })
    }

    @Test
    fun `column insert numbers lines and marks remove lines`() {
        assertEquals("1a\n2b", output("select.column.insert", "a\nb", emptyMap()))
        assertEquals("a\nc", output("marks.remove.marked", "a\nb\nc", mapOf("marks" to "2")))
    }

    @Test
    fun `selections find brackets and words`() {
        assertEquals(1..<4, TextSelections.selectBetweenBrackets("(abc)", 2))
        assertEquals(4, TextSelections.matchBrace("(abc)", 0))
        assertEquals(0..<3, TextSelections.selectWord("abc def", 1))
    }

    @Test
    fun `background runner cancels a running job`() {
        TextBackgroundRunner().use { background ->
            val job = background.submit { token ->
                while (!token.cancelled) Thread.sleep(5)
                "stopped"
            }
            job.cancel()
            assertEquals("stopped", job.future.get(5, TimeUnit.SECONDS))
            assertEquals(TextJobState.CANCELLED, job.state)
        }
    }
}
