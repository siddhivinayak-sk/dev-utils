package com.sk.devutils.util.inspect

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.crypto.CryptoOperationCancelled
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HashGeneratorToolTest {
    private val registry = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(registry, 2)
    private val tool = HashGeneratorTool(registry, engine)

    @AfterTest
    fun closeEngine() {
        engine.close()
    }

    private fun request(
        input: String,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER,
        progress: ProgressSink = ProgressSink.IGNORED
    ) = UtilityRequest(input.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8, cancellation, progress)

    private fun output(utility: HashGeneratorTool, request: UtilityRequest): String =
        String(utility.run(request).output, Charsets.UTF_8)

    @Test
    fun descriptorListsEveryCryptoCoreHashAlgorithm() {
        val descriptor = tool.descriptor
        assertEquals(HashGeneratorTool.ID, descriptor.id)
        assertEquals(UtilityCategory.INSPECTION, descriptor.category)
        assertEquals(InputKind.TEXT_OR_FILE, descriptor.inputKind)
        assertEquals(registry.algorithmsFor(OperationCategory.HASH).map { it.id }, tool.algorithmIds)
        val families = listOf("MD5", "SHA-1", "SHA-256", "SHA3-256", "SHAKE128", "BLAKE2B-256", "RIPEMD-160")
        assertTrue(tool.algorithmIds.containsAll(families))
        val algorithms = descriptor.options.first { it.key == HashGeneratorTool.ALGORITHMS } as UtilityOption.MultiChoice
        assertEquals("SHA-256", algorithms.defaultValue)
        assertEquals(tool.algorithmIds, algorithms.values)
        assertTrue(algorithms.rawLabels)
        val length = descriptor.options.first { it.key == HashGeneratorTool.OUTPUT_LENGTH } as UtilityOption.IntRange
        assertEquals(32, length.default)
        assertTrue("SHAKE256" in tool.extendableAlgorithmIds)
        assertTrue("SHA-256" in tool.hmacAlgorithmIds)
    }

    @Test
    fun defaultComputesSha256InEachRepresentation() {
        assertEquals(SHA256_ABC, output(tool, request("abc")))
        val upper = mapOf(HashGeneratorTool.REPRESENTATION to "HEX_UPPER")
        assertEquals(SHA256_ABC.uppercase(), output(tool, request("abc", upper)))
        val base64 = tool.run(request("abc", mapOf(HashGeneratorTool.REPRESENTATION to "BASE64")))
        assertEquals(SHA256_ABC_BASE64, String(base64.output, Charsets.UTF_8))
        assertEquals(SyntaxStyle.BASE64, base64.outputSyntax)
    }

    @Test
    fun severalAlgorithmsRunInOneOperation() {
        val result = tool.run(request("abc", mapOf(HashGeneratorTool.ALGORITHMS to "md5, SHA-1,SHA-256")))
        val expected = listOf("MD5" to MD5_ABC, "SHA-1" to SHA1_ABC, "SHA-256" to SHA256_ABC)
            .joinToString("\n") { (label, value) -> label.padEnd(7) + HashGeneratorTool.LABEL_GAP + value }
        assertEquals(expected, String(result.output, Charsets.UTF_8))
        assertEquals(SyntaxStyle.NONE, result.outputSyntax)
        val preview = result.preview as PreviewModel.KeyValueTable
        assertEquals(listOf("MD5" to MD5_ABC, "SHA-1" to SHA1_ABC, "SHA-256" to SHA256_ABC), preview.rows)
        assertEquals(SHA1_ABC, result.details[HashGeneratorTool.DETAIL_RESULT_PREFIX + "SHA-1"])
        assertTrue(result.warnings.any { "MD5" in it })
    }

    @Test
    fun extendableOutputUsesTheRequestedLength() {
        val shake = mapOf(HashGeneratorTool.ALGORITHMS to "SHAKE128")
        assertEquals(SHAKE128_EMPTY_32, output(tool, request("", shake)))
        val short = output(tool, request("", shake + (HashGeneratorTool.OUTPUT_LENGTH to "16")))
        assertEquals(SHAKE128_EMPTY_32.take(32), short)
        val invalid = tool.validate(request("", shake + (HashGeneratorTool.OUTPUT_LENGTH to "0"))).single()
        assertEquals(HashGeneratorTool.OUTPUT_LENGTH, invalid.optionKey)
    }

    @Test
    fun hmacAcceptsEveryKeyEncoding() {
        val keys = mapOf("UTF8" to "Jefe", "HEX" to "4a656665", "BASE64" to "SmVmZQ==")
        for ((encoding, key) in keys) {
            val options = mapOf(
                HashGeneratorTool.HMAC to "true",
                HashGeneratorTool.KEY to key,
                HashGeneratorTool.KEY_ENCODING to encoding
            )
            val input = request("what do ya want for nothing?", options)
            assertTrue(tool.validate(input).isEmpty())
            assertEquals(HMAC_SHA256_JEFE, output(tool, input), encoding)
        }
    }

    @Test
    fun hmacSkipsAlgorithmsWithoutAnHmacVariant() {
        val options = mapOf(
            HashGeneratorTool.ALGORITHMS to "SHA-256,SHAKE128",
            HashGeneratorTool.HMAC to "true",
            HashGeneratorTool.KEY to "Jefe"
        )
        val result = tool.run(request("what do ya want for nothing?", options))
        assertEquals(HMAC_SHA256_JEFE, String(result.output, Charsets.UTF_8))
        assertEquals("SHAKE128", result.details[HashGeneratorTool.DETAIL_SKIPPED])
        assertTrue(result.warnings.any { "SHAKE128" in it })
        val onlyXof = options + (HashGeneratorTool.ALGORITHMS to "SHAKE128")
        val finding = tool.validate(request("x", onlyXof)).single()
        assertEquals(HashGeneratorTool.ALGORITHMS, finding.optionKey)
        assertTrue("SHA-256" in finding.allowedValues)
    }

    @Test
    fun invalidOptionsProduceFindings() {
        val badKey = mapOf(
            HashGeneratorTool.HMAC to "true",
            HashGeneratorTool.KEY to "4a6g",
            HashGeneratorTool.KEY_ENCODING to "HEX"
        )
        assertEquals(emptyList(), tool.validate(request("abc", badKey)))
        val readAnotherWay = tool.run(request("abc", badKey))
        assertTrue(readAnotherWay.warnings.any { "Hexadecimal" in it }, readAnotherWay.warnings.toString())
        val unknown = tool.validate(request("abc", mapOf(HashGeneratorTool.ALGORITHMS to "SHA-256,NOPE"))).single()
        assertEquals(HashGeneratorTool.ALGORITHMS, unknown.optionKey)
        assertTrue("NOPE" in unknown.reason)
        val badChoice = tool.validate(request("abc", mapOf(HashGeneratorTool.REPRESENTATION to "ROT13"))).single()
        assertEquals(HashGeneratorTool.REPRESENTATION, badChoice.optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(request("abc", mapOf(HashGeneratorTool.HMAC to "maybe"))) }
    }

    @Test
    fun largeInputReportsStreamingProgress() {
        val streamingTool = HashGeneratorTool(registry, engine, streamingThresholdBytes = 0)
        val reported = CopyOnWriteArrayList<Int>()
        val options = mapOf(HashGeneratorTool.ALGORITHMS to "SHA-1,SHA-256")
        val result = streamingTool.run(request("abc", options, progress = ProgressSink { reported += it }))
        assertEquals("true", result.details[HashGeneratorTool.DETAIL_STREAMING])
        assertEquals(100, reported.last())
        assertTrue(reported.contains(50))
        assertEquals("false", tool.run(request("abc")).details[HashGeneratorTool.DETAIL_STREAMING])
        assertTrue(tool.supportsStreaming())
    }

    @Test
    fun cancellationStopsBeforeComputing() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CryptoOperationCancelled> { tool.run(request("abc", cancellation = cancelled)) }
    }

    private companion object {
        const val SHA256_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        const val SHA256_ABC_BASE64 = "ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0="
        const val SHA1_ABC = "a9993e364706816aba3e25717850c26c9cd0d89d"
        const val MD5_ABC = "900150983cd24fb0d6963f7d28e17f72"
        const val SHAKE128_EMPTY_32 = "7f9c2ba4e88f827d616045507605853ed73b8093f6efbc88eb1a6eacfa66ef26"
        const val HMAC_SHA256_JEFE = "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"
    }
}
