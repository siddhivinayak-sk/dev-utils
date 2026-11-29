package com.sk.cryptoutils.crypto.encoding

import kotlin.test.assertContentEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource

class EncodingRoundTripTest {

    @DisplayName("Property 24: encode then decode yields original bytes (Validates: Requirements 31.6)")
    @ParameterizedTest(name = "{0}")
    @MethodSource("roundTripCases")
    fun encodeThenDecodeYieldsOriginalBytes(
        label: String,
        scheme: EncodingScheme,
        input: ByteArray
    ) {
        val encoded = EncodingCodec.encode(input, scheme)
        val decoded = EncodingCodec.decode(encoded, scheme)
        assertTrue(decoded is DecodeResult.Success, "decode failed for $label")
        assertContentEquals(input, (decoded as DecodeResult.Success).bytes, label)
    }

    companion object {

        private val byteSafeSchemes = listOf(
            EncodingScheme.HEX,
            EncodingScheme.BASE64,
            EncodingScheme.BASE64_MIME,
            EncodingScheme.BASE64URL,
            EncodingScheme.BASE64URL_NO_PADDING,
            EncodingScheme.BASE32,
            EncodingScheme.BASE58,
            EncodingScheme.URL_PERCENT,
            EncodingScheme.QUOTED_PRINTABLE,
            EncodingScheme.BINARY_STRING
        )

        private val textSchemes = listOf(
            EncodingScheme.UTF_8,
            EncodingScheme.HTML_ENTITIES,
            EncodingScheme.UNICODE_ESCAPE
        )

        private fun binarySamples(): List<Pair<String, ByteArray>> =
            listOf(
                "empty" to ByteArray(0),
                "zeroByte" to byteArrayOf(0),
                "maxByte" to byteArrayOf(0xFF.toByte()),
                "oneByte" to byteArrayOf(0x01),
                "asciiText" to "Hello".toByteArray(Charsets.UTF_8),
                "zeroAndMax" to byteArrayOf(0, 0xFF.toByte()),
                "sevenBytes" to byteArrayOf(1, 2, 3, 4, 5, 6, 7),
                "leadingZeros" to byteArrayOf(0, 0, 1),
                "deadbeef" to byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()),
                "allByteValues" to ByteArray(256) { it.toByte() }
            )

        private fun textSamples(): List<Pair<String, ByteArray>> =
            listOf(
                "emptyText" to "",
                "singleLetter" to "A",
                "asciiSentence" to "Hello, World!",
                "digits" to "1234567890",
                "htmlMarkup" to "a&b<c>d\"e'f",
                "backslashes" to "path\\to\\file",
                "latinAccents" to "café",
                "cjkText" to "日本語",
                "spacedEquals" to "crypto = utils",
                "lineBreaks" to "line1\nline2"
            ).map { (label, value) -> label to value.toByteArray(Charsets.UTF_8) }

        @JvmStatic
        fun roundTripCases(): List<Arguments> {
            val cases = mutableListOf<Arguments>()
            for (scheme in byteSafeSchemes) {
                for ((label, bytes) in binarySamples()) {
                    cases.add(arguments("${scheme.name}-$label", scheme, bytes))
                }
            }
            for (scheme in textSchemes) {
                for ((label, bytes) in textSamples()) {
                    cases.add(arguments("${scheme.name}-$label", scheme, bytes))
                }
            }
            return cases
        }
    }
}
