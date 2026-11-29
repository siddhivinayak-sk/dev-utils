package com.sk.devutils.packaging.model

import com.sk.devutils.packaging.model.VersionMapper.Outcome
import com.sk.devutils.packaging.model.VersionMapper.VersionRejection
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * **Validates: Requirements 6.1, 6.2**
 *
 * For all strings, [SemanticVersion.parse] succeeds exactly when the string matches `MAJOR.MINOR.PATCH` with an
 * optional `-`-introduced pre-release suffix; successful parses reconstruct the input, and failures make
 * [VersionMapper.map] return a `PATTERN` rejection naming the input and the expected pattern.
 */
@OptIn(ExperimentalKotest::class)
@DisplayName(
    "Feature: desktop-packaging, Property 1: Version pattern acceptance and reconstruction " +
        "(Validates: Requirements 6.1, 6.2)",
)
class VersionPatternPropertyTest {

    private val config = PropTestConfig(iterations = 500)

    @Test
    fun `valid versions parse and reconstruct the original string`() = runBlocking<Unit> {
        checkAll(config, validVersion) { candidate ->
            val parsed = SemanticVersion.parse(candidate.raw).getOrThrow()
            assertEquals(candidate.expected, parsed, candidate.raw)
            assertEquals(candidate.raw, parsed.toString())
            assertTrue(SemanticVersion.PATTERN.matches(candidate.raw), candidate.raw)
            val outcome = VersionMapper.map(candidate.raw)
            assertFalse(outcome is Outcome.Rejected && outcome.reason == VersionRejection.PATTERN, "$outcome")
        }
    }

    @Test
    fun `invalid versions fail to parse and map to a PATTERN rejection`() = runBlocking<Unit> {
        checkAll(config, invalidVersion) { raw ->
            assertFalse(SemanticVersion.PATTERN.matches(raw), raw)
            val failure = SemanticVersion.parse(raw).exceptionOrNull()
            assertInstanceOf(IllegalArgumentException::class.java, failure, raw)
            assertPatternRejection(raw)
        }
    }

    @Test
    fun `arbitrary strings parse exactly when they match the pattern`() = runBlocking<Unit> {
        checkAll(config, Arb.choice(Arb.string(0..20), Arb.string(0..20, versionLikeChars))) { raw ->
            val result = SemanticVersion.parse(raw)
            assertEquals(SemanticVersion.PATTERN.matches(raw), result.isSuccess, raw)
            if (result.isSuccess) {
                assertEquals(raw, result.getOrThrow().toString())
            } else {
                assertPatternRejection(raw)
            }
        }
    }

    private fun assertPatternRejection(raw: String) {
        val outcome = assertInstanceOf(Outcome.Rejected::class.java, VersionMapper.map(raw), raw)
        assertEquals(VersionRejection.PATTERN, outcome.reason, raw)
        assertTrue("'$raw'" in outcome.message, outcome.message)
        assertTrue(SemanticVersion.EXPECTED_FORMAT in outcome.message, outcome.message)
    }

    data class ValidVersion(val raw: String, val expected: SemanticVersion)

    companion object {
        private const val PRE_RELEASE_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz.-"

        /** Characters that make random strings look version-like, so some of them match the pattern. */
        private val versionLikeChars = Arb.element("0123456789.-a".map { Codepoint(it.code) })

        /** Non-negative Int components rendered without leading zeros; edge cases include 0 and Int.MAX_VALUE. */
        private val component = Arb.int(0..Int.MAX_VALUE)

        private val preRelease = Arb.list(Arb.element(PRE_RELEASE_ALPHABET.toList()), 1..12)
            .map { it.joinToString("") }

        private val validVersion = Arb.bind(component, component, component, preRelease.orNull(0.4)) { ma, mi, pa, pre ->
            ValidVersion(if (pre == null) "$ma.$mi.$pa" else "$ma.$mi.$pa-$pre", SemanticVersion(ma, mi, pa, pre))
        }

        private val numeric = Arb.bind(component, component, component) { ma, mi, pa -> listOf("$ma", "$mi", "$pa") }

        private val suffixOrEmpty = preRelease.orNull(0.5).map { if (it == null) "" else "-$it" }

        private val letter = Arb.element(('a'..'z') + ('A'..'Z'))

        private val invalidSuffixChar = Arb.element(listOf('+', '_', ' ', '/', '!', '~', '\u00e9'))

        private val invalidVersion: Arb<String> = Arb.choice(
            // Missing components: one or two numeric parts only.
            Arb.bind(numeric, Arb.int(1..2), suffixOrEmpty) { parts, count, suffix ->
                parts.take(count).joinToString(".") + suffix
            },
            // Letters inside a numeric component, or a leading "v".
            Arb.bind(numeric, Arb.int(0..2), letter, Arb.int(0..1), suffixOrEmpty) { parts, index, ch, at, suffix ->
                val mutated = parts.toMutableList()
                mutated[index] = if (at == 0) "$ch${parts[index]}" else "${parts[index]}$ch"
                mutated.joinToString(".") + suffix
            },
            Arb.bind(numeric, suffixOrEmpty) { parts, suffix -> "v" + parts.joinToString(".") + suffix },
            // Leading "-".
            validVersion.map { "-${it.raw}" },
            // Empty pre-release suffix.
            numeric.map { it.joinToString(".") + "-" },
            // Extra dots: a fourth component, a doubled dot, or a leading or trailing dot.
            Arb.bind(numeric, component, suffixOrEmpty) { parts, extra, suffix ->
                (parts + "$extra").joinToString(".") + suffix
            },
            Arb.bind(numeric, Arb.int(0..1)) { parts, gap ->
                parts.mapIndexed { i, p -> if (i == gap) "$p." else p }.joinToString(".")
            },
            numeric.map { it.joinToString(".") + "." },
            numeric.map { "." + it.joinToString(".") },
            // Leading zeros on a numeric component.
            Arb.bind(numeric, Arb.int(0..2), Arb.int(0..999_999)) { parts, index, value ->
                parts.toMutableList().also { it[index] = "0$value" }.joinToString(".")
            },
            // A numeric component above Int.MAX_VALUE.
            Arb.bind(numeric, Arb.int(0..2), Arb.long(Int.MAX_VALUE.toLong() + 1..Long.MAX_VALUE)) { parts, index, big ->
                parts.toMutableList().also { it[index] = "$big" }.joinToString(".")
            },
            // A pre-release suffix containing a character outside [0-9A-Za-z.-].
            Arb.bind(numeric, preRelease, invalidSuffixChar) { parts, pre, bad ->
                parts.joinToString(".") + "-" + pre + bad
            },
        )
    }
}
