package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.cfg.JsonNodeFeature
import tools.jackson.databind.json.JsonMapper

@DisplayName("Feature: dev-utils, Property 5: JSON parse-format-parse round-trip (Validates: Requirements 20.7)")
class JsonFormatRoundTripPropertyTest {
    private val tool = JsonFormatterTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("documents")
    fun formattedOutputParsesToTheInputTree(document: JsonDocument) {
        val reference = parse(document.bytes)
        settings.forEach { setting ->
            val output = format(document.bytes, setting)
            assertFalse(output.startsWith(BYTE_ORDER_MARK), "$setting emitted a byte order mark")
            val reparsed = parse(output.toByteArray(Charsets.UTF_8))
            assertEquals(valueOf(reference), valueOf(reparsed), "$setting changed the document value")
            if (!setting.sortKeys) {
                assertEquals(keyOrder(reference), keyOrder(reparsed), "$setting changed the key order")
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("documents")
    fun formattingTheFormattedOutputIsIdempotent(document: JsonDocument) {
        settings.forEach { setting ->
            val once = format(document.bytes, setting)
            val twice = format(once.toByteArray(Charsets.UTF_8), setting)
            assertEquals(once, twice, "$setting is not idempotent")
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("documents")
    fun minifyingPrettyOutputEqualsMinifyingTheInput(document: JsonDocument) {
        settings.filter { it.mode == JsonFormatterTool.MODE_PRETTY }.forEach { setting ->
            val minify = setting.copy(mode = JsonFormatterTool.MODE_MINIFY)
            val pretty = format(document.bytes, setting)
            val expected = format(document.bytes, minify)
            assertEquals(expected, format(pretty.toByteArray(Charsets.UTF_8), minify), "$setting then minify differs")
        }
    }

    private fun format(input: ByteArray, setting: FormatSetting): String {
        val request = UtilityRequest(
            input,
            null,
            setting.options(),
            Charsets.UTF_8,
            CancellationToken.NEVER,
            ProgressSink.IGNORED
        )
        return String(tool.run(request).output, Charsets.UTF_8)
    }

    private fun parse(bytes: ByteArray): JsonNode = referenceMapper.readTree(bytes)

    private fun valueOf(node: JsonNode): Any? = when {
        node.isObject -> node.properties().associate { (key, child) -> key to valueOf(child) }
        node.isArray -> (0 until node.size()).map { valueOf(node.get(it)) }
        node.isNumber -> node.decimalValue()
        node.isString -> node.stringValue()
        node.isBoolean -> node.booleanValue()
        node.isNull -> null
        else -> error("Unexpected node type ${node.nodeType}")
    }

    private fun keyOrder(node: JsonNode, path: String = "$"): List<String> = when {
        node.isObject -> node.properties().flatMap { (key, child) ->
            listOf("$path.$key") + keyOrder(child, "$path.$key")
        }
        node.isArray -> node.withIndex().flatMap { (index, child) -> keyOrder(child, "$path[$index]") }
        else -> emptyList()
    }

    data class FormatSetting(val mode: String, val indentWidth: Int, val tabs: Boolean, val sortKeys: Boolean) {
        fun options(): Map<String, String> = mapOf(
            JsonFormatterTool.OPTION_MODE to mode,
            JsonFormatterTool.OPTION_INDENT_WIDTH to indentWidth.toString(),
            JsonFormatterTool.OPTION_INDENT_STYLE to if (tabs) JsonFormatterTool.INDENT_TABS else JsonFormatterTool.INDENT_SPACES,
            JsonFormatterTool.OPTION_SORT_KEYS to sortKeys.toString()
        )
    }

    class JsonDocument(private val label: String, val bytes: ByteArray) {
        override fun toString(): String = label
    }

    companion object {
        private const val BYTE_ORDER_MARK = "\uFEFF"
        private const val DEEP_LEVELS = 100

        private val referenceMapper: JsonMapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build()

        private val settings: List<FormatSetting> = listOf(false, true).flatMap { sortKeys ->
            listOf(
                FormatSetting(JsonFormatterTool.MODE_PRETTY, JsonFormatterTool.MIN_INDENT_WIDTH, false, sortKeys),
                FormatSetting(JsonFormatterTool.MODE_PRETTY, JsonFormatterTool.DEFAULT_INDENT_WIDTH, false, sortKeys),
                FormatSetting(JsonFormatterTool.MODE_PRETTY, 4, false, sortKeys),
                FormatSetting(JsonFormatterTool.MODE_PRETTY, JsonFormatterTool.MAX_INDENT_WIDTH, false, sortKeys),
                FormatSetting(JsonFormatterTool.MODE_PRETTY, JsonFormatterTool.DEFAULT_INDENT_WIDTH, true, sortKeys),
                FormatSetting(JsonFormatterTool.MODE_MINIFY, JsonFormatterTool.DEFAULT_INDENT_WIDTH, false, sortKeys)
            )
        }

        private fun document(label: String, text: String): JsonDocument =
            JsonDocument(label, text.toByteArray(Charsets.UTF_8))

        private fun deepDocument(): String {
            val open = (0 until DEEP_LEVELS).joinToString("") { if (it % 2 == 0) "{\"k$it\":" else "[" }
            val close = (DEEP_LEVELS - 1 downTo 0).joinToString("") { if (it % 2 == 0) "}" else "]" }
            return open + "\"leaf\"" + close
        }

        @JvmStatic
        fun documents(): List<JsonDocument> = listOf(
            document("top-level string", "\"plain text\""),
            document("top-level number", "42"),
            document("top-level true", "true"),
            document("top-level null", "null"),
            document("empty object", "{}"),
            document("empty array", "[]"),
            document("empty containers nested", """{"o":{},"a":[],"m":[{},[],[[]],{"x":{}}]}"""),
            document(
                "nested objects and arrays out of key order",
                """{"zeta":1,"alpha":{"y":[1,2,{"b":true,"a":false}],"x":null},"mid":[["n"],{"q":"r"}]}"""
            ),
            document(
                "escaped strings",
                """{"nul":"a\u0000b","quote":"say \"hi\"","backslash":"C:\\dir\\","slash":"a\/b","controls":"\b\f\n\r\t"}"""
            ),
            document(
                "unicode and emoji",
                """["日本語","Ελληνικά","\uD83D\uDE00","😀🎉","\u00e9e\u0301","\u2028\u2029"]"""
            ),
            document(
                "big integers beyond long",
                """[9223372036854775807,9223372036854775808,-9223372036854775809,123456789012345678901234567890]"""
            ),
            document("decimals with trailing zeros", """[0.1000,1.0,100.00,-2.50,3.14159265358979323846264338327950288]"""),
            document("exponents beyond double range", """[1e400,-1E-400,2.5e+10,6.02E23,1e-7,1.5e1,100e-2]"""),
            document("negative zero forms", """[-0,-0.0,-0e0,0,0.0]"""),
            document("deep nesting of 100 levels", deepDocument()),
            document(
                "special character keys",
                """{"":0,"  ":1,"a.b":2,"$":3,"日本":4,"line\nbreak":5,"q\"uote":6,"\\":7,"😀":8,"A":9,"a":10}"""
            ),
            document("leading byte order mark", "$BYTE_ORDER_MARK{\"b\":[1,2.0],\"a\":\"x\"}"),
            document("surrounding whitespace and line endings", " \r\n\t{ \"a\" : [ 1 , { } ] , \"b\" : \"c\" }\r\n "),
            document("mixed array of scalars", """[1,-1,1.5,"s",true,false,null,{},[]]""")
        )
    }
}
