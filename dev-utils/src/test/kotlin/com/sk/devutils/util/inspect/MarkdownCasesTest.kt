package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class MarkdownCasesTest {
    private val tool = MarkdownTool(STUB_RESOURCE)

    @ParameterizedTest(name = "{0}")
    @MethodSource("headingCases")
    fun headingsRenderAtTheirLevel(case: FragmentCase) {
        assertFragments(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("listCases")
    fun orderedUnorderedAndNestedListsRender(case: FragmentCase) {
        assertFragments(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("taskListCases")
    fun taskListItemsRenderTheirState(case: FragmentCase) {
        assertFragments(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tableCases")
    fun gfmTablesRenderWithAlignmentAndInlineFormatting(case: FragmentCase) {
        assertFragments(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("codeCases")
    fun fencedCodeKeepsLanguageClassAndIndentation(case: FragmentCase) {
        assertFragments(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("inlineCases")
    fun strikethroughAutolinksAndImagesRender(case: FragmentCase) {
        assertFragments(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mermaidCases")
    fun mermaidFencePreviewsAsCodeAndExportsAsDiagram(case: MermaidCase) {
        val previewResult = run(case.markdown, MarkdownTool.MODE_PREVIEW)
        val preview = previewOf(previewResult)
        assertTrue(preview.contains("<code class=\"language-mermaid\">${case.escaped}</code></pre></td></tr></table>"), preview)
        assertTrue(preview.contains("Mermaid diagram, shown as code here."), preview)
        assertTrue(preview.contains("bgcolor=\"#f6f8fa\""), preview)
        assertTrue(preview.contains("<font color=\"#57606a\">"), preview)
        assertFalse(preview.contains("class=\"mermaid\""), preview)
        assertFalse(preview.contains("<script"), preview)
        assertTrue(previewResult.warnings.isEmpty(), previewResult.warnings.toString())
        assertEquals("1", previewResult.details[MarkdownTool.DETAIL_MERMAID_BLOCKS])
        val exportResult = run(case.markdown, MarkdownTool.MODE_EXPORT_HTML)
        val exported = String(exportResult.output, Charsets.UTF_8)
        assertTrue(exported.contains("<pre class=\"mermaid\">${case.escaped}</pre>"), exported)
        assertEquals(1, count(exported, STUB_MARKER))
        assertTrue(exportResult.warnings.isEmpty(), exportResult.warnings.toString())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scriptCases")
    fun exportEmbedsTheScriptOnceAfterTheArticle(case: ScriptCase) {
        val result = run(case.markdown, MarkdownTool.MODE_EXPORT_HTML)
        val html = String(result.output, Charsets.UTF_8)
        assertTrue(html.startsWith("<!DOCTYPE html>"), html)
        assertEquals(1, count(html, STUB_MARKER), html)
        assertEquals(case.valid, count(html, "<pre class=\"mermaid\">"), html)
        assertEquals(case.invalid, count(html, "mermaid-fence invalid"), html)
        assertEquals(1, count(html, "securityLevel: \"strict\""), html)
        assertEquals(1, count(html, "mermaid.initialize("), html)
        assertTrue(html.contains("<\\/script>"), html)
        assertEquals(2, count(html, "</script", ignoreCase = true), html)
        assertTrue(html.indexOf(STUB_MARKER) > html.indexOf("</article>"), html)
        assertEquals("true", result.details[MarkdownTool.DETAIL_MERMAID_EMBEDDED])
        assertEquals((case.valid + case.invalid).toString(), result.details[MarkdownTool.DETAIL_MERMAID_BLOCKS])
        assertEquals(case.invalid, result.warnings.size, result.warnings.toString())
    }

    @Test
    fun scriptCloseTagIsEscapedInAnyLetterCase() {
        val target = MarkdownTool(MIXED_CASE_RESOURCE)
        val result = target.run(request("```mermaid\ngraph TD\n  A --> B\n```\n", MarkdownTool.MODE_EXPORT_HTML))
        val html = String(result.output, Charsets.UTF_8)
        assertEquals(1, count(html, "MIXED_CASE_STUB"), html)
        assertEquals(3, count(html, "<\\/script"), html)
        assertEquals(2, count(html, "</script", ignoreCase = true), html)
        assertTrue(result.warnings.isEmpty(), result.warnings.toString())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("noScriptCases")
    fun exportOmitsTheScriptWithoutValidMermaid(case: NoScriptCase) {
        val result = run(case.markdown, MarkdownTool.MODE_EXPORT_HTML)
        val html = String(result.output, Charsets.UTF_8)
        assertTrue(html.startsWith("<!DOCTYPE html>"), html)
        assertTrue(html.endsWith("</body>\n</html>\n"), html)
        assertFalse(html.contains("<script"), html)
        assertFalse(html.contains("securityLevel"), html)
        assertFalse(html.contains(STUB_MARKER), html)
        assertFalse(html.contains("<pre class=\"mermaid\">"), html)
        assertEquals("false", result.details[MarkdownTool.DETAIL_MERMAID_EMBEDDED])
        assertEquals(case.malformed, result.warnings.size, result.warnings.toString())
        assertTrue(result.warnings.none { it.contains(MarkdownTool.MERMAID_RESOURCE) || it.contains(STUB_RESOURCE) })
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("missingScriptCases")
    fun missingScriptExportStaysValidAndWarns(case: MissingScriptCase) {
        val result = MarkdownTool(case.resource).run(request(case.markdown, MarkdownTool.MODE_EXPORT_HTML))
        val html = String(result.output, Charsets.UTF_8)
        assertTrue(html.startsWith("<!DOCTYPE html>"), html)
        assertTrue(html.endsWith("</article>\n</body>\n</html>\n"), html)
        assertTrue(html.contains("<h1>Doc</h1>"), html)
        assertTrue(html.contains("<div class=\"mermaid-fence\"><div class=\"mermaid-caption\">"), html)
        assertTrue(html.contains("Mermaid diagram shown as code because the bundled Mermaid script is not present."), html)
        assertTrue(html.contains("<code class=\"language-mermaid\">graph TD\n  A --&gt; B\n</code>"), html)
        assertFalse(html.contains("<script"), html)
        assertFalse(html.contains("<pre class=\"mermaid\">"), html)
        assertEquals(count(html, "<div"), count(html, "</div>"), html)
        assertEquals(count(html, "<pre"), count(html, "</pre>"), html)
        assertEquals(count(html, "<code"), count(html, "</code>"), html)
        assertEquals("false", result.details[MarkdownTool.DETAIL_MERMAID_EMBEDDED])
        assertEquals(case.malformed + 1, result.warnings.size, result.warnings.toString())
        val missing = result.warnings.last()
        assertTrue(missing.contains(case.resource), missing)
        assertTrue(missing.contains("Remediation"), missing)
        assertEquals(case.malformed, result.warnings.count { it.contains("looks malformed") })
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedCases")
    fun malformedMermaidWarnsAndRenderingContinues(case: MalformedCase) {
        val markdown = "# Top\n\n```mermaid\n${case.source}\n```\n\nAfter paragraph\n\n## Tail\n"
        val result = run(markdown, MarkdownTool.MODE_EXPORT_HTML)
        val warning = result.warnings.single()
        assertTrue(warning.contains("The Mermaid block at line 3 looks malformed because"), warning)
        assertTrue(warning.contains(case.reason), warning)
        assertTrue(warning.contains("Remediation"), warning)
        assertEquals("1", result.details[MarkdownTool.DETAIL_MALFORMED_MERMAID])
        val html = String(result.output, Charsets.UTF_8)
        assertTrue(html.contains("<div class=\"mermaid-fence invalid\">"), html)
        assertTrue(html.contains("Malformed Mermaid diagram at line 3: "), html)
        assertTrue(html.contains("<p>After paragraph</p>"), html)
        assertTrue(html.contains("<h2>Tail</h2>"), html)
        assertFalse(html.contains("<script"), html)
        val preview = previewOf(result)
        assertTrue(preview.contains("<font color=\"#cf222e\"><b>Malformed Mermaid diagram at line 3: "), preview)
        assertTrue(preview.contains("<p>After paragraph</p>"), preview)
        assertTrue(preview.contains("<h2>Tail</h2>"), preview)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("orderCases")
    fun malformedWarningsNameOpeningLinesInOrder(case: OrderCase) {
        val result = run(case.lines.joinToString(case.separator), MarkdownTool.MODE_EXPORT_HTML)
        val lines = result.warnings.map { LINE_NUMBER.find(it)!!.groupValues[1].toInt() }
        assertEquals(case.expected, lines, result.warnings.toString())
        assertEquals(case.expected.size.toString(), result.details[MarkdownTool.DETAIL_MALFORMED_MERMAID])
        val html = String(result.output, Charsets.UTF_8)
        assertEquals(case.valid, count(html, "<pre class=\"mermaid\">"), html)
        assertEquals(case.expected.size, count(html, "mermaid-fence invalid"), html)
        assertTrue(html.contains("<p>End</p>"), html)
        assertEquals(if (case.valid > 0) 1 else 0, count(html, STUB_MARKER), html)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rawHtmlCases")
    fun rawHtmlIsEscapedInBothModes(case: RawHtmlCase) {
        for (mode in MarkdownTool.MODES) {
            val html = render(case.markdown, mode)
            assertFalse(html.contains(case.forbidden), "$mode\n$html")
            assertTrue(html.contains(case.escaped), "$mode\n$html")
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("linkCases")
    fun unsafeLinkHrefsAreRemovedAndSafeOnesKept(case: LinkCase) {
        for (mode in MarkdownTool.MODES) {
            val html = render(case.markdown, mode)
            if (case.href == null) {
                assertFalse(html.contains("href=", ignoreCase = true), "$mode\n$html")
                assertFalse(html.contains("<a "), "$mode\n$html")
            } else {
                assertTrue(html.contains("<a href=\"${case.href}\">"), "$mode\n$html")
            }
        }
    }

    private fun assertFragments(case: FragmentCase) {
        for (mode in case.modes) {
            val html = render(case.markdown, mode)
            val flat = compact(html)
            case.present.forEach { assertTrue(if ('\n' in it) html.contains(it) else flat.contains(it), "$mode missing $it\n$html") }
            case.absent.forEach { assertFalse(html.contains(it) || flat.contains(it), "$mode unexpected $it\n$html") }
            case.patterns.forEach { assertTrue(Regex(it).containsMatchIn(flat), "$mode no match for $it\n$html") }
        }
    }

    private fun render(markdown: String, mode: String): String {
        val result = run(markdown, mode)
        return if (mode == MarkdownTool.MODE_PREVIEW) previewOf(result) else String(result.output, Charsets.UTF_8)
    }

    private fun run(markdown: String, mode: String): UtilityResult = tool.run(request(markdown, mode))

    private fun request(markdown: String, mode: String): UtilityRequest = UtilityRequest(
        markdown.toByteArray(Charsets.UTF_8),
        null,
        mapOf(MarkdownTool.OPTION_MODE to mode),
        Charsets.UTF_8,
        CancellationToken.NEVER,
        ProgressSink.IGNORED
    )

    private fun previewOf(result: UtilityResult): String = (result.preview as PreviewModel.HtmlDocument).html

    private fun compact(html: String): String = html.lines().joinToString("") { it.trim() }

    private fun count(text: String, fragment: String, ignoreCase: Boolean = false): Int {
        val options = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
        return Regex(Regex.escape(fragment), options).findAll(text).count()
    }

    class FragmentCase(
        private val label: String,
        val markdown: String,
        val present: List<String>,
        val absent: List<String> = emptyList(),
        val patterns: List<String> = emptyList(),
        val modes: List<String> = MarkdownTool.MODES
    ) {
        override fun toString(): String = label
    }

    class MermaidCase(private val label: String, val markdown: String, val escaped: String) {
        override fun toString(): String = label
    }

    class ScriptCase(private val label: String, val markdown: String, val valid: Int, val invalid: Int) {
        override fun toString(): String = label
    }

    class NoScriptCase(private val label: String, val markdown: String, val malformed: Int) {
        override fun toString(): String = label
    }

    class MissingScriptCase(private val label: String, val resource: String, val markdown: String, val malformed: Int) {
        override fun toString(): String = label
    }

    class MalformedCase(private val label: String, val source: String, val reason: String) {
        override fun toString(): String = label
    }

    class OrderCase(
        private val label: String,
        val lines: List<String>,
        val expected: List<Int>,
        val valid: Int,
        val separator: String = "\n"
    ) {
        override fun toString(): String = label
    }

    class RawHtmlCase(private val label: String, val markdown: String, val forbidden: String, val escaped: String) {
        override fun toString(): String = label
    }

    class LinkCase(private val label: String, val markdown: String, val href: String?) {
        override fun toString(): String = label
    }

    companion object {
        private const val STUB_RESOURCE = "/markdown/mermaid-test-stub.js"
        private const val MIXED_CASE_RESOURCE = "/markdown/mermaid-mixed-case-stub.js"
        private const val BLANK_RESOURCE = "/markdown/mermaid-blank-stub.js"
        private const val ABSENT_RESOURCE = "/markdown/absent.js"
        private const val STUB_MARKER = "MERMAID_TEST_STUB"
        private const val VALID_FENCE = "```mermaid\ngraph TD\n  A --> B\n```\n"
        private val PREVIEW = listOf(MarkdownTool.MODE_PREVIEW)
        private val EXPORT = listOf(MarkdownTool.MODE_EXPORT_HTML)
        private val LINE_NUMBER = Regex("at line (\\d+)")
        private val ORDER_A = listOf(
            "```mermaid", "graph TD", "  A[x", "```", "",
            "```mermaid", "sequenceDiagram", "```", "",
            "```mermaid", "nope", "```", "", "End"
        )

        @JvmStatic
        fun headingCases(): List<FragmentCase> = listOf(
            FragmentCase("atx h1", "# One", listOf("<h1>One</h1>")),
            FragmentCase("atx h2", "## Two", listOf("<h2>Two</h2>")),
            FragmentCase("atx h3", "### Three", listOf("<h3>Three</h3>")),
            FragmentCase("atx h4", "#### Four", listOf("<h4>Four</h4>")),
            FragmentCase("atx h5", "##### Five", listOf("<h5>Five</h5>")),
            FragmentCase("atx h6", "###### Six", listOf("<h6>Six</h6>")),
            FragmentCase("closing hashes", "## Closed ##", listOf("<h2>Closed</h2>")),
            FragmentCase("indented up to three spaces", "   ## Indented", listOf("<h2>Indented</h2>")),
            FragmentCase("setext h1", "Title\n=====", listOf("<h1>Title</h1>")),
            FragmentCase("setext h2", "Sub\n---", listOf("<h2>Sub</h2>")),
            FragmentCase(
                "inline formatting",
                "### With *em* and `code`",
                listOf("<h3>With <em>em</em> and <code>code</code></h3>")
            ),
            FragmentCase("escaped text", "# a < b & c", listOf("<h1>a &lt; b &amp; c</h1>")),
            FragmentCase("missing space is a paragraph", "#NoSpace", listOf("<p>#NoSpace</p>"), listOf("<h1>")),
            FragmentCase("seven hashes is a paragraph", "####### Seven", listOf("<p>####### Seven</p>"), listOf("<h6>", "<h1>")),
            FragmentCase(
                "sequence of levels",
                "# A\n\n## B\n\n### C",
                listOf("<h1>A</h1><h2>B</h2><h3>C</h3>")
            )
        )

        @JvmStatic
        fun listCases(): List<FragmentCase> = listOf(
            FragmentCase("dash bullets", "- a\n- b", listOf("<ul><li>a</li><li>b</li></ul>")),
            FragmentCase("star bullets", "* a\n* b", listOf("<ul><li>a</li><li>b</li></ul>")),
            FragmentCase("plus bullets", "+ a\n+ b", listOf("<ul><li>a</li><li>b</li></ul>")),
            FragmentCase("ordered", "1. one\n2. two", listOf("<ol><li>one</li><li>two</li></ol>")),
            FragmentCase("ordered start", "3. three\n4. four", listOf("<ol start=\"3\"><li>three</li><li>four</li></ol>")),
            FragmentCase("paren delimiter", "1) one\n2) two", listOf("<ol><li>one</li><li>two</li></ol>")),
            FragmentCase(
                "nested bullets",
                "- a\n  - b\n    - c",
                listOf("<ul><li>a<ul><li>b<ul><li>c</li></ul></li></ul></li></ul>")
            ),
            FragmentCase(
                "bullets inside ordered",
                "1. one\n   - sub\n2. two",
                listOf("<ol><li>one<ul><li>sub</li></ul></li><li>two</li></ol>")
            ),
            FragmentCase(
                "ordered inside bullets",
                "- a\n  1. x\n  2. y",
                listOf("<ul><li>a<ol><li>x</li><li>y</li></ol></li></ul>")
            ),
            FragmentCase(
                "inline formatting in items",
                "- **bold** and [link](https://example.org)",
                listOf("<li><strong>bold</strong> and <a href=\"https://example.org\">link</a></li>")
            )
        )

        @JvmStatic
        fun taskListCases(): List<FragmentCase> = listOf(
            FragmentCase(
                "done item",
                "- [x] done",
                listOf("[x]&nbsp;done"),
                listOf("<input"),
                listOf("""<li[^>]*class="[^"]*task-list-item[^"]*"[^>]*>\[x\]&nbsp;done</li>"""),
                PREVIEW
            ),
            FragmentCase("uppercase done item", "- [X] done", listOf("[x]&nbsp;done"), listOf("<input"), modes = PREVIEW),
            FragmentCase(
                "open item",
                "- [ ] open",
                listOf("[&nbsp;&nbsp;]&nbsp;open"),
                listOf("<input", "[x]"),
                modes = PREVIEW
            ),
            FragmentCase(
                "mixed with plain item",
                "- [x] a\n- [ ] b\n- c",
                listOf("[x]&nbsp;a", "[&nbsp;&nbsp;]&nbsp;b", "<li>c</li>"),
                modes = PREVIEW
            ),
            FragmentCase(
                "nested task items",
                "- [ ] parent\n  - [x] child",
                listOf("[&nbsp;&nbsp;]&nbsp;parent", "[x]&nbsp;child"),
                modes = PREVIEW
            ),
            FragmentCase(
                "marker outside a list",
                "[x] plain",
                listOf("<p>[x] plain</p>"),
                listOf("class=\"task-list-item", "<input"),
                modes = MarkdownTool.MODES
            ),
            FragmentCase(
                "export done checkbox",
                "- [x] done",
                emptyList(),
                listOf("[x]&nbsp;"),
                listOf("""<input type="checkbox"[^>]*checked="checked"[^>]*/?>(?:&nbsp;)?\s*done"""),
                EXPORT
            ),
            FragmentCase(
                "export open checkbox",
                "- [ ] open",
                emptyList(),
                listOf("checked=\"checked\""),
                listOf("""<input type="checkbox"[^>]*/?>(?:&nbsp;)?\s*open"""),
                EXPORT
            )
        )

        @JvmStatic
        fun tableCases(): List<FragmentCase> = listOf(
            FragmentCase(
                "basic table",
                "| Name | Value |\n|------|-------|\n| a | 1 |",
                listOf("<thead><tr><th>Name</th><th>Value</th></tr></thead>", "<tbody><tr><td>a</td><td>1</td></tr></tbody>")
            ),
            FragmentCase(
                "column alignment",
                "| Left | Center | Right |\n|:-----|:------:|------:|\n| l | c | r |",
                emptyList(),
                patterns = listOf(
                    """<th[^>]*align="left"[^>]*>Left</th>""",
                    """<th[^>]*align="center"[^>]*>Center</th>""",
                    """<th[^>]*align="right"[^>]*>Right</th>""",
                    """<td[^>]*align="left"[^>]*>l</td>""",
                    """<td[^>]*align="center"[^>]*>c</td>""",
                    """<td[^>]*align="right"[^>]*>r</td>"""
                )
            ),
            FragmentCase(
                "inline formatting in cells",
                "| A | B | C | D |\n|---|---|---|---|\n| **b** | `c` | [l](https://example.org) | *i* |",
                listOf(
                    "<td><strong>b</strong></td>",
                    "<td><code>c</code></td>",
                    "<td><a href=\"https://example.org\">l</a></td>",
                    "<td><em>i</em></td>"
                )
            ),
            FragmentCase(
                "strikethrough in preview cell",
                "| A |\n|---|\n| ~~s~~ |",
                listOf("<td><s>s</s></td>"),
                modes = PREVIEW
            ),
            FragmentCase(
                "preview table attributes",
                "| A |\n|---|\n| 1 |",
                listOf("<table border=\"1\" cellspacing=\"0\" cellpadding=\"4\">"),
                modes = PREVIEW
            ),
            FragmentCase("export plain table", "| A |\n|---|\n| 1 |", listOf("<table><thead>"), listOf("border=\"1\""), modes = EXPORT),
            FragmentCase(
                "without outer pipes",
                "a | b\n---|---\n1 | 2",
                listOf("<tr><th>a</th><th>b</th></tr>", "<tr><td>1</td><td>2</td></tr>")
            ),
            FragmentCase(
                "multiple body rows",
                "| h |\n|---|\n| r1 |\n| r2 |",
                listOf("<tr><td>r1</td></tr><tr><td>r2</td></tr>")
            ),
            FragmentCase(
                "missing cells appended",
                "| a | b |\n|---|---|\n| 1 |",
                listOf("<tr><td>1</td><td></td></tr>")
            ),
            FragmentCase(
                "extra cells discarded",
                "| a | b |\n|---|---|\n| 1 | 2 | 3 |",
                listOf("<tr><td>1</td><td>2</td></tr>"),
                listOf("<td>3</td>")
            ),
            FragmentCase(
                "separator column mismatch is not a table",
                "| a | b |\n|---|---|---|\n| 1 | 2 |",
                emptyList(),
                listOf("<thead>", "<td>")
            )
        )

        @JvmStatic
        fun codeCases(): List<FragmentCase> = listOf(
            FragmentCase(
                "language class and indentation",
                "```kotlin\nfun a() {\n    return 1\n}\n```",
                listOf("<pre><code class=\"language-kotlin\">fun a() {\n    return 1\n}\n</code></pre>")
            ),
            FragmentCase(
                "tilde fence keeps tabs",
                "~~~python\ndef f():\n\tpass\n~~~",
                listOf("<code class=\"language-python\">def f():\n\tpass\n</code>")
            ),
            FragmentCase(
                "first info word is the language",
                "```js title=x\nlet a = 1\n```",
                listOf("<code class=\"language-js\">let a = 1\n</code>")
            ),
            FragmentCase("no language", "```\nplain\n```", listOf("<pre><code>plain\n</code></pre>"), listOf("language-")),
            FragmentCase(
                "markup is escaped",
                "```html\n<div>&amp;</div>\n```",
                listOf("<code class=\"language-html\">&lt;div&gt;&amp;amp;&lt;/div&gt;\n</code>"),
                listOf("<div>&amp;</div>")
            ),
            FragmentCase(
                "leading indentation preserved",
                "```yaml\n  key:\n    - item\n```",
                listOf("<code class=\"language-yaml\">  key:\n    - item\n</code>")
            ),
            FragmentCase(
                "longer fence holds backticks",
                "````md\n```\ninner\n```\n````",
                listOf("<code class=\"language-md\">```\ninner\n```\n</code>")
            ),
            FragmentCase(
                "indented code block",
                "    indented();\n      deeper();",
                listOf("<pre><code>indented();\n  deeper();\n</code></pre>")
            ),
            FragmentCase(
                "mermaid prefix is not mermaid",
                "```mermaidx\ngraph TD\n```",
                listOf("<pre><code class=\"language-mermaidx\">graph TD\n</code></pre>"),
                listOf("class=\"mermaid-fence", "class=\"mermaid\"", "bgcolor")
            )
        )

        @JvmStatic
        fun inlineCases(): List<FragmentCase> = listOf(
            FragmentCase("preview strikethrough", "~~gone~~", listOf("<p><s>gone</s></p>"), listOf("<del>"), modes = PREVIEW),
            FragmentCase("export strikethrough", "~~gone~~", listOf("<p><del>gone</del></p>"), listOf("<s>"), modes = EXPORT),
            FragmentCase("strikethrough mid sentence", "a ~~b c~~ d", listOf("a <s>b c</s> d"), modes = PREVIEW),
            FragmentCase("strikethrough in heading", "## ~~old~~ new", listOf("<h2><s>old</s> new</h2>"), modes = PREVIEW),
            FragmentCase("unclosed strikethrough", "~~open", listOf("<p>~~open</p>"), listOf("<s>", "<del>")),
            FragmentCase(
                "bare url autolink",
                "see https://example.org/path now",
                listOf("see <a href=\"https://example.org/path\">https://example.org/path</a> now")
            ),
            FragmentCase(
                "angle bracket autolink",
                "<https://example.org>",
                listOf("<a href=\"https://example.org\">https://example.org</a>")
            ),
            FragmentCase(
                "trailing period excluded",
                "Visit https://example.org.",
                listOf("<a href=\"https://example.org\">https://example.org</a>.")
            ),
            FragmentCase("email autolink", "mail a@example.org", listOf("<a href=\"mailto:a@example.org\">a@example.org</a>")),
            FragmentCase(
                "image placeholder",
                "![logo](http://example.com/a.png)",
                listOf("<i>[image: logo]</i>"),
                listOf("<img", "example.com"),
                modes = PREVIEW
            ),
            FragmentCase("empty alt placeholder", "![](http://example.com/a.png)", listOf("<i>[image: ]</i>"), listOf("<img"), modes = PREVIEW),
            FragmentCase("alt text is escaped", "![a<b](x.png)", listOf("<i>[image: a&lt;b]</i>"), listOf("<img"), modes = PREVIEW),
            FragmentCase(
                "reference image placeholder",
                "![ref img][r]\n\n[r]: http://example.com/r.png",
                listOf("<i>[image: ref img]</i>"),
                listOf("<img", "example.com"),
                modes = PREVIEW
            ),
            FragmentCase(
                "export keeps images",
                "![logo](http://example.com/a.png)",
                emptyList(),
                listOf("[image: logo]"),
                listOf("""<img src="http://example.com/a.png" alt="logo"\s*/?>"""),
                EXPORT
            )
        )

        @JvmStatic
        fun mermaidCases(): List<MermaidCase> = listOf(
            MermaidCase("flowchart arrows", "```mermaid\ngraph TD\n  A --> B\n```", "graph TD\n  A --&gt; B\n"),
            MermaidCase(
                "markup in messages",
                "```mermaid\nsequenceDiagram\n  Alice->>Bob: <b>hi</b>\n```",
                "sequenceDiagram\n  Alice-&gt;&gt;Bob: &lt;b&gt;hi&lt;/b&gt;\n"
            ),
            MermaidCase(
                "quotes and ampersand",
                "```mermaid\ngraph LR\n  A[\"x & y\"] --> B\n```",
                "graph LR\n  A[&quot;x &amp; y&quot;] --&gt; B\n"
            ),
            MermaidCase("uppercase info", "```Mermaid\npie\n  \"a\" : 1\n```", "pie\n  &quot;a&quot; : 1\n"),
            MermaidCase("info with attributes", "```mermaid theme=dark\ngantt\n  title Plan\n```", "gantt\n  title Plan\n"),
            MermaidCase("tilde fence", "~~~mermaid\nclassDiagram\n  A <|-- B\n~~~", "classDiagram\n  A &lt;|-- B\n"),
            MermaidCase(
                "indentation preserved",
                "Intro\n\n```mermaid\nstateDiagram-v2\n    [*] --> S1\n```\n\nOutro",
                "stateDiagram-v2\n    [*] --&gt; S1\n"
            )
        )

        @JvmStatic
        fun scriptCases(): List<ScriptCase> = listOf(
            ScriptCase("one diagram", "# Doc\n\n$VALID_FENCE", 1, 0),
            ScriptCase(
                "three diagrams",
                "$VALID_FENCE\n```mermaid\nsequenceDiagram\n  A->>B: hi\n```\n\n```mermaid\npie\n  \"a\" : 1\n```\n",
                3,
                0
            ),
            ScriptCase("diagram and malformed block", "$VALID_FENCE\n```mermaid\nnope\n```\n", 1, 1),
            ScriptCase(
                "diagram among other content",
                "# Doc\n\n| A |\n|---|\n| 1 |\n\n```kotlin\nval x = 1\n```\n\n$VALID_FENCE\n- item\n",
                1,
                0
            ),
            ScriptCase(
                "two diagrams and two malformed",
                "$VALID_FENCE\n```mermaid\ngraph TD\n  A[x\n```\n\n$VALID_FENCE\n```mermaid\n%% only\n```\n",
                2,
                2
            )
        )

        @JvmStatic
        fun noScriptCases(): List<NoScriptCase> = listOf(
            NoScriptCase("empty document", "", 0),
            NoScriptCase("plain text", "Just text", 0),
            NoScriptCase("kotlin fence only", "```kotlin\nval x = 1\n```", 0),
            NoScriptCase("mermaid prefix info", "```mermaidx\ngraph TD\n```", 0),
            NoScriptCase("mermaid code span", "Use `mermaid` fences", 0),
            NoScriptCase("only malformed block", "```mermaid\nnope\n```", 1),
            NoScriptCase("two malformed blocks", "```mermaid\nnope\n```\n\n```mermaid\npie\n  \"a : 1\n```", 2)
        )

        @JvmStatic
        fun missingScriptCases(): List<MissingScriptCase> = listOf(
            MissingScriptCase("absent resource", ABSENT_RESOURCE, "# Doc\n\n$VALID_FENCE", 0),
            MissingScriptCase("blank resource", BLANK_RESOURCE, "# Doc\n\n$VALID_FENCE", 0),
            MissingScriptCase("absent resource with malformed", ABSENT_RESOURCE, "# Doc\n\n$VALID_FENCE\n```mermaid\nnope\n```\n", 1),
            MissingScriptCase("blank resource with malformed", BLANK_RESOURCE, "# Doc\n\n$VALID_FENCE\n```mermaid\nnope\n```\n", 1)
        )

        @JvmStatic
        fun malformedCases(): List<MalformedCase> = listOf(
            MalformedCase("unknown type", "graphs TD\n  A --> B", "unknown diagram type \"graphs\""),
            MalformedCase("unknown single word", "foo", "unknown diagram type \"foo\""),
            MalformedCase("empty block", "", "the block is empty"),
            MalformedCase("comment only", "%% note", "the block is empty"),
            MalformedCase("front matter only", "---\ntitle: x\n---", "the block is empty"),
            MalformedCase("flowchart unclosed bracket", "flowchart LR\n  A[open --> B", "the bracket \"[\" is not closed"),
            MalformedCase(
                "flowchart mismatched bracket",
                "graph TD\n  A(x] --> B",
                "the closing bracket \"]\" does not match the opening bracket \"(\""
            ),
            MalformedCase("flowchart unclosed quote", "graph TD\n  A[\"x] --> B", "a double quote is not closed"),
            MalformedCase("class unclosed brace", "classDiagram\n  class Animal {\n    +name", "the bracket \"{\" is not closed"),
            MalformedCase(
                "class mismatched bracket",
                "classDiagram\n  class A {\n    +run(]\n  }",
                "the closing bracket \"]\" does not match the opening bracket \"(\""
            ),
            MalformedCase("state unclosed brace", "stateDiagram-v2\n  state S {\n    [*] --> A", "the bracket \"{\" is not closed"),
            MalformedCase("state unclosed quote", "stateDiagram\n  S : \"open", "a double quote is not closed"),
            MalformedCase(
                "er unclosed entity",
                "erDiagram\n  CUSTOMER ||--o{ ORDER : places\n  CUSTOMER {\n    string name",
                "the bracket \"{\" is not closed"
            ),
            MalformedCase("er unclosed quote", "erDiagram\n  A ||--|{ B : \"has", "a double quote is not closed"),
            MalformedCase("pie unclosed quote", "pie title Pets\n  \"Dogs : 3", "a double quote is not closed")
        )

        @JvmStatic
        fun orderCases(): List<OrderCase> = listOf(
            OrderCase("leading malformed blocks", ORDER_A, listOf(1, 10), 1),
            OrderCase("crlf line endings", ORDER_A, listOf(1, 10), 1, "\r\n"),
            OrderCase(
                "malformed blocks after content",
                listOf(
                    "# Head", "", "Text", "",
                    "```mermaid", "pie", "  \"a : 1", "```", "",
                    "- item", "",
                    "```mermaid", "classDiagram", "  class A {", "```", "",
                    "```mermaid", "erDiagram", "  A ||--o{ B : has", "```", "",
                    "```mermaid", "flowchart LR", "  A(x] --> B", "```", "", "End"
                ),
                listOf(5, 12, 22),
                1
            ),
            OrderCase(
                "tilde and uppercase fences",
                listOf(
                    "~~~Mermaid", "unknown", "~~~", "",
                    "```mermaid", "graph TD", "  A --> B", "```", "",
                    "```MERMAID", "stateDiagram", "  state S {", "```", "", "End"
                ),
                listOf(1, 10),
                1
            ),
            OrderCase(
                "all malformed",
                listOf("```mermaid", "x", "```", "", "```mermaid", "y", "```", "", "```mermaid", "z", "```", "", "End"),
                listOf(1, 5, 9),
                0
            )
        )

        @JvmStatic
        fun rawHtmlCases(): List<RawHtmlCase> = listOf(
            RawHtmlCase("script block", "<script>alert(1)</script>", "<script>alert", "&lt;script&gt;alert(1)&lt;/script&gt;"),
            RawHtmlCase("inline script", "Hello <script>alert(1)</script> world", "<script>alert", "&lt;script&gt;alert(1)"),
            RawHtmlCase("img onerror block", "<img src=x onerror=alert(1)>", "<img src=x", "&lt;img src=x onerror=alert(1)&gt;"),
            RawHtmlCase("inline img onerror", "Text <img src=\"x\" onerror=\"alert(1)\"> more", "<img src=\"x\"", "&lt;img src="),
            RawHtmlCase("iframe block", "<iframe src=\"https://evil.example\"></iframe>", "<iframe", "&lt;iframe"),
            RawHtmlCase("inline anchor", "Go <a href=\"javascript:alert(1)\">x</a>", "<a href=\"javascript", "&lt;a href="),
            RawHtmlCase("svg onload", "<svg onload=alert(1)>", "<svg", "&lt;svg onload=alert(1)&gt;"),
            RawHtmlCase("div onclick", "<div onclick=\"steal()\">x</div>", "<div onclick", "&lt;div onclick="),
            RawHtmlCase("style block", "<style>body { display: none }</style>", "<style>body { display", "&lt;style&gt;body"),
            RawHtmlCase("object block", "<object data=\"x.swf\"></object>", "<object", "&lt;object"),
            RawHtmlCase("html comment", "<!-- secret -->", "<!-- secret", "&lt;!-- secret --&gt;")
        )

        @JvmStatic
        fun linkCases(): List<LinkCase> = listOf(
            LinkCase("javascript", "[click](javascript:alert(1))", null),
            LinkCase("mixed case javascript", "[click](JavaScript:alert(1))", null),
            LinkCase("vbscript", "[click](vbscript:msgbox(1))", null),
            LinkCase("html data url", "[click](data:text/html;base64,PHNjcmlwdD4=)", null),
            LinkCase("svg data url", "[click](data:image/svg+xml;base64,PHN2Zz4=)", null),
            LinkCase("pointy destination", "[click](<javascript:alert(1)>)", null),
            LinkCase("angle autolink", "<javascript:alert(1)>", null),
            LinkCase("reference definition", "[click][r]\n\n[r]: javascript:alert(1)", null),
            LinkCase("https", "[click](https://example.org/a)", "https://example.org/a"),
            LinkCase("png data url", "[click](data:image/png;base64,iVBORw0)", "data:image/png;base64,iVBORw0"),
            LinkCase("jpeg data url", "[click](data:image/jpeg;base64,AAAA)", "data:image/jpeg;base64,AAAA"),
            LinkCase("mailto", "[click](mailto:a@example.org)", "mailto:a@example.org"),
            LinkCase("relative path", "[click](/relative/path)", "/relative/path")
        )
    }
}
