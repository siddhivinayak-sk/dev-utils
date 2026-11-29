package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.inspect.ChecksumTool.Algorithm
import com.sk.devutils.util.inspect.ChecksumTool.Representation
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.file.AccessDeniedException
import java.nio.file.NoSuchFileException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChecksumToolTest {
    private val tool = ChecksumTool()
    private val fox = "The quick brown fox jumps over the lazy dog"
    private val allAlgorithms = Algorithm.entries.associate { it.optionKey to "true" }
    private val abcSha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    private fun request(
        input: String,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER,
        progress: ProgressSink = ProgressSink.IGNORED
    ) = request(input.toByteArray(Charsets.UTF_8), options, cancellation, progress)

    private fun request(
        input: ByteArray,
        options: Map<String, String>,
        cancellation: CancellationToken = CancellationToken.NEVER,
        progress: ProgressSink = ProgressSink.IGNORED
    ) = UtilityRequest(input, null, options, Charsets.UTF_8, cancellation, progress)

    private fun outputOf(input: String, options: Map<String, String> = emptyMap()): String =
        String(tool.run(request(input, options)).output, Charsets.UTF_8)

    private fun only(algorithm: Algorithm, extra: Map<String, String> = emptyMap()): Map<String, String> =
        Algorithm.entries.associate { it.optionKey to (it == algorithm).toString() } + extra

    @Test
    fun `descriptor exposes one toggle per algorithm with SHA-256 selected by default`() {
        val descriptor = tool.descriptor
        assertEquals("checksum", descriptor.id)
        assertEquals(UtilityCategory.INSPECTION, descriptor.category)
        assertEquals(InputKind.TEXT_OR_FILE, descriptor.inputKind)
        val keys = listOf("crc32", "crc32c", "md5", "sha1", "sha224", "sha256", "sha384", "sha512", "representation", "expected")
        assertEquals(keys, descriptor.options.map { it.key })
        val toggles = descriptor.options.filterIsInstance<UtilityOption.Toggle>()
        assertEquals(listOf("sha256"), toggles.filter { it.default }.map { it.key })
        val representation = assertIs<UtilityOption.Choice>(descriptor.options[8])
        assertEquals(listOf("HEX_LOWER", "HEX_UPPER", "BASE64"), representation.values)
        assertEquals("HEX_LOWER", representation.default)
        assertFalse(descriptor.displayName.startsWith("utility."))
        assertTrue(tool.supportsStreaming())
    }

    @Test
    fun `default run computes the lowercase SHA-256 of abc`() {
        val result = tool.run(request("abc"))
        assertEquals("SHA-256: $abcSha256", String(result.output, Charsets.UTF_8))
        assertEquals(abcSha256, result.details["SHA-256"])
        assertEquals("3", result.details[ChecksumTool.DETAIL_INPUT_SIZE])
        assertEquals("SHA-256", result.details[ChecksumTool.DETAIL_ALGORITHMS])
        assertTrue(result.warnings.isEmpty())
        val preview = assertIs<PreviewModel.KeyValueTable>(result.preview)
        assertTrue("SHA-256" to abcSha256 in preview.rows)
    }

    @Test
    fun `all algorithms match published vectors for abc in one operation`() {
        val lines = outputOf("abc", allAlgorithms).lines()
        val expected = listOf(
            "CRC-32: 352441c2",
            "CRC-32C: 364b3fb7",
            "MD5: 900150983cd24fb0d6963f7d28e17f72",
            "SHA-1: a9993e364706816aba3e25717850c26c9cd0d89d",
            "SHA-224: 23097d223405d8228642a477bda255b32aadbce4bda0b3f7e36c9da7",
            "SHA-256: $abcSha256",
            "SHA-384: cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed8086072ba1e7cc2358baeca134c825a7",
            "SHA-512: ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a" +
                "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f"
        )
        assertEquals(expected, lines)
    }

    @Test
    fun `CRC values use eight big-endian hex digits`() {
        val options = only(Algorithm.CRC_32, mapOf("crc32c" to "true", "representation" to "HEX_UPPER"))
        assertEquals(listOf("CRC-32: CBF43926", "CRC-32C: E3069283"), outputOf("123456789", options).lines())
        assertEquals("CRC-32: 00000000", outputOf("", only(Algorithm.CRC_32)))
        assertEquals("CRC-32: 414fa339", outputOf(fox, only(Algorithm.CRC_32)))
    }

    @Test
    fun `empty input and the quick brown fox match published digests`() {
        val options = only(Algorithm.MD5, mapOf("sha1" to "true", "sha256" to "true"))
        val empty = listOf(
            "MD5: d41d8cd98f00b204e9800998ecf8427e",
            "SHA-1: da39a3ee5e6b4b0d3255bfef95601890afd80709",
            "SHA-256: e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        )
        assertEquals(empty, outputOf("", options).lines())
        val quick = listOf(
            "MD5: 9e107d9d372bb6826bd81d3542a419d6",
            "SHA-1: 2fd4e1c67a2d28fced849ee1bb76e7391b93eb12",
            "SHA-256: d7a8fbb307d7809469ca9abcb0082e4f8d5651e46d3cdb762d02d0bf37c9e592"
        )
        assertEquals(quick, outputOf(fox, options).lines())
    }

    @Test
    fun `representations offer uppercase hex and Base64`() {
        assertEquals("SHA-256: ${abcSha256.uppercase()}", outputOf("abc", mapOf("representation" to "HEX_UPPER")))
        val base64 = outputOf("abc", mapOf("representation" to "BASE64"))
        assertEquals("SHA-256: ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=", base64)
        val digest = tool.checksum("abc".toByteArray(), Algorithm.SHA_256)
        assertEquals(abcSha256, ChecksumTool.render(digest, Representation.HEX_LOWER))
    }

    @Test
    fun `expected value compares hex case-insensitively after trimming`() {
        val result = tool.run(request("abc", mapOf("expected" to "  ${abcSha256.uppercase()}\n")))
        assertEquals(ChecksumTool.MATCH, result.details[ChecksumTool.DETAIL_VERIFICATION])
        assertEquals(ChecksumTool.MATCH, result.details["SHA-256.verification"])
        assertEquals("SHA-256", result.details[ChecksumTool.DETAIL_MATCHED_ALGORITHMS])
        assertEquals("SHA-256", result.details[ChecksumTool.DETAIL_EXPECTED_LENGTH_MATCHES])
        assertTrue(String(result.output, Charsets.UTF_8).lines().last().contains("MATCH (SHA-256)"))
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `expected Base64 value compares exactly`() {
        val base64 = "ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0="
        val matched = tool.run(request("abc", mapOf("expected" to base64)))
        assertEquals(ChecksumTool.MATCH, matched.details[ChecksumTool.DETAIL_VERIFICATION])
        val swapped = tool.run(request("abc", mapOf("expected" to base64.lowercase())))
        assertEquals(ChecksumTool.MISMATCH, swapped.details[ChecksumTool.DETAIL_VERIFICATION])
    }

    @Test
    fun `mismatch is a successful run with a warning per algorithm`() {
        val wrong = abcSha256.replaceFirst('b', 'c')
        val options = only(Algorithm.MD5, mapOf("sha256" to "true", "expected" to wrong))
        val result = tool.run(request("abc", options))
        assertEquals(ChecksumTool.MISMATCH, result.details[ChecksumTool.DETAIL_VERIFICATION])
        assertEquals(ChecksumTool.MISMATCH, result.details["MD5.verification"])
        assertEquals(ChecksumTool.MISMATCH, result.details["SHA-256.verification"])
        assertEquals(2, result.warnings.size)
        assertTrue(result.warnings.first().startsWith("MD5"))
        assertTrue(String(result.output, Charsets.UTF_8).lines().last().endsWith("MISMATCH"))
        val preview = assertIs<PreviewModel.KeyValueTable>(result.preview)
        assertTrue(preview.rows.any { it.second == ChecksumTool.MISMATCH })
    }

    @Test
    fun `mismatch names the algorithm the expected length identifies when it is not selected`() {
        val sha1 = "a9993e364706816aba3e25717850c26c9cd0d89d"
        val result = tool.run(request("abc", mapOf("expected" to sha1)))
        assertEquals(ChecksumTool.MISMATCH, result.details[ChecksumTool.DETAIL_VERIFICATION])
        assertEquals("SHA-1", result.details[ChecksumTool.DETAIL_EXPECTED_LENGTH_MATCHES])
        assertEquals(2, result.warnings.size)
        assertTrue(result.warnings.last().contains("SHA-1"))
        assertEquals(listOf(Algorithm.CRC_32, Algorithm.CRC_32C), ChecksumTool.identifyAlgorithms("cbf43926"))
        assertEquals(listOf(Algorithm.SHA_256), ChecksumTool.identifyAlgorithms("ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0="))
        assertTrue(ChecksumTool.identifyAlgorithms("not a checksum").isEmpty())
    }

    @Test
    fun `verify matches its own checksum and rejects a one-character change`() {
        val digest = tool.checksum(fox.toByteArray(), Algorithm.CRC_32C)
        val hex = ChecksumTool.render(digest, Representation.HEX_LOWER)
        assertTrue(ChecksumTool.matchesExpected(hex, digest))
        assertTrue(ChecksumTool.matchesExpected(hex.uppercase(), digest))
        assertTrue(ChecksumTool.matchesExpected(ChecksumTool.render(digest, Representation.BASE64), digest))
        val changed = (if (hex[0] == '0') "1" else "0") + hex.drop(1)
        assertFalse(ChecksumTool.matchesExpected(changed, digest))
        assertFalse(ChecksumTool.matchesExpected("   ", digest))
    }

    @Test
    fun `invalid expected value and option values are reported as option findings`() {
        val invalid = tool.validate(request("abc", mapOf("expected" to "xyz!")))
        assertEquals(listOf("expected"), invalid.map { it.optionKey })
        assertFailsWith<IllegalArgumentException> { tool.run(request("abc", mapOf("expected" to "xyz!"))) }
        val none = tool.validate(request("abc", mapOf("sha256" to "false")))
        assertEquals(listOf("sha256"), none.map { it.optionKey })
        val badToggle = tool.validate(request("abc", mapOf("md5" to "yes")))
        assertEquals(listOf("true", "false"), badToggle.single().allowedValues)
        val badChoice = tool.validate(request("abc", mapOf("representation" to "OCTAL")))
        assertEquals("representation", badChoice.single().optionKey)
        assertTrue(tool.validate(request("abc", mapOf("expected" to "ABCD"))).isEmpty())
    }

    @Test
    fun `progress is reported above the threshold and suppressed below it`() {
        val large = ByteArray(3 * 1024 * 1024) { it.toByte() }
        val reports = mutableListOf<Int>()
        val streaming = ChecksumTool(progressThresholdBytes = 1024)
        val options = only(Algorithm.SHA_1, mapOf("crc32" to "true"))
        streaming.run(request(large, options, progress = ProgressSink { reports += it }))
        assertTrue(reports.size > 2)
        assertEquals(reports.sorted(), reports)
        assertTrue(reports.any { it in 1..99 })
        assertEquals(100, reports.last())
        val small = mutableListOf<Int>()
        streaming.run(request("abc", options, progress = ProgressSink { small += it }))
        assertEquals(listOf(100), small)
    }

    @Test
    fun `cancellation stops the checksum before or during hashing`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<ChecksumOperationCancelled> { tool.run(request("abc", emptyMap(), cancelled)) }
        var flag = false
        val token = object : CancellationToken {
            override val cancelled: Boolean get() = flag
        }
        val large = ByteArray(3 * 1024 * 1024)
        val streaming = ChecksumTool(progressThresholdBytes = 0)
        val failure = assertFailsWith<ChecksumOperationCancelled> {
            streaming.run(request(large, emptyMap(), token, ProgressSink { flag = true }))
        }
        assertEquals("SHA-256", failure.algorithmId)
    }

    @Test
    fun `unreadable file notices suggest checking the path and permissions`() {
        val missing = RemediationCatalog.noticeFor(ChecksumTool.ID, NoSuchFileException("data.bin"), null)
        assertEquals(FailureKind.RESOURCE, missing.kind)
        assertTrue(missing.remediation.contains("file path"))
        val denied = RemediationCatalog.noticeFor(ChecksumTool.ID, AccessDeniedException("data.bin"), null)
        assertTrue(denied.remediation.contains("permissions"))
    }

    @Test
    fun `negative progress threshold is rejected`() {
        assertFailsWith<IllegalArgumentException> { ChecksumTool(progressThresholdBytes = -1) }
    }
}
