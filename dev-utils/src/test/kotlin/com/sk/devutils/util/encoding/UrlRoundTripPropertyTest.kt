package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.charset.Charset
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 8: URL encoding round-trip (Validates: Requirements 33.5)")
class UrlRoundTripPropertyTest {
    private val tool = UrlTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("texts")
    fun componentEncodeThenDecodeReproducesText(case: TextCase) {
        val charsets = applicable(COMPONENT_CHARSETS, case.text)
        assertTrue(Charsets.UTF_8 in charsets)
        for (charset in charsets) {
            val encoded = run(case.text, UrlTool.MODE_ENCODE, UrlTool.SCOPE_COMPONENT, charset)
            assertTrue(encoded.all { it.code < 0x80 && !it.isWhitespace() }, "${charset.name()}: $encoded")
            assertEquals(case.text, run(encoded, UrlTool.MODE_DECODE, UrlTool.SCOPE_COMPONENT, charset), charset.name())
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("texts")
    fun fullUrlEncodeThenDecodeReproducesText(case: TextCase) {
        val charsets = applicable(FULL_URL_CHARSETS, case.text)
        assertTrue(Charsets.UTF_8 in charsets)
        for (charset in charsets) {
            val encoded = run(case.text, UrlTool.MODE_ENCODE, UrlTool.SCOPE_FULL_URL, charset)
            assertEquals(case.text, run(encoded, UrlTool.MODE_DECODE, UrlTool.SCOPE_COMPONENT, charset), charset.name())
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pairCases")
    fun buildFromPairsThenParseReproducesPairs(case: PairCase) {
        val lines = case.pairs.joinToString("\n") { (name, value) -> "$name=$value" }
        val charsets = applicable(FULL_URL_CHARSETS, lines)
        assertTrue(Charsets.UTF_8 in charsets)
        for (charset in charsets) {
            val built = tool.run(request(lines, UrlTool.MODE_BUILD, UrlTool.SCOPE_COMPONENT, charset))
            assertEquals(PreviewModel.KeyValueTable(case.pairs), built.preview, charset.name())
            val query = built.output.toString(Charsets.UTF_8)
            val parsed = tool.run(request(query, UrlTool.MODE_PARSE, UrlTool.SCOPE_COMPONENT, charset))
            assertEquals(PreviewModel.KeyValueTable(case.pairs), parsed.preview, "${charset.name()}: $query")
        }
    }

    private fun applicable(charsets: List<Charset>, text: String): List<Charset> =
        charsets.filter { it.newEncoder().canEncode(text) }

    private fun run(text: String, mode: String, scope: String, charset: Charset): String =
        tool.run(request(text, mode, scope, charset)).output.toString(Charsets.UTF_8)

    private fun request(text: String, mode: String, scope: String, charset: Charset) = UtilityRequest(
        input = text.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = mapOf(
            UrlTool.OPTION_MODE to mode,
            UrlTool.OPTION_SCOPE to scope,
            UrlTool.OPTION_CHARSET to charset.name()
        ),
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    data class TextCase(val label: String, val text: String) {
        override fun toString(): String = label
    }

    data class PairCase(val label: String, val pairs: List<Pair<String, String>>) {
        override fun toString(): String = label
    }

    companion object {
        private val COMPONENT_CHARSETS = listOf(Charsets.UTF_8, Charsets.ISO_8859_1, Charsets.UTF_16)
        private val FULL_URL_CHARSETS = listOf(Charsets.UTF_8, Charsets.ISO_8859_1)

        @JvmStatic
        fun texts(): List<TextCase> = listOf(
            TextCase("empty", ""),
            TextCase("ascii unreserved only", "AZaz09-._~"),
            TextCase("all reserved characters", ":/?#[]@!$&'()*+,;="),
            TextCase("other ascii punctuation", "\"<>\\^`{|} "),
            TextCase("percent and plus literals", "100% + 50%25 a+b %2B %"),
            TextCase("spaces and control whitespace", "  a  b \tc\nd\r\n "),
            TextCase("latin-1 accented", "café crème naïve ß"),
            TextCase("cjk", "日本語のテキスト 中文 한국어"),
            TextCase("emoji surrogate pair", "smile \uD83D\uDE00 rocket \uD83D\uDE80"),
            TextCase(
                "full url with query and fragment",
                "https://user:pw@ex.com:8080/p a/é?q=1&r=a b+c%&s=日本#frag ment"
            ),
            TextCase("query-like text with = & #", "k=v&x=a=b&y=#z&&=")
        )

        @JvmStatic
        fun pairCases(): List<PairCase> = listOf(
            PairCase("simple ascii pairs", listOf("a" to "1", "b" to "2")),
            PairCase("values containing = & #", listOf("q" to "x=y&z#w", "eq" to "==", "amp" to "&&")),
            PairCase("names containing & and #", listOf("k&#" to "v", "#" to "&")),
            PairCase("plus and percent literals", listOf("p+q" to "1+1=2", "pct" to "100%", "esc" to "%2B")),
            PairCase("spaces in names and values", listOf("full name" to "John  Smith", " lead" to "trail ")),
            PairCase("empty name and empty value", listOf("flag" to "", "" to "only value")),
            PairCase("reserved characters and duplicates", listOf("r" to ":/?[]@!$'()*,;", "d" to "1", "d" to "2")),
            PairCase("non-ascii names and values", listOf("名前" to "値 \uD83D\uDE00", "café" to "crème"))
        )
    }
}
