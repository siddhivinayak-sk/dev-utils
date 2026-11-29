package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.encoding.DecodeResult
import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.app.UtilityOutcome
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Random
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GzipToolTest {
    private val tool = GzipTool()
    private val sample = "The quick brown fox jumps over the lazy dog. ".repeat(40)

    private fun request(
        input: ByteArray,
        options: Map<String, String>,
        charset: Charset = Charsets.UTF_8,
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(input, null, options, charset, cancellation, ProgressSink.IGNORED)

    private fun compress(algorithm: String, level: String = "6", text: String = sample): String {
        val options = mapOf(GzipTool.ALGORITHM to algorithm, GzipTool.LEVEL to level)
        return String(tool.run(request(text.toByteArray(), options)).output, Charsets.UTF_8)
    }

    private fun decompressOptions(algorithm: String, encoding: String = "BASE64") = mapOf(
        GzipTool.DIRECTION to "DECOMPRESS",
        GzipTool.ALGORITHM to algorithm,
        GzipTool.INPUT_ENCODING to encoding
    )

    private fun base64(text: String): ByteArray =
        assertIs<DecodeResult.Success>(EncodingCodec.decode(text, EncodingScheme.BASE64)).bytes

    @Test
    fun `descriptor exposes the gzip encoding tool with level range`() {
        val descriptor = tool.descriptor
        assertEquals("gzip", descriptor.id)
        assertEquals(UtilityCategory.ENCODING, descriptor.category)
        assertEquals(InputKind.TEXT_OR_FILE, descriptor.inputKind)
        assertEquals(listOf("direction", "algorithm", "level", "inputEncoding"), descriptor.options.map { it.key })
        assertFalse(tool.supportsStreaming())
        assertFalse(descriptor.displayName.startsWith("utility."))
    }

    @Test
    fun `every algorithm compresses to base64 and decompresses to the original text`() {
        for (algorithm in GzipTool.Algorithm.entries) {
            val encoded = compress(algorithm.name)
            val options = decompressOptions(algorithm.name)
            val input = encoded.toByteArray()
            assertTrue(tool.validate(request(input, options)).isEmpty(), algorithm.name)
            val result = tool.run(request(input, options))
            assertEquals(sample, String(result.output, Charsets.UTF_8), algorithm.name)
            assertEquals(SyntaxStyle.NONE, result.outputSyntax)
            assertEquals(sample.length.toString(), result.details[GzipTool.DETAIL_ORIGINAL_SIZE])
        }
    }

    @Test
    fun `compression reports sizes and ratio and the gzip output carries the magic header`() {
        val result = tool.run(request(sample.toByteArray(), mapOf(GzipTool.LEVEL to "9")))
        assertEquals(SyntaxStyle.BASE64, result.outputSyntax)
        val compressed = base64(String(result.output, Charsets.UTF_8))
        assertEquals(0x1F, compressed[0].toInt() and 0xFF)
        assertEquals(0x8B, compressed[1].toInt() and 0xFF)
        assertEquals("GZIP", result.details[GzipTool.DETAIL_ALGORITHM])
        assertEquals("9", result.details[GzipTool.DETAIL_LEVEL])
        assertEquals(sample.length.toString(), result.details[GzipTool.DETAIL_ORIGINAL_SIZE])
        assertEquals(compressed.size.toString(), result.details[GzipTool.DETAIL_COMPRESSED_SIZE])
        assertTrue(result.details.getValue(GzipTool.DETAIL_RATIO).endsWith("%"))
        assertTrue(compressed.size < sample.length)
    }

    @Test
    fun `level zero stores data and produces larger output than level nine`() {
        val stored = base64(compress("ZLIB", "0")).size
        val best = base64(compress("ZLIB", "9")).size
        assertTrue(stored > sample.length)
        assertTrue(best < stored)
    }

    @Test
    fun `zlib output has a valid zlib header and raw deflate has none`() {
        val zlib = base64(compress("ZLIB"))
        val header = ((zlib[0].toInt() and 0xFF) shl 8) or (zlib[1].toInt() and 0xFF)
        assertEquals(8, zlib[0].toInt() and 0x0F)
        assertEquals(0, header % 31)
        val raw = base64(compress("DEFLATE"))
        assertEquals(zlib.size - 6, raw.size)
    }

    @Test
    fun `empty input compresses and reports an undefined ratio`() {
        val result = tool.run(request(ByteArray(0), emptyMap()))
        assertEquals("0", result.details[GzipTool.DETAIL_ORIGINAL_SIZE])
        assertFalse(result.details.getValue(GzipTool.DETAIL_RATIO).endsWith("%"))
        val back = tool.run(request(result.output, decompressOptions("GZIP")))
        assertEquals(0, back.output.size)
    }

    @Test
    fun `hex and raw compressed input are decompressed`() {
        val gzip = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(sample.toByteArray()) } }.toByteArray()
        val hex = EncodingCodec.encode(gzip, EncodingScheme.HEX)
        val fromHex = tool.run(request(hex.toByteArray(), decompressOptions("GZIP", "HEX")))
        assertEquals(sample, String(fromHex.output, Charsets.UTF_8))
        val fromRaw = tool.run(request(gzip, decompressOptions("GZIP", "RAW")))
        assertContentEquals(sample.toByteArray(), fromRaw.output)
        assertEquals(gzip.size.toString(), fromRaw.details[GzipTool.DETAIL_COMPRESSED_SIZE])
    }

    @Test
    fun `decompressed text stays text and decompressed bytes become a binary result`() {
        fun gzip(bytes: ByteArray) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()
        fun decompress(bytes: ByteArray, charset: Charset = Charsets.UTF_8) =
            tool.run(request(gzip(bytes), decompressOptions("GZIP", "RAW"), charset))
        val text = decompress("line one\n\tline two\r\n".toByteArray())
        assertEquals(OutputKind.TEXT, text.outputKind)
        assertNull(text.fileExtension)
        assertNull(text.mediaType)
        val random = decompress(ByteArray(512).also(Random(11)::nextBytes))
        assertEquals(OutputKind.BINARY, random.outputKind)
        assertEquals("bin" to "application/octet-stream", random.fileExtension to random.mediaType)
        val nul = decompress("a\u0000b".toByteArray())
        assertEquals(OutputKind.BINARY, nul.outputKind)
        val pdf = decompress("%PDF-1.4\n\u0001\u0002".toByteArray())
        assertEquals(OutputKind.BINARY, pdf.outputKind)
        assertEquals("pdf" to "application/pdf", pdf.fileExtension to pdf.mediaType)
        val latin = "caf\u00e9".toByteArray(Charsets.ISO_8859_1)
        assertEquals(OutputKind.TEXT, decompress(latin, Charsets.ISO_8859_1).outputKind)
        assertEquals(OutputKind.BINARY, decompress(latin, Charsets.UTF_8).outputKind)
        val compressed = tool.run(request(ByteArray(64).also(Random(3)::nextBytes), emptyMap()))
        assertEquals(OutputKind.TEXT, compressed.outputKind)
    }

    @Test
    fun `base64 output and input follow the selected charset`() {
        val charset = Charsets.UTF_16
        val compressed = tool.run(request(sample.toByteArray(charset), emptyMap(), charset)).output
        val back = tool.run(request(compressed, decompressOptions("GZIP"), charset))
        assertEquals(sample, String(back.output, charset))
    }

    @Test
    fun `zlib data selected as gzip yields a finding suggesting zlib`() {
        val input = compress("ZLIB").toByteArray()
        val findings = tool.validate(request(input, decompressOptions("GZIP")))
        val finding = findings.single()
        assertEquals(GzipTool.ALGORITHM, finding.optionKey)
        assertEquals(listOf("ZLIB"), finding.allowedValues)
        assertTrue(finding.reason.contains("zlib"))
        val notice = RemediationCatalog.noticeFor(GzipTool.ID, finding)
        assertEquals(FailureKind.VALIDATION, notice.kind)
        assertTrue(notice.remediation.contains("ZLIB"))
    }

    @Test
    fun `gzip data selected as raw deflate yields a finding suggesting gzip`() {
        val input = compress("GZIP").toByteArray()
        val finding = tool.validate(request(input, decompressOptions("DEFLATE"))).single()
        assertEquals(listOf("GZIP"), finding.allowedValues)
    }

    @Test
    fun `data no algorithm can read suggests every other algorithm`() {
        val input = EncodingCodec.encode("not compressed at all".toByteArray(), EncodingScheme.BASE64).toByteArray()
        val finding = tool.validate(request(input, decompressOptions("ZLIB"))).single()
        assertEquals(listOf("GZIP", "DEFLATE"), finding.allowedValues)
    }

    @Test
    fun `running a mismatched algorithm throws a format failure naming the alternative`() {
        val input = compress("ZLIB").toByteArray()
        val failure = assertFailsWith<GzipFormatFailure> { tool.run(request(input, decompressOptions("DEFLATE"))) }
        assertEquals(listOf("ZLIB"), failure.suggestedAlgorithms)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure))
        val notice = RemediationCatalog.noticeFor(GzipTool.ID, failure, null)
        assertTrue(notice.remediation.contains("another algorithm"))
    }

    @Test
    fun `truncated gzip data passes the probe but fails the full run`() {
        val random = Random(7)
        val payload = ByteArray(300_000).also(random::nextBytes)
        val gzip = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(payload) } }.toByteArray()
        val truncated = gzip.copyOf(gzip.size / 2)
        val options = decompressOptions("GZIP", "RAW")
        assertTrue(tool.validate(request(truncated, options)).isEmpty())
        assertFailsWith<GzipFormatFailure> { tool.run(request(truncated, options)) }
    }

    @Test
    fun `invalid base64 and hex input report the character position`() {
        val base64Finding = tool.validate(request("H4sI\n*bad".toByteArray(), decompressOptions("GZIP"))).single()
        assertEquals(TextPosition(2, 1), base64Finding.position)
        val hexFinding = tool.validate(request("1f8z".toByteArray(), decompressOptions("GZIP", "HEX"))).single()
        assertEquals(TextPosition(1, 4), hexFinding.position)
        assertFailsWith<IllegalArgumentException> { tool.run(request("1f8z".toByteArray(), decompressOptions("GZIP", "HEX"))) }
    }

    @Test
    fun `invalid options are reported as findings and rejected by run`() {
        val badLevel = mapOf(GzipTool.LEVEL to "10")
        assertEquals(GzipTool.LEVEL, tool.validate(request(ByteArray(1), badLevel)).single().optionKey)
        assertEquals(GzipTool.LEVEL, tool.validate(request(ByteArray(1), mapOf(GzipTool.LEVEL to "x"))).single().optionKey)
        val badAlgorithm = tool.validate(request(ByteArray(1), mapOf(GzipTool.ALGORITHM to "BROTLI"))).single()
        assertEquals(listOf("GZIP", "ZLIB", "DEFLATE"), badAlgorithm.allowedValues)
        assertFailsWith<IllegalArgumentException> { tool.run(request(ByteArray(1), badLevel)) }
    }

    @Test
    fun `decompressed output larger than the limit fails with a resource error`() {
        val bomb = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(ByteArray(200_000)) } }.toByteArray()
        val limited = GzipTool(maxOutputBytes = 100_000)
        val options = decompressOptions("GZIP", "RAW")
        assertTrue(limited.validate(request(bomb, options)).isEmpty())
        val failure = assertFailsWith<GzipOutputLimitExceeded> { limited.run(request(bomb, options)) }
        assertEquals(100_000L, failure.limitBytes)
        assertEquals(FailureKind.RESOURCE, RemediationCatalog.kindOf(failure))
        val exact = GzipTool(maxOutputBytes = 200_000)
        assertEquals(200_000, exact.run(request(bomb, options)).output.size)
    }

    @Test
    fun `cancellation stops compression and decompression`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<GzipOperationCancelled> { tool.run(request(sample.toByteArray(), emptyMap(), cancellation = cancelled)) }
        val input = compress("GZIP").toByteArray()
        assertFailsWith<GzipOperationCancelled> { tool.run(request(input, decompressOptions("GZIP"), cancellation = cancelled)) }
    }

    @Test
    fun `executor runs the tool and maps a mismatch to a validation failure`() {
        UtilityExecutor().use { executor ->
            val ok = executor.run(tool, request(sample.toByteArray(), mapOf(GzipTool.ALGORITHM to "ZLIB")))
            val encoded = assertIs<UtilityOutcome.Succeeded>(ok).result.output
            val mismatch = executor.run(tool, request(encoded, decompressOptions("GZIP")))
            assertIs<UtilityOutcome.ValidationFailed>(mismatch)
        }
    }
}
