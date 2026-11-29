package com.sk.devutils.util.validate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.format.JsonYamlDocuments
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.text.ParseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YamlValidatorToolTest {
    private val tool = YamlValidatorTool()
    private val schema = """{"type":"object","required":["name"],"properties":{"port":{"type":"integer"}}}"""

    private fun request(
        text: String,
        secondary: String? = null,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(
        text.toByteArray(),
        secondary?.toByteArray(),
        options,
        Charsets.UTF_8,
        cancellation,
        ProgressSink.IGNORED
    )

    @Test
    fun `descriptor exposes the yaml validator`() {
        val descriptor = tool.descriptor
        assertEquals("yaml-validate", descriptor.id)
        assertEquals(UtilityCategory.INSPECTION, descriptor.category)
        assertEquals(InputKind.DUAL_TEXT, descriptor.inputKind)
        assertTrue(descriptor.options.isEmpty())
        assertTrue(!tool.supportsStreaming())
    }

    @Test
    fun `well-formed multi-document yaml reports the document count`() {
        val yaml = "a: 1\n---\n- x\n- y\n---\nplain\n"
        assertTrue(tool.validate(request(yaml)).isEmpty())
        val result = tool.run(request(yaml))
        assertEquals(SyntaxStyle.NONE, result.outputSyntax)
        assertEquals("true", result.details[YamlValidatorTool.DETAIL_WELL_FORMED])
        assertEquals("3", result.details[YamlValidatorTool.DETAIL_DOCUMENTS])
        assertEquals("true", result.details[YamlValidatorTool.DETAIL_VALID])
        assertEquals("0", result.details[YamlValidatorTool.DETAIL_ERROR_COUNT])
        assertNull(result.details[YamlValidatorTool.DETAIL_SCHEMA_VERSION])
        assertTrue(String(result.output, Charsets.UTF_8).contains("3"))
    }

    @Test
    fun `malformed yaml yields a positioned finding and a format failure`() {
        val yaml = "a: 1\nb: [1, 2\nc: 3\n"
        val finding = tool.validate(request(yaml)).single()
        val position = finding.position!!
        assertTrue(position.line >= 2 && position.column >= 1)
        val notice = RemediationCatalog.noticeFor(YamlValidatorTool.ID, finding)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertEquals(position, notice.position)
        val failure = assertFailsWith<YamlValidatorParseException> { tool.run(request(yaml)) }
        assertEquals(position, failure.position)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure as ParseException))
    }

    @Test
    fun `duplicate keys are reported as not well-formed`() {
        val finding = tool.validate(request("a: 1\na: 2\n")).single()
        assertTrue(finding.position != null)
    }

    @Test
    fun `schema errors are reported per document with line and column`() {
        val yaml = "name: one\nport: 80\n---\nport: high\n"
        val result = tool.run(request(yaml, secondary = schema))
        assertEquals("2", result.details[YamlValidatorTool.DETAIL_DOCUMENTS])
        assertEquals("false", result.details[YamlValidatorTool.DETAIL_VALID])
        assertEquals("2", result.details[YamlValidatorTool.DETAIL_ERROR_COUNT])
        assertEquals("1", result.details[YamlValidatorTool.DETAIL_INVALID_DOCUMENTS])
        assertEquals("V202012", result.details[YamlValidatorTool.DETAIL_SCHEMA_VERSION])
        val report = String(result.output, Charsets.UTF_8)
        assertTrue(report.contains("line 4, column 7, at /port"), report)
        assertTrue(report.contains("line 4, column 1"), report)
    }

    @Test
    fun `schema from the second input validates anchors and aliases`() {
        val yaml = "base: &b {port: 1}\nname: x\nport: *b\n"
        val result = tool.run(request(yaml, secondary = schema))
        assertEquals("1", result.details[YamlValidatorTool.DETAIL_ERROR_COUNT])
        val valid = tool.run(request("name: x\nport: 8080\n", secondary = schema))
        assertEquals("true", valid.details[YamlValidatorTool.DETAIL_VALID])
    }

    @Test
    fun `every scalar kind reaches the schema check with its location`() {
        val yaml = "i: 1\nl: 10000000000\nb: 123456789012345678901234567890\nf: 1.5\nt: true\nn: null\n" +
            "bin: !!binary aGVsbG8=\narr: [x]\nobj: {}\ns: text\n"
        val strings = """{"type":"object","additionalProperties":{"type":"string"}}"""
        val report = String(tool.run(request(yaml, secondary = strings)).output, Charsets.UTF_8)
        listOf("i" to 1, "l" to 2, "b" to 3, "f" to 4, "t" to 5, "n" to 6, "arr" to 8, "obj" to 9).forEach { (key, line) ->
            assertTrue(report.contains("line $line, column ${key.length + 3}, at /$key"), report)
        }
        assertTrue(!report.contains("at /s:"), report)
    }

    @Test
    fun `invalid schema is an option finding and a validation failure`() {
        val finding = tool.validate(request("a: 1\n", secondary = "{not json")).single()
        assertEquals(YamlValidatorTool.FINDING_SCHEMA, finding.optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(request("a: 1\n", secondary = "{not json")) }
    }

    @Test
    fun `cancellation stops the run`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<JsonYamlDocuments.Cancelled> { tool.run(request("a: 1\n", cancellation = cancelled)) }
    }

    @Test
    fun `parse failure message carries the position`() {
        val failure = YamlValidatorParseException(TextPosition(2, 3), "bad", null)
        assertTrue(failure.message!!.contains("2"))
        assertTrue(YamlValidatorParseException(null, "bad", null).message!!.contains("bad"))
    }
}
