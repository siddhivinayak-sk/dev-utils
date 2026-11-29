package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.charset.Charset
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 4: HTML entity round-trip (Validates: Requirements 18.6)")
class HtmlEntityRoundTripPropertyTest {

    private val tool = HtmlEntityTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun codecEncodeThenDecodeReproducesText(case: RoundTripCase) {
        for (target in targets) {
            for (set in HtmlEntitySet.entries) {
                for (scope in HtmlEntityScope.entries) {
                    val encoded = HtmlEntityCodec.encode(case.text, set, scope, target)
                    val decoded = HtmlEntityCodec.decode(encoded.text)
                    assertEquals(case.text, decoded.text, "$set $scope ${target.name()}")
                    assertEquals(encoded.entities, decoded.resolved, "$set $scope ${target.name()}")
                }
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("runnableCases")
    fun toolRunEncodeThenDecodeReproducesText(case: RoundTripCase) {
        for (set in HtmlEntitySet.entries) {
            for (scope in HtmlEntityScope.entries) {
                val encoded = tool.run(request(case.text.toByteArray(Charsets.UTF_8), encodeOptions(set, scope)))
                val decoded = tool.run(request(encoded.output, decodeOptions))
                assertEquals(case.text, decoded.output.toString(Charsets.UTF_8), "$set $scope")
                assertTrue(decoded.warnings.isEmpty(), "$set $scope")
            }
        }
    }

    private fun request(input: ByteArray, options: Map<String, String>): UtilityRequest =
        UtilityRequest(input, null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun encodeOptions(set: HtmlEntitySet, scope: HtmlEntityScope): Map<String, String> = mapOf(
        HtmlEntityTool.MODE to HtmlEntityMode.ENCODE.name,
        HtmlEntityTool.ENTITY_SET to set.name,
        HtmlEntityTool.SCOPE to scope.name,
        HtmlEntityTool.CHARSET to "UTF-8"
    )

    data class RoundTripCase(val label: String, val text: String, val runnable: Boolean) {
        override fun toString(): String = label
    }

    companion object {

        private val targets: List<Charset> = listOf(Charsets.UTF_8, Charsets.ISO_8859_1, Charsets.US_ASCII)

        private val decodeOptions = mapOf(
            HtmlEntityTool.MODE to HtmlEntityMode.DECODE.name,
            HtmlEntityTool.CHARSET to "UTF-8"
        )

        private fun case(label: String, text: String, runnable: Boolean = true): RoundTripCase =
            RoundTripCase(label, text, runnable)

        @JvmStatic
        fun cases(): List<RoundTripCase> = listOf(
            case("empty", ""),
            case("single ascii character", "a"),
            case("plain ascii sentence", "The quick brown fox jumps over the lazy dog 0123456789"),
            case("five reserved characters", "&<>\"'"),
            case("markup with attributes", "<a href=\"x?a=1&b=2\" title='Tom & Jerry'>link</a>"),
            case("existing named entity text", "&amp; &lt;p&gt; &eacute; &nbsp;"),
            case("existing numeric entity text", "&#65; &#x41; &#X1F600; &#0065;"),
            case("bare and malformed ampersands", "& && &; &# &#; &#x; &amp &bogus; tail&"),
            case("latin-1 accents", "café naïve Ünïcødé ÀÉÎÕÜ ñ ß ÿ"),
            case("greek letters", "αβγδ ΩΣΔ λόγος"),
            case("math symbols", "∀x ∈ ℝ: x² ≥ 0 ∑ ∏ √ ∞ ≠ ≤"),
            case("cjk text", "日本語テキスト 中文 한국어"),
            case("emoji surrogate pairs", "\uD83D\uDE00\uD83D\uDC4D\uD83C\uDDE9\uD83C\uDDEA"),
            case("characters without a named entity", "ā ő ₹ ∯ ⅓ ☃ \u0100"),
            case("ascii control characters", "\u0000\u0001\t\n\r\u001F\u007F"),
            case("c1 control characters", "\u0080\u0085\u009F"),
            case("mixed everything", "<b>\"Ünïcødé\" & 'quotes' € ∑ 日 \uD83D\uDE00</b>\r\n"),
            case("lone high and low surrogates", "a\uD800b\uDFFFc", runnable = false)
        )

        @JvmStatic
        fun runnableCases(): List<RoundTripCase> = cases().filter { it.runnable }
    }
}
