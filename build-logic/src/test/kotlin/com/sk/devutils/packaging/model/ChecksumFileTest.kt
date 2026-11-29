package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ChecksumFileTest {

    private val digestA = "a".repeat(64)
    private val digestB = "0123456789abcdef".repeat(4)
    private val entries = listOf(
        ChecksumEntry(digestA, "dev-utils-1.2.3-linux-x64.tar.gz"),
        ChecksumEntry(digestB, "dev-utils-1.2.3-linux-x64.deb"),
    )

    private fun failureLine(text: String): Int {
        val error = ChecksumFile.read(text).exceptionOrNull()
        assertTrue(error is ChecksumFormatException, "expected ChecksumFormatException but got $error")
        error as ChecksumFormatException
        assertTrue("line ${error.lineNumber}" in error.message!!, error.message)
        return error.lineNumber
    }

    @Test
    fun `write uses sha256sum format with two spaces and trailing newline`() {
        assertEquals(
            "$digestA  dev-utils-1.2.3-linux-x64.tar.gz\n$digestB  dev-utils-1.2.3-linux-x64.deb\n",
            ChecksumFile.write(entries),
        )
        assertEquals("", ChecksumFile.write(emptyList()))
    }

    @Test
    fun `read parses written text and empty text`() {
        assertEquals(entries, ChecksumFile.read(ChecksumFile.write(entries)).getOrThrow())
        assertEquals(emptyList<ChecksumEntry>(), ChecksumFile.read("").getOrThrow())
    }

    @Test
    fun `read accepts CRLF endings, a missing trailing newline, and upper-case digests`() {
        val crlf = ChecksumFile.write(entries).replace("\n", "\r\n")
        assertEquals(entries, ChecksumFile.read(crlf).getOrThrow())
        assertEquals(entries, ChecksumFile.read(ChecksumFile.write(entries).removeSuffix("\n")).getOrThrow())
        assertEquals(
            listOf(ChecksumEntry(digestB, "x.zip")),
            ChecksumFile.read("${digestB.uppercase()}  x.zip\n").getOrThrow(),
        )
    }

    @Test
    fun `read reports the 1-based line number of the first malformed line`() {
        val good = "$digestA  ok.zip"
        assertEquals(2, failureLine("$good\n${"a".repeat(63)}  short.zip\n"))          // short digest
        assertEquals(1, failureLine("${"g".repeat(64)}  nonhex.zip\n$good\n"))         // non-hex
        assertEquals(3, failureLine("$good\n$good\n$digestA  \n"))                     // missing name
        assertEquals(3, failureLine("$good\n$good\n$digestA\n"))                       // missing separator and name
        assertEquals(2, failureLine("$good\r\n$digestA single.zip\r\n"))              // single space
        assertEquals(2, failureLine("$good\n\n$good\n"))                               // empty middle line
        assertEquals(2, failureLine("$good\n${"b".repeat(65)}  long.zip\n$digestA x\n")) // long digest
    }

    @Test
    fun `entry rejects invalid digests and names`() {
        assertThrows<IllegalArgumentException> { ChecksumEntry("A".repeat(64), "x.zip") }
        assertThrows<IllegalArgumentException> { ChecksumEntry("a".repeat(63), "x.zip") }
        assertThrows<IllegalArgumentException> { ChecksumEntry(digestA, " ") }
        assertThrows<IllegalArgumentException> { ChecksumEntry(digestA, "a\nb") }
    }
}
