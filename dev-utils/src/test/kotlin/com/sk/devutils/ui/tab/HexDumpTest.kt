package com.sk.devutils.ui.tab

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HexDumpTest {
    @Test
    fun formatsOffsetsHexBytesAndPrintableCharacters() {
        val bytes = "Hello, hex dump!".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x00, 0xFF.toByte())
        val lines = HexDump.format(bytes, 16).lines()
        assertEquals(2, lines.size)
        assertEquals("00000000  48 65 6c 6c 6f 2c 20 68 65 78 20 64 75 6d 70 21  |Hello, hex dump!|", lines[0])
        assertEquals("00000010  " + "00 ff".padEnd(47) + "  |..|", lines[1])
    }

    @Test
    fun emptyInputProducesAnEmptyDump() {
        assertEquals("", HexDump.format(ByteArray(0)))
    }

    @Test
    fun outputStopsAtTheLimit() {
        val dump = HexDump.format(ByteArray(100) { it.toByte() }, 16, limit = 40)
        val lines = dump.lines()
        assertEquals(3, lines.size)
        assertTrue(lines.last().startsWith("00000020  20 21 22 23 24 25 26 27 "))
        assertTrue(lines.last().endsWith("| !\"#\$%&'|"))
        assertTrue(HexDump.isTruncated(100, 40))
        assertFalse(HexDump.isTruncated(40, 40))
        assertTrue(HexDump.isTruncated(HexDump.MAX_BYTES + 1))
    }
}
