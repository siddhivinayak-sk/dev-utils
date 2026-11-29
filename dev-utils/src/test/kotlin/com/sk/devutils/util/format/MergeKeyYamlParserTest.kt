package com.sk.devutils.util.format
import tools.jackson.core.JsonToken
import tools.jackson.core.exc.StreamConstraintsException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
class MergeKeyYamlParserTest {
    private fun json(yaml: String): String = JsonYamlTool.yamlToJson(yaml, 0)
    private fun bomb(): String {
        val lines = mutableListOf("a: &a [\"lol\",\"lol\",\"lol\",\"lol\",\"lol\",\"lol\",\"lol\",\"lol\",\"lol\"]")
        val names = "abcdefghi"
        for (index in 1 until names.length) {
            lines += "${names[index]}: &${names[index]} [${List(9) { "*${names[index - 1]}" }.joinToString(",")}]"
        }
        return lines.joinToString("\n")
    }
    @Test
    fun `plain merge key with an alias merges the anchored mapping`() {
        assertEquals(
            """{"base":{"x":1,"y":2},"m":{"x":1,"y":2,"z":3}}""",
            json("base: &b\n  x: 1\n  y: 2\nm:\n  <<: *b\n  z: 3\n")
        )
    }
    @Test
    fun `plain merge key with a sequence merges every mapping in order`() {
        assertEquals(
            """{"a":{"x":1},"b":{"y":2},"m":{"x":1,"y":2,"z":3}}""",
            json("a: &a {x: 1}\nb: &b {y: 2}\nm:\n  <<: [*a, *b]\n  z: 3\n")
        )
        assertEquals("""{"m":{"p":1,"q":2,"r":3}}""", json("m:\n  <<: [{p: 1}, {q: 2}]\n  r: 3\n"))
        assertEquals("""{"m":{"p":1,"r":3}}""", json("m:\n  <<: {p: 1}\n  r: 3\n"))
    }
    @Test
    fun `anchors on merged mappings keep their own structure`() {
        val yaml = "a: &a {x: 1}\nb: &b {y: 2}\nm: &m {<<: *a, z: 3}\nn: *m\nk: {<<: &s [*a, *b]}\nt: *s\n"
        assertEquals(
            """{"a":{"x":1},"b":{"y":2},"m":{"x":1,"z":3},"n":{"x":1,"z":3},"k":{"x":1,"y":2},"t":[{"x":1},{"y":2}]}""",
            json(yaml)
        )
    }
    @Test
    fun `quoted merge keys are ordinary keys`() {
        assertEquals("""{"<<":1}""", json("\"<<\": 1\n"))
        assertEquals("""{"<<":{"x":1}}""", json("'<<': {x: 1}\n"))
        assertEquals("""{"<<":"v"}""", json("!!str <<: v\n"))
    }
    @Test
    fun `merge key text in value or item position is a string`() {
        assertEquals("""{"a":"<<"}""", json("a: \"<<\"\n"))
        assertEquals("""{"a":"<<"}""", json("a: <<\n"))
        assertEquals("""["<<"]""", json("- \"<<\"\n"))
        assertEquals("""["<<","<<"]""", json("- <<\n- '<<'\n"))
        assertEquals("""{"a":["<<"],"b":["<<"]}""", json("a: &l [<<]\nb: *l\n"))
    }
    @Test
    fun `merge key without mapping value is rejected`() {
        listOf("m:\n  <<: 1\n", "m:\n  <<: [1]\n", "s: &s [1]\nm:\n  <<: *s\n", "m:\n  <<: [[{a: 1}]]\n").forEach { yaml ->
            val failure = assertFailsWith<JsonYamlDocuments.SyntaxFailure> { JsonYamlDocuments.readYaml(yaml) }
            assertTrue(failure.error.detail.contains("merge key '<<'"), failure.error.detail)
            assertTrue(failure.error.position != null, yaml)
        }
    }
    @Test
    fun `merge key strings are quoted on output and read back unchanged`() {
        val input = """{"<<":"<<","a":["<<"]}"""
        val yaml = JsonYamlTool.jsonToYaml(input)
        assertEquals("\"<<\": \"<<\"\na:\n- \"<<\"\n", yaml)
        assertEquals(input, JsonYamlTool.yamlToJson(yaml, 0))
    }
    @Test
    fun `validator parser shares merge handling and the alias expansion limit`() {
        JsonYamlDocuments.createYamlParser("\"<<\": <<\n").use { parser ->
            assertEquals(JsonToken.START_OBJECT, parser.nextToken())
            assertEquals(JsonToken.PROPERTY_NAME, parser.nextToken())
            assertEquals("<<", parser.currentName())
            assertEquals(JsonToken.VALUE_STRING, parser.nextToken())
            assertEquals("<<", parser.string)
        }
        val failure = assertFailsWith<StreamConstraintsException> {
            JsonYamlDocuments.createYamlParser(bomb()).use { parser -> while (parser.nextToken() != null) Unit }
        }
        assertTrue(failure.originalMessage.contains("too many events"), failure.originalMessage)
        val readFailure = assertFailsWith<JsonYamlDocuments.SyntaxFailure> { JsonYamlDocuments.readYaml(bomb()) }
        assertTrue(readFailure.error.detail.contains("too many events"), readFailure.error.detail)
    }
}
