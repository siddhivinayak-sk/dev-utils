package com.sk.devutils.util.text

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.printableAscii
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName

class TextEncodingRoundTripPropertyTest {

    private val catalog = TextTransformActions.catalog()
    private val runner = TextActionRunner()

    private fun run(id: String, input: String, params: Map<String, String>): String {
        val action = assertNotNull(catalog.find(id), "missing action $id")
        return assertIs<TextRunOutcome.Completed>(runner.run(action, input, null, params)).output
    }

    private val texts: Arb<String> = Arb.choice(
        Arb.string(0..40, Codepoint.printableAscii()),
        Arb.string(0..40, Arb.choice(Arb.int(0x20..0x7E), Arb.int(0xA0..0x2FFF), Arb.int(0x1F300..0x1F64F)).map(::Codepoint)),
        Arb.string(0..40, Codepoint.alphanumeric())
    ).map { it.replace("\r", "") }
        .filter { text -> text == String(text.toByteArray(Charsets.UTF_8), Charsets.UTF_8) }

    private val separators = Arb.element(" ", ",", ":")

    private val pairs: List<Triple<String, String, Map<String, String>>> = listOf(
        Triple("convert.text.hex", "convert.hex.text", emptyMap()),
        Triple("convert.text.hex", "convert.hex.text", mapOf("case" to "lower", "separator" to ",")),
        Triple("convert.text.binary", "convert.binary.text", emptyMap()),
        Triple("convert.text.base64", "convert.base64.text", emptyMap()),
        Triple("convert.text.base64", "convert.base64.text", mapOf("variant" to "url", "padding" to "no")),
        Triple("convert.url.encode", "convert.url.decode", emptyMap()),
        Triple("convert.url.encode", "convert.url.decode", mapOf("space" to "plus")),
        Triple("convert.text.unicode", "convert.unicode.text", emptyMap()),
        Triple("convert.text.unicode", "convert.unicode.text", mapOf("scope" to "all")),
        Triple("convert.text.html", "convert.html.text", emptyMap()),
        Triple("escape.json", "unescape.json", emptyMap()),
        Triple("escape.java", "unescape.java", emptyMap()),
        Triple("escape.xml", "unescape.xml", emptyMap()),
        Triple("escape.csv", "unescape.csv", emptyMap()),
        Triple("escape.regex", "unescape.regex", emptyMap())
    )

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: devutils-v1-1-expansion, Property 5: Text encoding round trips (Validates: Requirements 11.10)")
    fun encodingThenDecodingReturnsTheOriginalText(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 100), texts, Arb.element(pairs)) { text, (encode, decode, params) ->
            val encoded = run(encode, text, params)
            assertEquals(text, run(decode, encoded, params), "$encode/$decode with $params on <$text>")
        }
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: devutils-v1-1-expansion, Property 5: Text encoding round trips (Validates: Requirements 11.10)")
    fun hexAndBinaryRoundTripWithAnySeparator(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 100), texts, separators) { text, separator ->
            val hex = run("convert.text.hex", text, mapOf("separator" to separator))
            assertEquals(text, run("convert.hex.text", hex, emptyMap()))
            val binary = run("convert.text.binary", text, mapOf("separator" to " "))
            assertEquals(text, run("convert.binary.text", binary, emptyMap()))
        }
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: devutils-v1-1-expansion, Property 5: Text encoding round trips (Validates: Requirements 11.10)")
    fun legacyCharsetsRoundTripWhenTheyCanRepresentTheText(): Unit = runBlocking {
        val latin = Arb.string(0..40, Codepoint.printableAscii())
        checkAll(PropTestConfig(iterations = 100), latin, Arb.element("ISO-8859-1", "UTF-16", "windows-1252", "US-ASCII")) { text, charset ->
            val params = mapOf("charset" to charset)
            assertEquals(text, run("convert.hex.text", run("convert.text.hex", text, params), params))
            assertEquals(text, run("convert.base64.text", run("convert.text.base64", text, params), params))
            assertEquals(text, run("convert.url.decode", run("convert.url.encode", text, params), params))
        }
    }
}
