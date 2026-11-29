package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.charset.CharacterCodingException
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JsonFormatterToolTest {
    private val tool = JsonFormatterTool()

    private val schema = """
        {"${'$'}schema": "https://json-schema.org/draft/2020-12/schema",
         "type": "object",
         "required": ["name", "age"],
         "properties": {
           "name": {"type": "string"},
           "age": {"type": "integer", "minimum": 0},
           "tags": {"type": "array", "items": {"${'$'}ref": "#/${'$'}defs/tag"}}
         },
         "${'$'}defs": {"tag": {"type": "string", "maxLength": 3}}}
    """.trimIndent()

    private fun request(
        text: String,
        options: Map<String, String> = emptyMap(),
        secondary: String? = null,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): UtilityRequest = UtilityRequest(
        text.toByteArray(Charsets.UTF_8),
        secondary?.toByteArray(Charsets.UTF_8),
        options,
        Charsets.UTF_8,
        cancellation,
        ProgressSink.IGNORED
    )

    private fun outputOf(result: UtilityResult): String = String(result.output, Charsets.UTF_8)

    private fun runText(text: String, options: Map<String, String>, secondary: String? = null): String =
        outputOf(tool.run(request(text, options, secondary)))

    private fun mode(mode: String, extra: Map<String, String> = emptyMap()): Map<String, String> =
        mapOf(JsonFormatterTool.OPTION_MODE to mode) + extra

    @Test
    fun descriptorDeclaresTheJsonFormatterUtility() {
        val descriptor = tool.descriptor
        assertEquals("json-format", descriptor.id)
        assertEquals(UtilityCategory.FORMATTING, descriptor.category)
        assertEquals(SyntaxStyle.JSON, descriptor.syntaxStyle)
        assertEquals(InputKind.DUAL_TEXT, descriptor.inputKind)
        assertEquals(
            listOf("mode", "indentWidth", "indentStyle", "sortKeys", "jsonPath"),
            descriptor.options.map { it.key }
        )
        assertTrue(descriptor.displayName.isNotBlank())
        assertEquals(false, tool.supportsStreaming())
    }

    @Test
    fun prettyPrintsWithTheDefaultTwoSpaceIndentPreservingKeyOrder() {
        val output = runText("""{"b":1,"a":[true,null,{}],"c":{"z":"x","y":[]}}""", emptyMap())
        val expected = listOf(
            "{",
            "  \"b\": 1,",
            "  \"a\": [",
            "    true,",
            "    null,",
            "    {}",
            "  ],",
            "  \"c\": {",
            "    \"z\": \"x\",",
            "    \"y\": []",
            "  }",
            "}"
        ).joinToString("\n")
        assertEquals(expected, output)
    }

    @Test
    fun prettyPrintsWithAConfiguredSpaceWidthOrTabs() {
        val text = """{"a":{"b":1}}"""
        val four = runText(text, mode(JsonFormatterTool.MODE_PRETTY, mapOf(JsonFormatterTool.OPTION_INDENT_WIDTH to "4")))
        assertEquals("{\n    \"a\": {\n        \"b\": 1\n    }\n}", four)
        val tabs = runText(text, mapOf(JsonFormatterTool.OPTION_INDENT_STYLE to JsonFormatterTool.INDENT_TABS))
        assertEquals("{\n\t\"a\": {\n\t\t\"b\": 1\n\t}\n}", tabs)
    }

    @Test
    fun minifyRemovesInsignificantWhitespaceOnly() {
        val text = "{\n  \"a b\" : [ 1 , 2.50 , \"x  y\" ],\n  \"c\" : { }\n}\n"
        val result = tool.run(request(text, mode(JsonFormatterTool.MODE_MINIFY)))
        assertEquals("""{"a b":[1,2.50,"x  y"],"c":{}}""", outputOf(result))
        assertEquals(JsonFormatterTool.MODE_MINIFY, result.details[JsonFormatterTool.DETAIL_MODE])
        assertEquals(SyntaxStyle.JSON, result.outputSyntax)
    }

    @Test
    fun sortKeysOrdersObjectKeysAlphabeticallyAtEveryDepth() {
        val options = mode(JsonFormatterTool.MODE_MINIFY, mapOf(JsonFormatterTool.OPTION_SORT_KEYS to "true"))
        val output = runText("""{"b":{"y":1,"x":2},"a":[{"d":1,"c":2}]}""", options)
        assertEquals("""{"a":[{"c":2,"d":1}],"b":{"x":2,"y":1}}""", output)
    }

    @Test
    fun largeAndPreciseNumbersSurviveFormatting() {
        val output = runText("""[12345678901234567890123,0.1000,1e400,-0]""", mode(JsonFormatterTool.MODE_MINIFY))
        assertEquals("[12345678901234567890123,0.1000,1E+400,0]", output)
    }

    @Test
    fun invalidJsonValidateReportsTheFirstErrorLineAndColumn() {
        val findings = tool.validate(request("{\n  \"a\": 1,\n  \"b\" 2\n}"))
        assertEquals(1, findings.size)
        val finding = findings.single()
        assertNull(finding.optionKey)
        assertEquals(TextPosition(3, 7), finding.position)
        val notice = RemediationCatalog.noticeFor(JsonFormatterTool.ID, finding)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertEquals(TextPosition(3, 7), notice.position)
        assertTrue(notice.remediation.contains("line 3, column 7"))
    }

    @Test
    fun runThrowsAParseExceptionTheCatalogClassifiesAsFormat() {
        val failure = assertFailsWith<JsonFormatterParseException> { tool.run(request("[1, 2")) }
        assertEquals(1, failure.position.line)
        assertTrue(failure.reason.isNotBlank())
        val notice = RemediationCatalog.noticeFor(JsonFormatterTool.ID, failure, null)
        assertEquals(FailureKind.FORMAT, notice.kind)
    }

    @Test
    fun trailingContentAndEmptyInputAreParseErrors() {
        val trailing = tool.validate(request("{} {}")).single()
        assertEquals(1, trailing.position?.line)
        assertTrue((trailing.position?.column ?: 0) > 1)
        val empty = tool.validate(request("  \n ")).single()
        assertEquals(TextPosition(2, 2), empty.position)
        assertFailsWith<JsonFormatterParseException> { tool.run(request("")) }
    }

    @Test
    fun invalidOptionsAreReportedAndRejected() {
        val findings = tool.validate(
            request(
                "{}",
                mapOf(
                    JsonFormatterTool.OPTION_MODE to "BEAUTIFY",
                    JsonFormatterTool.OPTION_INDENT_WIDTH to "9",
                    JsonFormatterTool.OPTION_SORT_KEYS to "maybe"
                )
            )
        )
        assertEquals(listOf("mode", "indentWidth", "sortKeys"), findings.map { it.optionKey })
        assertTrue(findings.first().allowedValues.contains(JsonFormatterTool.MODE_VALIDATE_SCHEMA))
        assertFailsWith<IllegalArgumentException> {
            tool.run(request("{}", mapOf(JsonFormatterTool.OPTION_INDENT_WIDTH to "zero")))
        }
    }

    @Test
    fun jsonPathReturnsTheDefiniteMatch() {
        val text = """{"store":{"book":[{"title":"A","price":8},{"title":"B","price":12.5}]}}"""
        val options = mode(JsonFormatterTool.MODE_JSON_PATH, mapOf(JsonFormatterTool.OPTION_JSON_PATH to "$.store.book[1]"))
        val result = tool.run(request(text, options))
        assertEquals("{\n  \"title\": \"B\",\n  \"price\": 12.5\n}", outputOf(result))
        assertEquals("true", result.details[JsonFormatterTool.DETAIL_DEFINITE])
        assertEquals("1", result.details[JsonFormatterTool.DETAIL_MATCH_COUNT])
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun jsonPathFiltersReturnEveryMatchAsAnArray() {
        val text = """{"store":{"book":[{"title":"A","price":8},{"title":"B","price":12.5},{"title":"C","price":3}]}}"""
        val options = mode(
            JsonFormatterTool.MODE_JSON_PATH,
            mapOf(JsonFormatterTool.OPTION_JSON_PATH to "$..book[?(@.price < 10)].title")
        )
        val result = tool.run(request(text, options))
        assertEquals("[\n  \"A\",\n  \"C\"\n]", outputOf(result))
        assertEquals("false", result.details[JsonFormatterTool.DETAIL_DEFINITE])
        assertEquals("2", result.details[JsonFormatterTool.DETAIL_MATCH_COUNT])
    }

    @Test
    fun jsonPathWithoutAMatchWarnsAndProducesNoOutput() {
        val definite = tool.run(
            request("""{"a":1}""", mode(JsonFormatterTool.MODE_JSON_PATH, mapOf(JsonFormatterTool.OPTION_JSON_PATH to "$.b")))
        )
        assertEquals("", outputOf(definite))
        assertEquals("0", definite.details[JsonFormatterTool.DETAIL_MATCH_COUNT])
        assertEquals(1, definite.warnings.size)
        val indefinite = tool.run(
            request("""[1,2]""", mode(JsonFormatterTool.MODE_JSON_PATH, mapOf(JsonFormatterTool.OPTION_JSON_PATH to "$[?(@ > 5)]")))
        )
        assertEquals("[]", outputOf(indefinite))
        assertEquals("0", indefinite.details[JsonFormatterTool.DETAIL_MATCH_COUNT])
    }

    @Test
    fun invalidOrBlankJsonPathIsAnOptionFinding() {
        val invalid = tool.validate(
            request("{}", mode(JsonFormatterTool.MODE_JSON_PATH, mapOf(JsonFormatterTool.OPTION_JSON_PATH to "$.[")))
        )
        assertEquals(JsonFormatterTool.OPTION_JSON_PATH, invalid.single().optionKey)
        assertNull(invalid.single().position)
        val blank = tool.validate(
            request("{}", mode(JsonFormatterTool.MODE_JSON_PATH, mapOf(JsonFormatterTool.OPTION_JSON_PATH to " ")))
        )
        assertEquals(JsonFormatterTool.OPTION_JSON_PATH, blank.single().optionKey)
        assertFailsWith<IllegalArgumentException> {
            tool.run(request("{}", mode(JsonFormatterTool.MODE_JSON_PATH, mapOf(JsonFormatterTool.OPTION_JSON_PATH to "$.["))))
        }
    }

    @Test
    fun schemaValidationAcceptsAConformingDocument() {
        val result = tool.run(request("""{"name":"x","age":3,"tags":["ab"]}""", mode(JsonFormatterTool.MODE_VALIDATE_SCHEMA), schema))
        assertEquals("true", result.details[JsonFormatterTool.DETAIL_VALID])
        assertEquals("0", result.details[JsonFormatterTool.DETAIL_ERROR_COUNT])
        assertEquals("V202012", result.details[JsonFormatterTool.DETAIL_SCHEMA_VERSION])
        assertEquals(SyntaxStyle.NONE, result.outputSyntax)
        assertTrue(tool.validate(request("{}", mode(JsonFormatterTool.MODE_VALIDATE_SCHEMA), schema)).isEmpty())
    }

    @Test
    fun schemaValidationReportsEachErrorWithPointerAndPosition() {
        val document = "{\n  \"name\": 5,\n  \"age\": -1,\n  \"tags\": [\"ok\", \"long\"]\n}"
        val result = tool.run(request(document, mode(JsonFormatterTool.MODE_VALIDATE_SCHEMA), schema))
        val output = outputOf(result)
        assertEquals("false", result.details[JsonFormatterTool.DETAIL_VALID])
        assertEquals("3", result.details[JsonFormatterTool.DETAIL_ERROR_COUNT])
        val lines = output.lines()
        assertEquals(4, lines.size)
        assertTrue(lines[1].startsWith("line 2, column 11, at /name: "), lines[1])
        assertTrue(lines[2].startsWith("line 3, column 10, at /age: "), lines[2])
        assertTrue(lines[3].startsWith("line 4, column 18, at /tags/1: "), lines[3])
    }

    @Test
    fun schemaMissingPropertyIsReportedAtTheDocumentRoot() {
        val options = mode(JsonFormatterTool.MODE_VALIDATE_SCHEMA, mapOf("schema" to "{not json"))
        val output = runText("""{"name":"x"}""", options, schema)
        val lines = output.lines()
        assertEquals(2, lines.size)
        assertTrue(lines[1].startsWith("line 1, column 1, at (document root): "), lines[1])
        assertTrue(lines[1].contains("age"), lines[1])
    }

    @Test
    fun missingOrInvalidSchemaIsASchemaFinding() {
        val missing = tool.validate(request("{}", mode(JsonFormatterTool.MODE_VALIDATE_SCHEMA)))
        assertEquals(JsonFormatterTool.FINDING_SCHEMA, missing.single().optionKey)
        val broken = tool.validate(request("{}", mode(JsonFormatterTool.MODE_VALIDATE_SCHEMA), "{\"type\": }"))
        assertEquals(JsonFormatterTool.FINDING_SCHEMA, broken.single().optionKey)
        assertTrue(broken.single().reason.contains("line 1, column 10"), broken.single().reason)
        assertFailsWith<IllegalArgumentException> { tool.run(request("{}", mode(JsonFormatterTool.MODE_VALIDATE_SCHEMA))) }
        assertFailsWith<IllegalArgumentException> {
            tool.run(request("{}", mode(JsonFormatterTool.MODE_VALIDATE_SCHEMA), "{\"type\": }"))
        }
    }

    @Test
    fun remoteSchemaReferencesAreNotFetched() {
        val remote = """{"${'$'}ref": "https://example.invalid/schema.json"}"""
        val findings = tool.validate(request("{}", mode(JsonFormatterTool.MODE_VALIDATE_SCHEMA), remote))
        assertEquals(JsonFormatterTool.FINDING_SCHEMA, findings.single().optionKey)
    }

    @Test
    fun undecodableInputFailsAsAnEncodingError() {
        val bytes = byteArrayOf(0x7B, 0xC3.toByte(), 0x7D)
        val request = UtilityRequest(bytes, null, emptyMap(), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
        assertTrue(tool.validate(request).isEmpty())
        assertFailsWith<CharacterCodingException> { tool.run(request) }
    }

    @Test
    fun byteOrderMarkIsIgnored() {
        assertEquals("[1]", runText("\uFEFF[ 1 ]", mode(JsonFormatterTool.MODE_MINIFY)))
    }

    @Test
    fun cancelledRequestStopsBeforeFormatting() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request("{}", cancellation = cancelled)) }
    }
}
