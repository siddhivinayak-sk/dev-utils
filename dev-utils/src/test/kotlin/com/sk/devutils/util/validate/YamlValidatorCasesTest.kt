package com.sk.devutils.util.validate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.text.ParseException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class YamlValidatorCasesTest {
    private val tool = YamlValidatorTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("wellFormedCases")
    fun wellFormedInputsReportTheirDocumentCount(case: CountCase) {
        assertWellFormed(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("multiDocumentCases")
    fun documentMarkersAndDirectivesAreCounted(case: CountCase) {
        assertWellFormed(case)
        val result = tool.run(request(case.yaml, secondary = "{}"))
        assertEquals(case.documents.toString(), result.details[YamlValidatorTool.DETAIL_DOCUMENTS])
        assertEquals("0", result.details[YamlValidatorTool.DETAIL_INVALID_DOCUMENTS])
        val report = text(result).lines()
        val perDocument = (1..case.documents).map { "Document $it is valid against the schema." }
        assertEquals(perDocument, report.filter { it.startsWith("Document ") }, text(result))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedCases")
    fun malformedInputReportsTheFirstErrorPosition(case: MalformedCase) {
        val finding = tool.validate(request(case.yaml)).single()
        val position = finding.position!!
        assertEquals(case.line, position.line, finding.reason)
        assertTrue(position.column in case.columns, "column ${position.column} not in ${case.columns}: ${finding.reason}")
        assertNull(finding.optionKey)
        val notice = RemediationCatalog.noticeFor(YamlValidatorTool.ID, finding)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertEquals(position, notice.position)
        assertTrue(notice.remediation.contains("line ${position.line}, column ${position.column}"), notice.remediation)
        val failure = assertFailsWith<YamlValidatorParseException> { tool.run(request(case.yaml)) }
        assertEquals(position, failure.position)
        assertTrue(finding.reason.endsWith(failure.detail), "${finding.reason} / ${failure.detail}")
        assertTrue(failure.message!!.contains("line ${position.line}, column ${position.column}"), failure.message)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure as ParseException))
        assertEquals(listOf(finding), tool.validate(request(case.yaml, secondary = "{not json")))
    }

    @ParameterizedTest(name = "{0} via {1}")
    @MethodSource("schemaErrorCases")
    fun schemaErrorsAreLocatedPerDocument(case: SchemaCase, source: SchemaSource) {
        val request = source.request(this, case.yaml, SCHEMA)
        assertTrue(tool.validate(request).isEmpty())
        val result = tool.run(request)
        assertEquals("true", result.details[YamlValidatorTool.DETAIL_WELL_FORMED])
        assertEquals("3", result.details[YamlValidatorTool.DETAIL_DOCUMENTS])
        assertEquals("false", result.details[YamlValidatorTool.DETAIL_VALID])
        assertEquals("2", result.details[YamlValidatorTool.DETAIL_ERROR_COUNT])
        assertEquals("2", result.details[YamlValidatorTool.DETAIL_INVALID_DOCUMENTS])
        assertEquals("V202012", result.details[YamlValidatorTool.DETAIL_SCHEMA_VERSION])
        val report = text(result).lines()
        assertEquals(7, report.size, text(result))
        assertEquals("The YAML is well-formed. Documents: 3", report[0])
        assertEquals("Document 1 does not match the schema. Validation errors: 1", report[1])
        assertTrue(report[2].startsWith("  " + case.first.prefix()), report[2])
        assertEquals("Document 2 is valid against the schema.", report[3])
        assertEquals("Document 3 does not match the schema. Validation errors: 1", report[4])
        assertTrue(report[5].startsWith("  " + case.third.prefix()), report[5])
        assertEquals("Schema validation found 2 error(s) in 2 document(s).", report[6])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("schemaSourceCases")
    fun schemaComesFromTheSecondaryInputOnly(case: SourceCase) {
        val options = case.option?.let { mapOf(LEGACY_SCHEMA to it) } ?: emptyMap()
        val request = request("port: x\n", case.secondary, options)
        assertTrue(tool.validate(request).isEmpty())
        val result = tool.run(request)
        assertEquals(if (case.applied) "2" else "0", result.details[YamlValidatorTool.DETAIL_ERROR_COUNT])
        assertEquals(case.applied, result.details.containsKey(YamlValidatorTool.DETAIL_SCHEMA_VERSION))
        assertEquals(case.applied, result.details.containsKey(YamlValidatorTool.DETAIL_INVALID_DOCUMENTS))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidSchemaCases")
    fun unusableSchemaIsAGeneralFindingAndRunFailure(case: InvalidSchemaCase) {
        val request = request("a: 1\n", secondary = case.schema)
        val finding = tool.validate(request).single()
        assertEquals(YamlValidatorTool.FINDING_SCHEMA, finding.optionKey)
        assertNull(finding.position)
        case.fragments.forEach { assertTrue(finding.reason.contains(it), finding.reason) }
        assertEquals(FailureKind.VALIDATION, RemediationCatalog.noticeFor(YamlValidatorTool.ID, finding).kind)
        val failure = assertFailsWith<IllegalArgumentException> { tool.run(request) }
        assertEquals(finding.reason, failure.message)
        assertEquals(FailureKind.VALIDATION, RemediationCatalog.kindOf(failure))
    }

    private fun assertWellFormed(case: CountCase) {
        assertEquals(emptyList(), tool.validate(request(case.yaml)))
        val result = tool.run(request(case.yaml))
        assertEquals("true", result.details[YamlValidatorTool.DETAIL_WELL_FORMED])
        assertEquals(case.documents.toString(), result.details[YamlValidatorTool.DETAIL_DOCUMENTS])
        assertEquals("true", result.details[YamlValidatorTool.DETAIL_VALID])
        assertEquals("0", result.details[YamlValidatorTool.DETAIL_ERROR_COUNT])
        assertNull(result.details[YamlValidatorTool.DETAIL_SCHEMA_VERSION])
        assertNull(result.details[YamlValidatorTool.DETAIL_INVALID_DOCUMENTS])
        assertEquals("The YAML is well-formed. Documents: ${case.documents}", text(result))
    }

    internal fun request(text: String, secondary: String? = null, options: Map<String, String> = emptyMap()) =
        UtilityRequest(
            text.toByteArray(),
            secondary?.toByteArray(),
            options,
            Charsets.UTF_8,
            CancellationToken.NEVER,
            ProgressSink.IGNORED
        )

    private fun text(result: UtilityResult): String = String(result.output, Charsets.UTF_8)

    class CountCase(private val label: String, val yaml: String, val documents: Int) {
        override fun toString(): String = label
    }

    class MalformedCase(private val label: String, val yaml: String, val line: Int, val columns: IntRange) {
        override fun toString(): String = label
    }

    class Located(private val line: Int, private val column: Int, private val pointer: String) {
        fun prefix(): String = "line $line, column $column, at ${pointer.ifEmpty { "(document root)" }}: "
    }

    class SchemaCase(private val label: String, val yaml: String, val first: Located, val third: Located) {
        override fun toString(): String = label
    }

    enum class SchemaSource {
        SECONDARY,
        SECONDARY_WITH_LEGACY_OPTION;

        fun request(test: YamlValidatorCasesTest, yaml: String, schema: String): UtilityRequest = when (this) {
            SECONDARY -> test.request(yaml, secondary = schema)
            SECONDARY_WITH_LEGACY_OPTION ->
                test.request(yaml, secondary = schema, options = mapOf(LEGACY_SCHEMA to "{not json"))
        }
    }

    class SourceCase(private val label: String, val secondary: String?, val option: String?, val applied: Boolean) {
        override fun toString(): String = label
    }

    class InvalidSchemaCase(
        private val label: String,
        val schema: String,
        val fragments: List<String>
    ) {
        override fun toString(): String = label
    }

    companion object {
        private const val SCHEMA = """{"type":"object","required":["name"],"additionalProperties":false,""" +
            """"properties":{"name":{"type":"string"},"kind":{"enum":["a","b"]},"port":{"type":"integer"},""" +
            """"tags":{"type":"array","items":{"type":"string"}},""" +
            """"meta":{"type":"object","properties":{"size":{"type":"integer"}}}}}"""
        private val REMOTE_REF = """{"${'$'}ref":"https://schemas.invalid/s.json"}"""
        private const val LEGACY_SCHEMA = "schema"
        private const val NOT_ALLOWED = "is not allowed to be loaded"

        @JvmStatic
        fun wellFormedCases(): List<CountCase> = listOf(
            CountCase("plain scalar", "hello", 1),
            CountCase("integer scalar", "42", 1),
            CountCase("null scalar", "~", 1),
            CountCase("quoted scalar with escape", "\"a\\tb\"\n", 1),
            CountCase("flat mapping", "a: 1\nb: two\n", 1),
            CountCase("nested mapping", "a:\n  b:\n    c: 1\n", 1),
            CountCase("block sequence", "- a\n- b\n", 1),
            CountCase("sequence of mappings", "- a: 1\n  b: 2\n- a: 3\n", 1),
            CountCase("flow style", "a: 1\nb: [1, {c: d}]\n", 1),
            CountCase("literal and folded block scalars", "t: |\n  x\n  y\nf: >\n  p\n  q\n", 1),
            CountCase("anchor and alias", "base: &b {x: 1}\nuse: *b\n", 1),
            CountCase("merge key", "base: &b {x: 1}\nm:\n  <<: *b\n  y: 2\n", 1),
            CountCase("explicit tag", "s: !!str 123\n", 1),
            CountCase("multi-line plain scalar", "a: one\n  two\n", 1),
            CountCase("unicode keys and values", "\u540d\u524d: \u5024\n", 1),
            CountCase("crlf line endings", "a: 1\r\nb: 2\r\n", 1),
            CountCase("byte order mark", "\uFEFFa: 1\n", 1),
            CountCase("comments only", "# only\n# comments\n", 0),
            CountCase("empty input", "", 0),
            CountCase("whitespace only", "\n\n  \n", 0)
        )

        @JvmStatic
        fun multiDocumentCases(): List<CountCase> = listOf(
            CountCase("separator between documents", "a: 1\n---\nb: 2\n", 2),
            CountCase("leading separator", "---\na: 1\n", 1),
            CountCase("leading and inner separators", "---\na: 1\n---\nb: 2\n", 2),
            CountCase("inline scalar documents", "--- a\n--- b\n--- c\n", 3),
            CountCase("separator with comment", "--- # c\na: 1\n", 1),
            CountCase("end markers", "a: 1\n...\n---\nb: 2\n...\n", 2),
            CountCase("start then end marker", "---\n...\n", 1),
            CountCase("empty document before content", "---\n---\na: 1\n", 2),
            CountCase("only empty documents", "---\n---\n---\n", 3),
            CountCase("trailing empty document", "a: 1\n---\n", 2),
            CountCase("comment-only document", "---\n# c\n---\nb: 1\n", 2),
            CountCase("yaml directive", "%YAML 1.2\n---\na: 1\n", 1),
            CountCase("directive per document", "%YAML 1.2\n---\na: 1\n...\n%YAML 1.2\n---\nb: 2\n", 2)
        )

        @JvmStatic
        fun malformedCases(): List<MalformedCase> = listOf(
            MalformedCase("bad indentation", "a:\n  b: 1\n c: 2\n", 3, 2..2),
            MalformedCase("over-indented key", "key: value\n  bad: 1\n", 2, 6..6),
            MalformedCase("unclosed flow sequence", "a: [1, 2\nb: 3\n", 2, 2..2),
            MalformedCase("unclosed flow mapping", "a: {x: 1\nb: 2\n", 2, 2..2),
            MalformedCase("flow sequence at end of stream", "[1, 2", 1, 6..6),
            MalformedCase("unclosed double quote", "a: \"open\nb: 2\n", 3, 1..1),
            MalformedCase("unclosed single quote", "a: 'open\nb: 2\n", 3, 1..1),
            MalformedCase("tab indentation", "a:\n\tb: 1\n", 2, 1..1),
            MalformedCase("duplicate key", "a: 1\nb: 2\na: 3\n", 3, 1..2),
            MalformedCase("undefined alias", "a: *missing\n", 1, 1..4),
            MalformedCase("sequence item mapping dedented", "- a: 1\n b: 2\n", 2, 2..2),
            MalformedCase("nested sequence item dedented", "items:\n- a: 1\n  b: 2\n -c: 3\n", 4, 2..2),
            MalformedCase("mapping value in plain scalar", "a: b: c\n", 1, 5..5),
            MalformedCase("stray closing bracket", "a: ]\n", 1, 4..4),
            MalformedCase("undefined tag handle", "a: !e!x 1\n", 1, 4..4),
            MalformedCase("syntax error in document 2 of 3", "a: 1\n---\nb: c: d\n---\nc: 3\n", 3, 5..5),
            MalformedCase("duplicate key in document 2 of 3", "a: 1\n---\nb: 1\nb: 2\n---\nc: 3\n", 4, 1..2)
        )

        @JvmStatic
        fun schemaErrorCases(): List<Array<Any>> = listOf(
            SchemaCase(
                "type",
                "name: a\nport: x\n---\nname: b\n---\nname: c\nport: [1]\n",
                Located(2, 7, "/port"),
                Located(7, 7, "/port")
            ),
            SchemaCase(
                "required",
                "port: 1\n---\nname: b\n---\nkind: a\n",
                Located(1, 1, ""),
                Located(5, 1, "")
            ),
            SchemaCase(
                "enum",
                "name: a\nkind: z\n---\nname: b\n---\nname: c\nkind: c\n",
                Located(2, 7, "/kind"),
                Located(7, 7, "/kind")
            ),
            SchemaCase(
                "additionalProperties",
                "name: a\nextra: 1\n---\nname: b\n---\nname: c\nother: {x: 1}\n",
                Located(1, 1, ""),
                Located(6, 1, "")
            ),
            SchemaCase(
                "nested array item",
                "name: a\ntags: [x, 1]\n---\nname: b\n---\nname: c\ntags:\n  - y\n  - 2\n",
                Located(2, 11, "/tags/1"),
                Located(9, 5, "/tags/1")
            ),
            SchemaCase(
                "nested object property",
                "name: a\nmeta: {size: big}\n---\nname: b\n---\nname: c\nmeta:\n  size: true\n",
                Located(2, 14, "/meta/size"),
                Located(8, 9, "/meta/size")
            )
        ).flatMap { case -> SchemaSource.entries.map { arrayOf<Any>(case, it) } }

        @JvmStatic
        fun schemaSourceCases(): List<SourceCase> = listOf(
            SourceCase("secondary only", SCHEMA, null, true),
            SourceCase("secondary ignores an invalid legacy option", SCHEMA, "{not json", true),
            SourceCase("blank secondary ignores the legacy option", " \n", SCHEMA, false),
            SourceCase("legacy option alone is ignored", null, SCHEMA, false),
            SourceCase("blank legacy option", null, "   ", false),
            SourceCase("empty secondary without option", "", null, false),
            SourceCase("blank secondary and empty option", "\t", "", false)
        )

        @JvmStatic
        fun invalidSchemaCases(): List<InvalidSchemaCase> = listOf(
            InvalidSchemaCase("malformed json in secondary", "{not json", listOf("line 1, column 2")),
            InvalidSchemaCase("unclosed array", "[1,2", listOf("line 1, column 5")),
            InvalidSchemaCase("remote ref in secondary", REMOTE_REF, listOf("https://schemas.invalid/s.json", NOT_ALLOWED)),
            InvalidSchemaCase(
                "nested http ref",
                """{"properties":{"a":{"${'$'}ref":"http://schemas.invalid/a.json"}}}""",
                listOf("http://schemas.invalid/a.json", NOT_ALLOWED)
            ),
            InvalidSchemaCase("file ref", """{"${'$'}ref":"file:///etc/passwd"}""", listOf("file:///etc/passwd", NOT_ALLOWED)),
            InvalidSchemaCase("unresolvable local ref", """{"${'$'}ref":"#/${'$'}defs/missing"}""", listOf("/\$defs/missing"))
        )
    }
}
