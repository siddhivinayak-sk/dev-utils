package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.hash.HashProvider
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.inspect.ChecksumTool.Algorithm
import com.sk.devutils.util.inspect.ChecksumTool.Representation
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Locale
import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 11: Checksum verify consistency (Validates: Requirements 13.4)")
class ChecksumVerifyPropertyTest {

    private val tool = ChecksumTool(HashProvider())

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun computedValueVerifiesAsMatchInEveryLetterCase(case: VerifyCase) {
        Algorithm.entries.forEach { algorithm ->
            val digest = tool.checksum(case.input, algorithm)
            Representation.entries.forEach { representation ->
                val rendered = ChecksumTool.render(digest, representation)
                matchingVariants(rendered, representation).forEach { expected ->
                    val result = verifyRun(case.input, listOf(algorithm), representation, expected)
                    val label = "${case.label} ${algorithm.coreId} $representation [$expected]"
                    assertEquals(rendered, result.details[algorithm.coreId], label)
                    assertEquals(ChecksumTool.MATCH, result.details[ChecksumTool.verificationKey(algorithm)], label)
                    assertEquals(ChecksumTool.MATCH, result.details[ChecksumTool.DETAIL_VERIFICATION], label)
                    assertEquals(algorithm.coreId, result.details[ChecksumTool.DETAIL_MATCHED_ALGORITHMS], label)
                    assertTrue(ChecksumTool.matchesExpected(expected, digest), label)
                }
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun singleByteInputChangeReportsMismatch(case: VerifyCase) {
        val mutants = byteMutants(case.input)
        Algorithm.entries.forEach { algorithm ->
            val digest = tool.checksum(case.input, algorithm)
            Representation.entries.forEach { representation ->
                val expected = ChecksumTool.render(digest, representation)
                mutants.forEachIndexed { index, mutant ->
                    val result = verifyRun(mutant, listOf(algorithm), representation, expected)
                    val label = "${case.label} ${algorithm.coreId} $representation mutant $index"
                    assertEquals(ChecksumTool.MISMATCH, result.details[ChecksumTool.verificationKey(algorithm)], label)
                    assertEquals(ChecksumTool.MISMATCH, result.details[ChecksumTool.DETAIL_VERIFICATION], label)
                    assertTrue(result.warnings.isNotEmpty(), label)
                }
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun singleCharacterExpectedChangeIsRejected(case: VerifyCase) {
        Algorithm.entries.forEach { algorithm ->
            val digest = tool.checksum(case.input, algorithm)
            Representation.entries.forEach { representation ->
                val rendered = ChecksumTool.render(digest, representation)
                positionsOf(rendered).forEach { position ->
                    val changed = replaceAt(rendered, position, representation)
                    val label = "${case.label} ${algorithm.coreId} $representation pos $position [$changed]"
                    assertFalse(ChecksumTool.matchesExpected(changed, digest), label)
                    val request = requestOf(case.input, listOf(algorithm), representation, changed)
                    val findings = tool.validate(request)
                    if (findings.isNotEmpty()) {
                        assertEquals(listOf(ChecksumTool.OPTION_EXPECTED), findings.map { it.optionKey }, label)
                    } else {
                        val result = tool.run(request)
                        assertEquals(ChecksumTool.MISMATCH, result.details[ChecksumTool.verificationKey(algorithm)], label)
                        assertEquals(ChecksumTool.MISMATCH, result.details[ChecksumTool.DETAIL_VERIFICATION], label)
                    }
                }
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun multiAlgorithmRunMatchesOnlySuppliedAlgorithm(case: VerifyCase) {
        val digests = Algorithm.entries.associateWith { tool.checksum(case.input, it) }
        Algorithm.entries.forEach { supplied ->
            Representation.entries.forEach { representation ->
                val suppliedDigest = digests.getValue(supplied)
                val expected = ChecksumTool.render(suppliedDigest, representation)
                val result = verifyRun(case.input, Algorithm.entries, representation, expected)
                val label = "${case.label} ${supplied.coreId} $representation"
                val sameValue = Algorithm.entries.filter { digests.getValue(it).contentEquals(suppliedDigest) }
                assertTrue(supplied in sameValue, label)
                Algorithm.entries.forEach { algorithm ->
                    val verdict = if (algorithm in sameValue) ChecksumTool.MATCH else ChecksumTool.MISMATCH
                    assertEquals(verdict, result.details[ChecksumTool.verificationKey(algorithm)], "$label ${algorithm.coreId}")
                }
                val matched = sameValue.joinToString(", ") { it.coreId }
                assertEquals(matched, result.details[ChecksumTool.DETAIL_MATCHED_ALGORITHMS], label)
                assertEquals(ChecksumTool.MATCH, result.details[ChecksumTool.DETAIL_VERIFICATION], label)
            }
        }
    }

    private fun verifyRun(
        input: ByteArray,
        algorithms: List<Algorithm>,
        representation: Representation,
        expected: String
    ): UtilityResult = tool.run(requestOf(input, algorithms, representation, expected))

    private fun requestOf(
        input: ByteArray,
        algorithms: List<Algorithm>,
        representation: Representation,
        expected: String
    ): UtilityRequest {
        val options = Algorithm.entries.associate { it.optionKey to (it in algorithms).toString() } + mapOf(
            ChecksumTool.OPTION_REPRESENTATION to representation.name,
            ChecksumTool.OPTION_EXPECTED to expected
        )
        return UtilityRequest(input, null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
    }

    private fun matchingVariants(rendered: String, representation: Representation): List<String> =
        if (representation == Representation.BASE64) {
            listOf(rendered, "  $rendered\n")
        } else {
            val lower = rendered.lowercase(Locale.ROOT)
            val upper = rendered.uppercase(Locale.ROOT)
            val mixed = lower.mapIndexed { index, char -> if (index % 2 == 0) char.uppercaseChar() else char }
                .joinToString("")
            listOf(rendered, lower, upper, mixed, "  $lower  ", "\t$upper\r\n")
        }

    private fun byteMutants(input: ByteArray): List<ByteArray> {
        if (input.isEmpty()) return listOf(byteArrayOf(0))
        return positionsOf(input.size).map { position ->
            input.copyOf().also { it[position] = (it[position].toInt() xor 0x01).toByte() }
        }
    }

    private fun positionsOf(value: String): List<Int> = positionsOf(value.length)

    private fun positionsOf(size: Int): List<Int> = listOf(0, size / 2, size - 1).distinct()

    private fun replaceAt(value: String, position: Int, representation: Representation): String {
        val current = value[position]
        val replacement = if (representation == Representation.BASE64) {
            if (current == 'A') 'B' else 'A'
        } else {
            if (current == '0') '1' else '0'
        }
        return value.substring(0, position) + replacement + value.substring(position + 1)
    }

    data class VerifyCase(val label: String, val input: ByteArray) {
        override fun toString(): String = "$label (${input.size} bytes)"

        override fun equals(other: Any?): Boolean =
            other is VerifyCase && label == other.label && input.contentEquals(other.input)

        override fun hashCode(): Int = 31 * label.hashCode() + input.contentHashCode()
    }

    companion object {

        private const val CHUNK_BYTES = 1 shl 20

        private fun seeded(size: Int, seed: Long): ByteArray = ByteArray(size).also { Random(seed).nextBytes(it) }

        @JvmStatic
        fun cases(): List<VerifyCase> = listOf(
            VerifyCase("empty input", ByteArray(0)),
            VerifyCase("single byte", byteArrayOf(0x5A)),
            VerifyCase("all 256 byte values", ByteArray(256) { it.toByte() }),
            VerifyCase("ascii text", "The quick brown fox jumps over the lazy dog".toByteArray(Charsets.US_ASCII)),
            VerifyCase("utf-8 multibyte", "Grüße 日本語 Ελληνικά \uD83D\uDE00".toByteArray(Charsets.UTF_8)),
            VerifyCase("100 KB fixed-seed random", seeded(100 * 1024, 11L)),
            VerifyCase("exactly one chunk", seeded(CHUNK_BYTES, 13L)),
            VerifyCase("one chunk plus one byte", seeded(CHUNK_BYTES + 1, 17L))
        )
    }
}
