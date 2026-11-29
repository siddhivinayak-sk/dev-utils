package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkdownToolTest {
    private val tool = MarkdownTool(STUB_RESOURCE)

    private val document = """
        # Release notes

        | Name | Value |
        |------|-------|
        | a    | 1     |

        - [x] done item
        - [ ] open item

        ```kotlin
        val x = 1 < 2
        ```

        ```mermaid
        graph TD
          A[Start] --> B{Ok?}
        ```

        <script>alert(1)</script>

        [bad](javascript:alert(1)) ~~gone~~ ![logo](http://example.com/logo.png)
    """.trimIndent()

    private fun request(
        text: String,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ): UtilityRequest = UtilityRequest(text.toByteArray(), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun exported(target: MarkdownTool, text: String): UtilityResult =
        target.run(request(text, mapOf(MarkdownTool.OPTION_MODE to MarkdownTool.MODE_EXPORT_HTML)))

    private fun previewOf(result: UtilityResult): String = (result.preview as PreviewModel.HtmlDocument).html

    @Test
    fun descriptorDeclaresInspectionMarkdownTool() {
        val descriptor = MarkdownTool().descriptor
        assertEquals("markdown", descriptor.id)
        assertEquals(UtilityCategory.INSPECTION, descriptor.category)
        assertEquals(InputKind.TEXT, descriptor.inputKind)
        assertEquals(SyntaxStyle.MARKDOWN, descriptor.syntaxStyle)
        assertEquals(listOf("PREVIEW", "EXPORT_HTML"), (descriptor.options.single() as UtilityOption.Choice).values)
        assertFalse(tool.supportsStreaming())
    }

    @Test
    fun previewRendersGfmAndShowsMermaidAsStyledCodeFence() {
        val result = tool.run(request(document))
        val html = previewOf(result)
        assertEquals(html, String(result.output))
        assertEquals(SyntaxStyle.HTML, result.outputSyntax)
        assertTrue(html.contains("<h1>Release notes</h1>"))
        assertTrue(html.contains("<table border=\"1\" cellspacing=\"0\" cellpadding=\"4\">"))
        assertTrue(html.contains("[x]&nbsp;done item"))
        assertTrue(html.contains("<code class=\"language-kotlin\">val x = 1 &lt; 2"))
        assertTrue(html.contains("<code class=\"language-mermaid\">graph TD"))
        assertTrue(html.contains("bgcolor=\"#f6f8fa\""))
        assertTrue(html.contains("<s>gone</s>"))
        assertTrue(html.contains("<i>[image: logo]</i>"))
        assertFalse(html.contains("class=\"mermaid\""))
        assertFalse(html.contains("<script"))
        assertFalse(html.contains("javascript:"))
        assertFalse(html.contains("example.com"))
        assertTrue(result.warnings.isEmpty())
        assertEquals("1", result.details[MarkdownTool.DETAIL_MERMAID_BLOCKS])
    }

    @Test
    fun exportEmbedsBundledScriptAndConvertsMermaidFences() {
        val result = exported(tool, document)
        val html = String(result.output)
        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertTrue(html.contains("<title>Release notes</title>"))
        assertTrue(html.contains("<pre class=\"mermaid\">graph TD\n  A[Start] --&gt; B{Ok?}\n</pre>"))
        assertTrue(html.contains("MERMAID_TEST_STUB"))
        assertTrue(html.contains("<\\/script>"))
        assertTrue(html.contains("mermaid.initialize("))
        assertTrue(html.contains("<input type=\"checkbox\""))
        assertFalse(html.contains("<script>alert"))
        assertEquals("true", result.details[MarkdownTool.DETAIL_MERMAID_EMBEDDED])
        assertTrue(result.warnings.isEmpty())
        assertTrue(previewOf(result).contains("language-mermaid"))
    }

    @Test
    fun exportWithoutBundledScriptKeepsCodeFencesAndWarns() {
        val result = exported(MarkdownTool("/markdown/absent.js"), document)
        val html = String(result.output)
        assertTrue(html.contains("<code class=\"language-mermaid\">"))
        assertFalse(html.contains("<script"))
        assertEquals("false", result.details[MarkdownTool.DETAIL_MERMAID_EMBEDDED])
        assertTrue(result.warnings.single().contains("/markdown/absent.js"))
    }

    @Test
    fun malformedMermaidIsReportedAndRenderingContinues() {
        val text = "Intro\n\n```mermaid\nnotADiagram\n```\n\n```mermaid\ngraph LR\n  A[open --> B\n```\n\n## After"
        val result = exported(tool, text)
        assertEquals(2, result.warnings.size)
        assertTrue(result.warnings[0].contains("line 3"))
        assertTrue(result.warnings[1].contains("line 7"))
        assertEquals("2", result.details[MarkdownTool.DETAIL_MALFORMED_MERMAID])
        val html = String(result.output)
        assertTrue(html.contains("mermaid-fence invalid"))
        assertTrue(html.contains("<h2>After</h2>"))
        assertFalse(html.contains("<script"))
        assertTrue(previewOf(result).contains("#cf222e"))
    }

    @Test
    fun mermaidLintAcceptsCommonDiagramsAndRejectsBrokenOnes() {
        val valid = listOf(
            "graph TD\n  A>flag] --> B((round))\n  B -->|\"label (x\"| C{decide}",
            "---\ntitle: Demo\n---\n%% comment\nerDiagram\n  CUSTOMER ||--o{ ORDER : places\n  ORDER }|..|{ ITEM : has",
            "sequenceDiagram\n  Alice-)Bob: hi",
            "mindmap\n  root((map))\n    )cloud(",
            "pie title Pets\n  \"Dogs\" : 3",
            "gitGraph:\n  commit"
        )
        valid.forEach { assertNull(MarkdownMermaidLint.problem(it), it) }
        val invalid = listOf("", "%% only\n", "Graphs TD", "graph TD\n A[x(]", "graph TD\n A[x", "pie\n \"Dogs : 3")
        invalid.forEach { assertNotNull(MarkdownMermaidLint.problem(it), it) }
    }

    @Test
    fun invalidModeIsReportedAndCancellationStopsTheRun() {
        val bad = mapOf(MarkdownTool.OPTION_MODE to "PDF")
        assertEquals(MarkdownTool.OPTION_MODE, tool.validate(request("x", bad)).single().optionKey)
        assertTrue(tool.validate(request("x")).isEmpty())
        assertFailsWith<IllegalArgumentException> { tool.run(request("x", bad)) }
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request("x", cancellation = cancelled)) }
    }

    private companion object {
        const val STUB_RESOURCE = "/markdown/mermaid-test-stub.js"
    }
}
