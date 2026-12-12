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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
class JsonYamlToolTest {
    private val tool = JsonYamlTool()
    private val toJson = mapOf(JsonYamlTool.DIRECTION to "YAML_TO_JSON")
    private fun request(
        text: String,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(text.toByteArray(), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)
    private fun runText(text: String, options: Map<String, String> = emptyMap()): String =
        String(tool.run(request(text, options)).output, Charsets.UTF_8)
    @Test
    fun `descriptor exposes the json-yaml formatting tool`() {
        val descriptor = tool.descriptor
        assertEquals("json-yaml", descriptor.id)
        assertEquals(UtilityCategory.FORMATTING, descriptor.category)
        assertEquals(InputKind.TEXT_OR_FILE, descriptor.inputKind)
        assertEquals(SyntaxStyle.JSON, descriptor.syntaxStyle)
        assertEquals(
            listOf("direction", "xmlMapping", "preserveXmlComments", "preserveXmlCdata", "jsonIndent", "multiDocument", "documentStartMarker"),
            descriptor.options.map { it.key }
        )
        assertTrue(!tool.supportsStreaming())
    }
    @Test
    fun `json to yaml preserves key order and nesting`() {
        val json = """{"zeta":1,"alpha":{"yes":true,"list":[1,"two",null,2.5]},"mid":"text"}"""
        val result = tool.run(request(json))
        val expected = "zeta: 1\nalpha:\n  \"yes\": true\n  list:\n  - 1\n  - two\n  - null\n  - 2.5\nmid: text\n"
        assertEquals(expected, String(result.output, Charsets.UTF_8))
        assertEquals(SyntaxStyle.YAML, result.outputSyntax)
        assertEquals("1", result.details[JsonYamlTool.DETAIL_DOCUMENTS])
    }
    @Test
    fun `strings that look like other yaml types stay strings through a round trip`() {
        val json = """{"a":"true","b":"123","c":"null","d":"","e":"yes","f":"a: b","g":"~","h":"0x1F","i":"- x","j":"line1\nline2"}"""
        val yaml = JsonYamlTool.jsonToYaml(json)
        assertEquals(JsonYamlDocuments.readJson(json), JsonYamlDocuments.readYaml(yaml).single())
    }
    @Test
    fun `yaml to json honours the configured indent`() {
        val yaml = "name: app\nports:\n  - 80\n  - 443\nempty: {}\n"
        val four = runText(yaml, toJson + (JsonYamlTool.JSON_INDENT to "4"))
        assertEquals("{\n    \"name\": \"app\",\n    \"ports\": [\n        80,\n        443\n    ],\n    \"empty\": {}\n}", four)
        val compact = runText(yaml, toJson + (JsonYamlTool.JSON_INDENT to "0"))
        assertEquals("""{"name":"app","ports":[80,443],"empty":{}}""", compact)
        val result = tool.run(request(yaml, toJson))
        assertEquals(SyntaxStyle.JSON, result.outputSyntax)
        assertEquals("2", result.details[JsonYamlTool.DETAIL_JSON_INDENT])
    }
    @Test
    fun `multi-document yaml converts every document into an array`() {
        val yaml = "a: 1\n---\nb: 2\n---\n- x\n"
        val result = tool.run(request(yaml, toJson + (JsonYamlTool.JSON_INDENT to "0")))
        assertEquals("""[{"a":1},{"b":2},["x"]]""", String(result.output, Charsets.UTF_8))
        assertEquals("3", result.details[JsonYamlTool.DETAIL_DOCUMENTS])
        assertEquals("""{"a":1}""", JsonYamlTool.yamlToJson("---\na: 1\n", 0))
        assertEquals("""[{"a":1}]""", JsonYamlTool.yamlToJson("a: 1\n", 0, multiDocument = true))
        assertEquals("[]", JsonYamlTool.yamlToJson("", 0))
    }
    @Test
    fun `top-level json array can be written as yaml documents and read back`() {
        val json = """[{"a":1},{"b":[true]},"text"]"""
        val yaml = JsonYamlTool.jsonToYaml(json, multiDocument = true)
        assertEquals(3, yaml.lines().count { it.startsWith("---") } + 1)
        assertEquals(JsonYamlDocuments.readJson(json), JsonYamlDocuments.readJson(JsonYamlTool.yamlToJson(yaml, 0, multiDocument = true)))
        assertEquals("- 1\n- 2\n", JsonYamlTool.jsonToYaml("[1,2]"))
    }
    @Test
    fun `document start marker is written only when requested`() {
        assertTrue(!JsonYamlTool.jsonToYaml("""{"a":1}""").startsWith("---"))
        val marked = runText("""{"a":1}""", mapOf(JsonYamlTool.DOCUMENT_START_MARKER to "true"))
        assertTrue(marked.startsWith("---"))
        assertEquals("""{"a":1}""", JsonYamlTool.yamlToJson(marked, 0))
    }
    @Test
    fun `anchors aliases and merge keys are expanded`() {
        val yaml = "base: &b\n  x: 1\ncopy: *b\nmerged:\n  <<: *b\n  y: 2\n"
        assertEquals("""{"base":{"x":1},"copy":{"x":1},"merged":{"x":1,"y":2}}""", JsonYamlTool.yamlToJson(yaml, 0))
    }
    @Test
    fun `invalid json reports the source location and a format remediation`() {
        val json = "{\n  \"a\": 1,\n  \"b\" 2\n}"
        val finding = tool.validate(request(json)).single()
        assertEquals(TextPosition(3, 7), finding.position)
        assertTrue(finding.reason.startsWith("invalid JSON"))
        val notice = RemediationCatalog.noticeFor(JsonYamlTool.ID, finding)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertTrue(notice.remediation.contains("line 3, column 7"))
        val failure = assertFailsWith<JsonYamlFormatFailure> { tool.run(request(json)) }
        assertEquals(TextPosition(3, 7), failure.position)
        assertEquals(0, failure.errorOffset)
        assertTrue(failure.message.orEmpty().contains("line 3, column 7"))
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure))
    }
    @Test
    fun `invalid yaml reports the source location`() {
        val yaml = "a: 1\nb: [1, 2\nc: 3\n"
        val finding = tool.validate(request(yaml, toJson)).single()
        val position = finding.position!!
        assertTrue(position.line >= 2, "line was ${position.line}")
        assertTrue(finding.reason.startsWith("invalid YAML"))
        val failure = assertFailsWith<JsonYamlFormatFailure> { tool.run(request(yaml, toJson)) }
        assertEquals("YAML", failure.sourceFormat)
        assertEquals(position, failure.position)
    }
    @Test
    fun `duplicate keys empty and trailing json input are rejected`() {
        assertEquals(TextPosition(1, 1), tool.validate(request("  ")).single().position)
        assertEquals(1, tool.validate(request("""{"a":1,"a":2}""")).size)
        assertEquals(1, tool.validate(request("""{"a":1} {"b":2}""")).size)
        assertEquals(1, tool.validate(request("a: 1\na: 2\n", toJson)).size)
        assertEquals(emptyList(), tool.validate(request("""{"a":1}""")))
    }
    @Test
    fun `alias expansion bombs are rejected instead of expanded`() {
        val lines = mutableListOf("a: &a [\"lol\",\"lol\",\"lol\",\"lol\",\"lol\",\"lol\",\"lol\",\"lol\",\"lol\"]")
        val names = "abcdefghi"
        for (index in 1 until names.length) {
            val previous = names[index - 1]
            val refs = List(9) { "*$previous" }.joinToString(",")
            lines += "${names[index]}: &${names[index]} [$refs]"
        }
        val finding = tool.validate(request(lines.joinToString("\n"), toJson)).single()
        assertEquals(null, finding.optionKey)
        assertTrue(finding.reason.contains("too many events"), finding.reason)
        assertFailsWith<JsonYamlFormatFailure> { tool.run(request(lines.joinToString("\n"), toJson)) }
    }
    @Test
    fun `invalid options are reported and cancellation stops the run`() {
        val findings = tool.validate(
            request("{}", mapOf(JsonYamlTool.DIRECTION to "SIDEWAYS", JsonYamlTool.JSON_INDENT to "9", JsonYamlTool.MULTI_DOCUMENT to "maybe"))
        )
        assertEquals(listOf("direction", "jsonIndent", "multiDocument"), findings.map { it.optionKey })
        assertFailsWith<IllegalArgumentException> { tool.run(request("{}", mapOf(JsonYamlTool.JSON_INDENT to "-1"))) }
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<InterruptedException> { tool.run(request("a: 1\n", toJson, cancelled)) }
        assertFailsWith<InterruptedException> { tool.run(request("{}", cancellation = cancelled)) }
    }
}
