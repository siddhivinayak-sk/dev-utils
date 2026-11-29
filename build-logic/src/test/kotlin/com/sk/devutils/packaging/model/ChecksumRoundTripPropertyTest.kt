package com.sk.devutils.packaging.model

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * **Validates: Requirements 11.4, 11.5, 11.6**
 */
@DisplayName(
    "Feature: desktop-packaging, Property 7: For all lists of valid checksum entries (64-character hexadecimal " +
        "digest and Artifact_Name), writing the list with ChecksumFile.write and parsing the result with " +
        "ChecksumFile.read yields a list equal to the original (Validates: Requirements 11.4, 11.5, 11.6)",
)
class ChecksumRoundTripPropertyTest {

    private val digestArb: Arb<String> =
        Arb.list(Arb.element("0123456789abcdef".toList()), 64..64).map { it.joinToString("") }

    /** Names shaped like real artifacts, e.g. `dev-utils-1.2.3-windows-x64.msi`. */
    private val artifactNameArb: Arb<String> = Arb.bind(
        Arb.element("dev-utils", "Dev Utils", "dev_utils"),
        Arb.int(0..20),
        Arb.int(0..20),
        Arb.int(0..20),
        Arb.element("windows-x64", "linux-x64", "macos-aarch64", "macos-x64"),
        Arb.element("msi", "exe", "deb", "rpm", "dmg", "pkg", "zip", "tar.gz"),
    ) { base, major, minor, patch, platform, ext -> "$base-$major.$minor.$patch-$platform.$ext" }

    /**
     * Free-form names built from fragments that include spaces (leading, trailing, doubled), tabs,
     * non-ASCII letters, a surrogate-pair emoji, and Unicode line separators that are not `\n` or `\r`.
     */
    private val freeNameArb: Arb<String> = Arb.list(
        Arb.element(
            "a", "Z", "0", "9", "f", "-", "_", ".", " ", "  ", "\t", "é", "ß", "日本", "Ж", "😀",
            "\u0085", "\u2028", "\u2029", "(1)", "#", "=",
        ),
        1..12,
    ).map { it.joinToString("") }.filter { it.isNotBlank() }

    private val nameArb: Arb<String> = Arb.choice(
        artifactNameArb,
        freeNameArb,
        artifactNameArb.map { " $it " },
    )

    private val entryArb: Arb<ChecksumEntry> = Arb.bind(digestArb, nameArb, ::ChecksumEntry)

    private val entriesArb: Arb<List<ChecksumEntry>> = Arb.choice(
        Arb.constant(emptyList()),
        Arb.list(entryArb, 1..8),
    )

    @Test
    @OptIn(ExperimentalKotest::class)
    fun writeThenReadYieldsOriginalEntries(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 500), entriesArb) { entries ->
            val text = ChecksumFile.write(entries)
            assertEquals(entries, ChecksumFile.read(text).getOrThrow(), "round trip of:\n$text")
        }
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    fun writeWithCrlfLineEndingsThenReadYieldsOriginalEntries(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 200), entriesArb) { entries ->
            val text = ChecksumFile.write(entries).replace("\n", "\r\n")
            assertEquals(entries, ChecksumFile.read(text).getOrThrow(), "CRLF round trip of:\n$text")
        }
    }
}
