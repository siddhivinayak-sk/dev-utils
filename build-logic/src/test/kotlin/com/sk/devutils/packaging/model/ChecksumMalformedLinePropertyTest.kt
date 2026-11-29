package com.sk.devutils.packaging.model

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * **Validates: Requirements 11.7**
 */
@DisplayName(
    "Feature: desktop-packaging, Property 8: For all checksum texts containing at least one line that is not " +
        "a 64-character hexadecimal digest followed by an Artifact_Name, ChecksumFile.read returns an error " +
        "naming the 1-based line number of a malformed line (Validates: Requirements 11.7)",
)
class ChecksumMalformedLinePropertyTest {

    /** A generated checksum text and the 1-based number of its first malformed line. */
    private data class Sample(val text: String, val expectedLine: Int)

    private val lowerHex = ('0'..'9') + ('a'..'f')
    private val nameChars = ('a'..'z') + ('A'..'Z') + ('0'..'9') + listOf('.', '-', '_')
    // Neither hexadecimal (upper-case A-F is accepted) nor whitespace.
    private val nonHexChars = ('g'..'z') + ('G'..'Z') + listOf('-', '_', '!', '#', '*', '.', '/')

    private fun hexArb(range: IntRange): Arb<String> =
        Arb.list(Arb.element(lowerHex), range).map { it.joinToString("") }

    private val digestArb = hexArb(64..64)

    private val nameArb: Arb<String> =
        Arb.list(Arb.element(nameChars), 1..40).map { it.joinToString("") }

    private val validLineArb: Arb<String> = Arb.bind(digestArb, nameArb) { digest, name -> "$digest  $name" }

    private val malformedLineArb: Arb<String> = Arb.choice(
        // Short digest.
        Arb.bind(hexArb(1..63), nameArb) { digest, name -> "$digest  $name" },
        // Long digest.
        Arb.bind(hexArb(65..80), nameArb) { digest, name -> "$digest  $name" },
        // 64 characters with at least one non-hexadecimal character.
        Arb.bind(digestArb, Arb.int(0..63), Arb.element(nonHexChars), nameArb) { digest, index, bad, name ->
            "${digest.substring(0, index)}$bad${digest.substring(index + 1)}  $name"
        },
        // Missing name: digest only, digest with separator only, or a blank name.
        Arb.bind(digestArb, Arb.int(0..4)) { digest, spaces -> digest + " ".repeat(spaces) },
        // Single space separator.
        Arb.bind(digestArb, nameArb) { digest, name -> "$digest $name" },
        // Binary-mode marker.
        Arb.bind(digestArb, nameArb) { digest, name -> "$digest *$name" },
        // Tab separator.
        Arb.bind(digestArb, nameArb) { digest, name -> "$digest\t$name" },
        // Carriage return inside the name.
        Arb.bind(digestArb, nameArb, nameArb) { digest, head, tail -> "$digest  $head\r$tail" },
        // Empty line.
        Arb.element(""),
    )

    /** Surrounding lines after the malformed one; may contain further malformed lines. */
    private val suffixLineArb: Arb<String> = Arb.choice(validLineArb, validLineArb, malformedLineArb)

    private val sampleArb: Arb<Sample> = Arb.bind(
        Arb.list(validLineArb, 0..6),
        malformedLineArb,
        Arb.list(suffixLineArb, 0..6),
        Arb.element("\n", "\r\n"),
        Arb.boolean(),
    ) { prefix, malformed, suffix, eol, trailingNewline ->
        val lines = prefix + malformed + suffix
        // An empty last line without a trailing newline would be the ignored final empty line.
        val endWithNewline = trailingNewline || lines.last().isEmpty()
        val text = lines.joinToString(eol) + if (endWithNewline) eol else ""
        Sample(text, prefix.size + 1)
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    fun malformedLineIsReportedWithItsLineNumber(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 500), sampleArb) { sample ->
            val result = ChecksumFile.read(sample.text)
            assertTrue(result.isFailure, "expected failure for ${sample.text.quoted()}")
            val error = assertInstanceOf(ChecksumFormatException::class.java, result.exceptionOrNull())
            assertEquals(sample.expectedLine, error.lineNumber, "line number for ${sample.text.quoted()}")
            val message = error.message.orEmpty()
            assertTrue(
                message.contains("line ${sample.expectedLine} "),
                "message '$message' does not name line ${sample.expectedLine}",
            )
        }
    }

    private fun String.quoted(): String = "'" + replace("\r", "\\r").replace("\n", "\\n") + "'"
}
