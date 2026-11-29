package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Random
import javax.imageio.ImageIO
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 1: Base64 round-trip (Validates: Requirements 11.9)")
class Base64RoundTripPropertyTest {

    private val tool = Base64Tool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("inputs")
    fun decodeOfEncodeReproducesBytesForEveryVariant(case: RoundTripInput) {
        configurations.forEach { configuration ->
            val options = configuration.options + charsetOptions(case.charset)
            val encoded = tool.run(request(case.bytes, case.charset, options + (Base64Tool.MODE to Base64Tool.MODE_ENCODE)))
            val decodeOptions = options + (Base64Tool.MODE to Base64Tool.MODE_DECODE)
            val decoded = tool.run(request(encoded.output, case.charset, decodeOptions))
            assertContentEquals(case.bytes, decoded.output, "${case.label} with ${configuration.label}")
            assertEquals(
                case.bytes.size.toString(),
                decoded.details[Base64Tool.DETAIL_DECODED_BYTES],
                "${case.label} with ${configuration.label}"
            )
        }
    }

    private fun request(input: ByteArray, charset: Charset, options: Map<String, String>): UtilityRequest =
        UtilityRequest(input, null, options, charset, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun charsetOptions(charset: Charset): Map<String, String> = mapOf(
        Base64Tool.INPUT_CHARSET to charset.name(),
        Base64Tool.OUTPUT_CHARSET to charset.name()
    )

    data class RoundTripInput(val label: String, val bytes: ByteArray, val charset: Charset) {
        override fun toString(): String = label
    }

    data class EncodeConfiguration(val label: String, val options: Map<String, String>)

    companion object {

        private const val SEED = 20240611L

        private val wrapSettings: List<Pair<String, Map<String, String>>> = listOf(
            "unwrapped" to emptyMap(),
            "wrap 4 CRLF" to wrap(4, Base64LineSeparator.CRLF),
            "wrap 5 LF" to wrap(5, Base64LineSeparator.LF),
            "wrap 76 CR" to wrap(76, Base64LineSeparator.CR),
            "wrap 1024 LF" to wrap(1024, Base64LineSeparator.LF),
            "data uri" to mapOf(Base64Tool.DATA_URI to "true"),
            "data uri with wrap" to wrap(4, Base64LineSeparator.CRLF) + (Base64Tool.DATA_URI to "true")
        )

        private val configurations: List<EncodeConfiguration> = Base64Variant.entries.flatMap { variant ->
            wrapSettings.map { (label, options) ->
                EncodeConfiguration("${variant.name} $label", options + (Base64Tool.VARIANT to variant.name))
            }
        }

        private fun wrap(width: Int, separator: Base64LineSeparator): Map<String, String> = mapOf(
            Base64Tool.WRAP_LINES to "true",
            Base64Tool.WRAP_WIDTH to width.toString(),
            Base64Tool.LINE_SEPARATOR to separator.name
        )

        private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

        private fun randomBytes(size: Int, seed: Long): ByteArray = ByteArray(size).also { Random(seed).nextBytes(it) }

        private fun pngBytes(): ByteArray {
            val image = BufferedImage(4, 3, BufferedImage.TYPE_INT_ARGB)
            image.setRGB(0, 0, 0xFFFF0000.toInt())
            image.setRGB(3, 2, 0x8000FF00.toInt())
            val buffer = ByteArrayOutputStream()
            ImageIO.write(image, "png", buffer)
            return buffer.toByteArray()
        }

        private fun input(label: String, bytes: ByteArray, charset: Charset = Charsets.UTF_8): RoundTripInput =
            RoundTripInput(label, bytes, charset)

        private val multiLineText = "first line\r\nzweite Zeile: \u00e4\u00f6\u00fc\u00df\nthird \u00e9\u00e8 line\n\n"

        @JvmStatic
        fun inputs(): List<RoundTripInput> = listOf(
            input("empty", ByteArray(0)),
            input("one byte", bytes(0x00)),
            input("two bytes", bytes(0xFF, 0xFE)),
            input("three bytes", "abc".toByteArray(Charsets.US_ASCII)),
            input("four bytes", bytes(0x01, 0x80, 0x7F, 0xFF)),
            input("alphabet-specific characters", bytes(0xFB, 0xFF, 0xBF, 0xFB, 0xFF, 0xBF)),
            input("all 256 byte values", ByteArray(256) { it.toByte() }),
            input("57 random bytes", randomBytes(57, SEED)),
            input("1000 random bytes", randomBytes(1000, SEED + 1)),
            input("random bytes read as latin-1", randomBytes(301, SEED + 2), Charsets.ISO_8859_1),
            input("multi-line utf-8 text", (multiLineText + "\u65e5\u672c\u8a9e \uD83D\uDE00\n").toByteArray(Charsets.UTF_8)),
            input("multi-line latin-1 text", multiLineText.toByteArray(Charsets.ISO_8859_1), Charsets.ISO_8859_1),
            input(
                "multi-line windows-1252 text",
                (multiLineText + "\u20ac \u201cquoted\u201d\r\n").toByteArray(Charset.forName("windows-1252")),
                Charset.forName("windows-1252")
            ),
            input("multi-line utf-16le text", multiLineText.toByteArray(Charsets.UTF_16LE), Charsets.UTF_16LE),
            input("small png image", pngBytes())
        )
    }
}
