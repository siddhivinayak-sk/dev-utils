package com.sk.devutils.app

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.printableAscii
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * **Validates: Requirements 7.8**
 */
@DisplayName(
    "Feature: desktop-packaging, Property 10: For all tuples of application version, Java runtime version, " +
        "operating-system name, and CPU architecture, VersionLine.render returns exactly one line of the form " +
        "Dev Utils <version> (Java <runtime>, <os> <arch>), and CommandLine.parse([\"--version\"]) returns " +
        "PrintVersion (Validates: Requirements 7.8)",
)
class VersionLinePropertyTest {

    @Test
    @OptIn(ExperimentalKotest::class)
    fun fieldsWithoutLineBreakingCharactersAppearVerbatimInTheExactFormat(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 500), cleanField, cleanField, cleanField, cleanField) { v, rt, os, arch ->
            val line = VersionLine.render(v, rt, os, arch)
            assertEquals("Dev Utils $v (Java $rt, $os $arch)", line)
            assertSingleLine(line)
        }
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    fun arbitraryFieldsAlwaysRenderAsOneLineWithBreakingCharactersFlattened(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 500), anyField, anyField, anyField, anyField) { v, rt, os, arch ->
            val line = VersionLine.render(v, rt, os, arch)
            assertEquals("Dev Utils ${flatten(v)} (Java ${flatten(rt)}, ${flatten(os)} ${flatten(arch)})", line)
            assertEquals(
                "Dev Utils ${VersionLine.singleLine(v)} (Java ${VersionLine.singleLine(rt)}, " +
                    "${VersionLine.singleLine(os)} ${VersionLine.singleLine(arch)})",
                line,
            )
            assertSingleLine(line)
        }
    }

    @Test
    fun versionOptionParsesToPrintVersion(): Unit {
        assertEquals(LaunchCommand.PrintVersion, CommandLine.parse(arrayOf("--version")))
    }

    private fun assertSingleLine(line: String) {
        for (separator in LINE_SEPARATORS) {
            assertTrue(separator !in line, "line contains U+%04X: %s".format(separator.code, line))
        }
        assertTrue(line.none(::breaksLine), line)
        assertEquals(1, line.lines().size, line)
    }

    companion object {

        private val LINE_SEPARATORS = listOf('\n', '\r', '\u0085', '\u2028', '\u2029')

        /** Test oracle written independently of [VersionLine.singleLine]. */
        private fun breaksLine(char: Char): Boolean =
            char.code < 0x20 || char.code in 0x7F..0x9F || char == '\u2028' || char == '\u2029'

        private fun flatten(value: String): String = value.map { if (breaksLine(it)) ' ' else it }.joinToString("")

        private val anyCodepoint: Arb<Codepoint> = Arb.int(0..0x10FFFF).map { Codepoint(it) }

        private val breakingChars: Arb<Char> = Arb.element(
            LINE_SEPARATORS + listOf('\u0000', '\t', '\u000B', '\u000C', '\u001B', '\u007F', '\u009F'),
        )

        private val realisticField: Arb<String> = Arb.element(
            "", "1.0.0", "2.3.4-rc.1", "21.0.5+11-LTS", "25", "Windows 11", "Mac OS X", "Linux",
            "amd64", "aarch64", "x86_64", "caf\u00e9 \u6f22\u5b57 \uD83D\uDE00",
        )

        private val cleanField: Arb<String> = Arb.choice(
            realisticField,
            Arb.string(0..24, Codepoint.printableAscii()),
            Arb.string(0..24, anyCodepoint).filter { text -> text.none(::breaksLine) },
        )

        /** Mixes clean fragments with line-breaking and control characters. */
        private val anyField: Arb<String> = Arb.choice(
            Arb.list(Arb.choice(cleanField, breakingChars.map(Char::toString)), 0..6).map { it.joinToString("") },
            Arb.string(0..24, anyCodepoint),
            cleanField,
        )
    }
}
