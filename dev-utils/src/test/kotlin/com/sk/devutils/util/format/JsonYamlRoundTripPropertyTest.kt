package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import tools.jackson.databind.JsonNode

@DisplayName("Feature: dev-utils, Property 6: JSON and YAML conversion round-trip (Validates: Requirements 21.5)")
class JsonYamlRoundTripPropertyTest {
    private val tool = JsonYamlTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("documents")
    fun pureConversionReproducesTheJsonTree(document: JsonDocument) {
        settings.forEach { setting ->
            val input = document.inputFor(setting)
            val yaml = JsonYamlTool.jsonToYaml(input, setting.multiDocument, setting.startMarker)
            assertMarker(yaml, setting)
            val json = JsonYamlTool.yamlToJson(yaml, setting.jsonIndent, setting.multiDocument)
            assertSameTree(input, json, "$setting via\n$yaml")
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("documents")
    fun runConversionReproducesTheJsonTree(document: JsonDocument) {
        settings.forEach { setting ->
            val input = document.inputFor(setting)
            val yaml = run(input, setting.toYamlOptions())
            assertMarker(yaml, setting)
            val json = run(yaml, setting.toJsonOptions())
            assertSameTree(input, json, "$setting via\n$yaml")
            assertEquals(JsonYamlTool.yamlToJson(yaml, setting.jsonIndent, setting.multiDocument), json, "$setting")
        }
    }

    private fun run(text: String, options: Map<String, String>): String {
        val request = UtilityRequest(
            text.toByteArray(Charsets.UTF_8),
            null,
            options,
            Charsets.UTF_8,
            CancellationToken.NEVER,
            ProgressSink.IGNORED
        )
        return String(tool.run(request).output, Charsets.UTF_8)
    }

    private fun assertMarker(yaml: String, setting: ConversionSetting) {
        if (setting.startMarker && yaml.isNotEmpty()) {
            assertTrue(yaml.startsWith("---"), "$setting omitted the start marker:\n$yaml")
        }
    }

    private fun assertSameTree(original: String, roundTripped: String, context: String) {
        val expected = JsonYamlDocuments.readJson(original)
        val actual = JsonYamlDocuments.readJson(roundTripped)
        assertEquals(expected, actual, "tree changed for $context")
        assertEquals(keyOrder(expected), keyOrder(actual), "key order changed for $context")
    }

    private fun keyOrder(node: JsonNode, path: String = "$"): List<String> = when {
        node.isObject -> node.properties().flatMap { (key, child) ->
            listOf("$path.$key") + keyOrder(child, "$path.$key")
        }
        node.isArray -> node.withIndex().flatMap { (index, child) -> keyOrder(child, "$path[$index]") }
        else -> emptyList()
    }

    data class ConversionSetting(val jsonIndent: Int, val startMarker: Boolean, val multiDocument: Boolean) {
        fun toYamlOptions(): Map<String, String> = mapOf(
            JsonYamlTool.DIRECTION to JsonYamlTool.Direction.JSON_TO_YAML.name,
            JsonYamlTool.MULTI_DOCUMENT to multiDocument.toString(),
            JsonYamlTool.DOCUMENT_START_MARKER to startMarker.toString()
        )

        fun toJsonOptions(): Map<String, String> = mapOf(
            JsonYamlTool.DIRECTION to JsonYamlTool.Direction.YAML_TO_JSON.name,
            JsonYamlTool.JSON_INDENT to jsonIndent.toString(),
            JsonYamlTool.MULTI_DOCUMENT to multiDocument.toString()
        )
    }

    class JsonDocument(private val label: String, private val text: String) {
        private val isArray = JsonYamlDocuments.readJson(text).isArray

        fun inputFor(setting: ConversionSetting): String =
            if (setting.multiDocument && !isArray) "[$text]" else text

        override fun toString(): String = label
    }

    companion object {
        private const val DEEP_LEVELS = 100

        private val settings: List<ConversionSetting> = listOf(0, 2, 4).flatMap { indent ->
            listOf(false, true).flatMap { marker ->
                listOf(false, true).map { multi -> ConversionSetting(indent, marker, multi) }
            }
        }

        private fun quoted(values: List<String>): String = values.joinToString(",", "[", "]") { "\"$it\"" }

        private val lookalikes = listOf(
            "true", "false", "yes", "no", "on", "off", "y", "n", "null", "Null", "~", "123", "-7", "1e3", "1.5",
            ".inf", ".nan", "0x1F", "0o17", "017", "1_000", "", "a: b", "- x", "#c", "&a", "*a", "!t", "%y",
            "@at", "`tick", "|", ">", "?", "{x}", "[y]", "'single'", "2024-01-02", "12:30:00", "<<"
        )

        private fun deepObjects(): String =
            (0 until DEEP_LEVELS).joinToString("") { "{\"k$it\":" } + "\"leaf\"" + "}".repeat(DEEP_LEVELS)

        private fun deepMixed(): String {
            val open = (0 until DEEP_LEVELS).joinToString("") { if (it % 2 == 0) "[" else "{\"k$it\":" }
            val close = (DEEP_LEVELS - 1 downTo 0).joinToString("") { if (it % 2 == 0) "]" else "}" }
            return open + "1" + close
        }

        @JvmStatic
        fun documents(): List<JsonDocument> = listOf(
            JsonDocument("top-level string", "\"plain text\""),
            JsonDocument("top-level integer", "42"),
            JsonDocument("top-level double", "3.14"),
            JsonDocument("top-level true", "true"),
            JsonDocument("top-level false", "false"),
            JsonDocument("top-level null", "null"),
            JsonDocument("empty object", "{}"),
            JsonDocument("empty array", "[]"),
            JsonDocument(
                "nested structures out of key order",
                """{"zeta":1,"alpha":{"y":[1,2,{"b":true,"a":false}],"x":null},"mid":[["n"],{"q":"r"}],"e":{},"f":[]}"""
            ),
            JsonDocument("yaml lookalike strings as documents", quoted(lookalikes)),
            JsonDocument(
                "yaml lookalike strings as values",
                lookalikes.withIndex().joinToString(",", "{", "}") { (index, value) -> "\"v$index\":\"$value\"" }
            ),
            JsonDocument(
                "surrounding whitespace strings",
                """[" leading","trailing "," both "," ","\t","tab\there","  - x","a :b"]"""
            ),
            JsonDocument(
                "multi-line strings",
                """{"two":"line1\nline2","trailing":"end\n","blank":"\n\n","crlf":"a\r\nb","indented":"x\n  y\n","quote":"say \"hi\"\n'ok'"}"""
            ),
            JsonDocument(
                "unicode and emoji",
                """["日本語","Ελληνικά","\uD83D\uDE00","😀🎉","\u00e9e\u0301","\u2028\u2029","\u0000\u0007","\uFEFFbom"]"""
            ),
            JsonDocument(
                "special and numeric-looking keys",
                """{"":0,"  ":1,"1":2,"0x1F":3,"true":4,"null":5,"~":6,"a: b":7,"- x":8,"#c":9,"&a":10,"*a":11,"!t":12,"日本":13,"😀":14,"line\nbreak":15,"q\"uote":16,"? k":17,"<<":18,"1.5":19}"""
            ),
            JsonDocument(
                "finite doubles",
                """[0.0,-0.0,0.1,-2.5,1.5e-10,6.02E23,1.0E300,1.7976931348623157E308,4.9E-324,123456.789]"""
            ),
            JsonDocument(
                "integers within and beyond long",
                """[0,-1,2147483647,2147483648,-2147483649,9223372036854775807,-9223372036854775808,9223372036854775808,-9223372036854775809,123456789012345678901234567890]"""
            ),
            JsonDocument("deep nesting of 100 objects", deepObjects()),
            JsonDocument("deep nesting of 100 mixed levels", deepMixed()),
            JsonDocument("mixed array of scalars and containers", """[1,-1,1.5,"s",true,false,null,{},[],{"a":[null]},[[]]]""")
        )
    }
}
