package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.encoding.DecodeResult
import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.util.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 3: Gzip round-trip (Validates: Requirements 16.6)")
class GzipRoundTripPropertyTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun decompressOfCompressReproducesOriginalBytes(case: GzipRoundTripCase) {
        val tool = case.maxOutputBytes?.let { GzipTool(it) } ?: GzipTool()
        for (level in LEVELS) {
            val encoded = compress(tool, case, level)
            val compressed = assertIs<DecodeResult.Success>(EncodingCodec.decode(encoded, EncodingScheme.BASE64)).bytes
            val inputs = linkedMapOf(
                GzipTool.InputEncoding.BASE64 to encoded.toByteArray(Charsets.UTF_8),
                GzipTool.InputEncoding.HEX to EncodingCodec.encode(compressed, EncodingScheme.HEX).toByteArray(Charsets.UTF_8),
                GzipTool.InputEncoding.RAW to compressed
            )
            for ((encoding, input) in inputs) {
                val options = decompressOptions(case.algorithm, encoding)
                val label = "${case.label} level=$level encoding=$encoding"
                assertEquals(emptyList(), tool.validate(request(input, options)), label)
                assertContentEquals(case.input, tool.run(request(input, options)).output, label)
            }
        }
    }

    private fun compress(tool: GzipTool, case: GzipRoundTripCase, level: Int): String {
        val options = mapOf(
            GzipTool.DIRECTION to GzipTool.Direction.COMPRESS.name,
            GzipTool.ALGORITHM to case.algorithm.name,
            GzipTool.LEVEL to level.toString()
        )
        return String(tool.run(request(case.input, options)).output, Charsets.UTF_8)
    }

    private fun decompressOptions(algorithm: GzipTool.Algorithm, encoding: GzipTool.InputEncoding) = mapOf(
        GzipTool.DIRECTION to GzipTool.Direction.DECOMPRESS.name,
        GzipTool.ALGORITHM to algorithm.name,
        GzipTool.INPUT_ENCODING to encoding.name
    )

    private fun request(input: ByteArray, options: Map<String, String>) =
        UtilityRequest(input, null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    class GzipRoundTripCase(
        val label: String,
        val input: ByteArray,
        val algorithm: GzipTool.Algorithm,
        val maxOutputBytes: Long?
    ) {
        override fun toString(): String = "$label [$algorithm]"
    }

    companion object {

        private val LEVELS = listOf(0, 1, 6, 9)
        private const val LIMIT_BYTES = 64L

        private fun randomBytes(size: Int): ByteArray = ByteArray(size).also { Random(0x5EED).nextBytes(it) }

        private val inputs: List<Triple<String, ByteArray, Long?>> = listOf(
            Triple("empty", ByteArray(0), null),
            Triple("single byte", byteArrayOf(0x7F), null),
            Triple("all 256 byte values", ByteArray(256) { it.toByte() }, null),
            Triple("highly repetitive", "abc".repeat(20_000).toByteArray(Charsets.UTF_8), null),
            Triple("fixed-seed random", randomBytes(100_000), null),
            Triple("utf-8 multibyte text", "日本語 Ελληνικά é \uD83D\uDE00\n".repeat(50).toByteArray(Charsets.UTF_8), null),
            Triple("exactly at output limit", randomBytes(LIMIT_BYTES.toInt()), LIMIT_BYTES)
        )

        @JvmStatic
        fun cases(): List<GzipRoundTripCase> = inputs.flatMap { (label, bytes, limit) ->
            GzipTool.Algorithm.entries.map { GzipRoundTripCase(label, bytes, it, limit) }
        }
    }
}
