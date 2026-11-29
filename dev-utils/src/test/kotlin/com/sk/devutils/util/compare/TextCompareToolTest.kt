package com.sk.devutils.util.compare

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.diff.DiffViewMode
import com.sk.devutils.ui.diff.DiffViewer
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.ui.tab.PreviewRenderer
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.charset.CharacterCodingException
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextCompareToolTest {
    private val tool = TextCompareTool()

    private fun request(
        left: String,
        right: String?,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(left.toByteArray(), right?.toByteArray(), options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    @Test
    fun `descriptor is a dual text comparison utility`() {
        val descriptor = tool.descriptor
        assertEquals("text-compare", descriptor.id)
        assertEquals(DiffViewer.DEFAULT_UTILITY_ID, descriptor.id)
        assertEquals(UtilityCategory.COMPARISON, descriptor.category)
        assertEquals(InputKind.DUAL_TEXT, descriptor.inputKind)
        assertEquals(listOf("view", "granularity", "ignoreWhitespace", "ignoreCase"), descriptor.options.map { it.key })
        assertFalse(descriptor.isSecurityTool)
        assertFalse(tool.supportsStreaming())
    }

    @Test
    fun `run reports counts, an inline text diff, and a diff preview`() {
        val result = tool.run(request("same\nold\nsame\ngone\nend", "same\nnew\nsame\nend\nadded"))
        assertEquals(SyntaxStyle.NONE, result.outputSyntax)
        assertEquals(PreviewModel.DiffResult(added = 1, removed = 1, changed = 1), result.preview)
        assertEquals("  same\n- old\n+ new\n  same\n- gone\n  end\n+ added", String(result.output, Charsets.UTF_8))
        assertEquals("1", result.details[TextCompareTool.DETAIL_ADDED])
        assertEquals("1", result.details[TextCompareTool.DETAIL_REMOVED])
        assertEquals("1", result.details[TextCompareTool.DETAIL_CHANGED])
        assertEquals("3", result.details[TextCompareTool.DETAIL_DIFFERENCES])
        assertEquals("false", result.details[TextCompareTool.DETAIL_IDENTICAL])
        assertEquals("SIDE_BY_SIDE", result.details[TextCompareTool.DETAIL_VIEW])
        assertEquals("LINE", result.details[TextCompareTool.DETAIL_GRANULARITY])
    }

    @Test
    fun `ignore whitespace and ignore case make differing texts identical`() {
        val options = mapOf("ignoreWhitespace" to "true", "ignoreCase" to "true", "granularity" to "WORD", "view" to "INLINE")
        val result = tool.run(request("Hello  World\nfoo", "hello world\nFOO", options))
        assertEquals(PreviewModel.DiffResult(0, 0, 0), result.preview)
        assertEquals("true", result.details[TextCompareTool.DETAIL_IDENTICAL])
        assertEquals("INLINE", result.details[TextCompareTool.DETAIL_VIEW])
        assertEquals("WORD", result.details[TextCompareTool.DETAIL_GRANULARITY])
        assertEquals("true", result.details[TextCompareTool.DETAIL_IGNORE_WHITESPACE])
        assertEquals("true", result.details[TextCompareTool.DETAIL_IGNORE_CASE])
    }

    @Test
    fun `invalid options and a missing right text are findings`() {
        val findings = tool.validate(request("a", "b", mapOf("granularity" to "PARAGRAPH", "ignoreCase" to "yes")))
        assertEquals(listOf("granularity", "ignoreCase"), findings.map { it.optionKey })
        assertEquals(listOf("LINE", "WORD", "CHARACTER"), findings.first().allowedValues)
        assertTrue(tool.validate(request("a", "")).isEmpty())
        val missing = tool.validate(request("a", null)).single()
        assertNull(missing.optionKey)
        val notice = RemediationCatalog.noticeFor("text-compare", missing)
        assertTrue(notice.message.contains("right text is missing"))
        assertTrue(notice.remediation.contains("left and the right editor"))
        assertFailsWith<IllegalArgumentException> { tool.run(request("a", null)) }
        assertFailsWith<IllegalArgumentException> { tool.run(request("a", "b", mapOf("view" to "TREE"))) }
    }

    @Test
    fun `undecodable input and cancellation stop the comparison`() {
        val bad = UtilityRequest(
            byteArrayOf(0xC3.toByte()),
            "b".toByteArray(),
            emptyMap(),
            Charsets.UTF_8,
            CancellationToken.NEVER,
            ProgressSink.IGNORED
        )
        assertFailsWith<CharacterCodingException> { tool.run(bad) }
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<DiffCancelledException> { tool.run(request("a\nb", "a\nc", cancellation = cancelled)) }
    }

    @Test
    fun `option values map to diff options and view`() {
        assertEquals(DiffOptions(), TextCompareTool.diffOptionsOf(emptyMap()))
        assertEquals(TextCompareTool.View.SIDE_BY_SIDE, TextCompareTool.viewOf(mapOf("view" to "TREE")))
        val options = mapOf("granularity" to "CHARACTER", "ignoreWhitespace" to "true", "view" to "INLINE")
        val expected = DiffOptions(ignoreWhitespace = true, granularity = DiffGranularity.CHARACTER)
        assertEquals(expected, TextCompareTool.diffOptionsOf(options))
        assertEquals(TextCompareTool.View.INLINE, TextCompareTool.viewOf(options))
    }

    @Test
    fun `diff preview starts the viewer with the tool options`() {
        val options = mapOf("granularity" to "WORD", "ignoreCase" to "true", "view" to "INLINE")
        val preview = tool.run(request("a\nB", "a\nc", options)).preview!!
        SwingUtilities.invokeAndWait {
            PreviewRenderer(null).render(preview, "a\nB", "a\nc", options).use { rendered ->
                val viewer = assertIs<DiffViewer>(rendered.component)
                assertEquals(DiffViewMode.INLINE, viewer.viewMode)
                assertEquals(DiffOptions(ignoreCase = true, granularity = DiffGranularity.WORD), viewer.options)
            }
        }
    }
}
