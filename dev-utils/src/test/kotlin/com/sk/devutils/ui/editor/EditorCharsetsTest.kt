package com.sk.devutils.ui.editor

import com.sk.devutils.persist.LineEnding
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class EditorCharsetsTest {

    @Test
    fun detectsCharsetFromByteOrderMark() {
        val utf8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "hi".toByteArray()
        assertEquals(CharsetDetection(Charsets.UTF_8, 3), EditorCharsets.detect(utf8))
        assertEquals(DecodedText("hi", Charsets.UTF_8), EditorCharsets.decode(utf8))
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "hi".toByteArray(Charsets.UTF_16LE)
        assertEquals(DecodedText("hi", Charsets.UTF_16LE), EditorCharsets.decode(utf16))
    }

    @Test
    fun detectsUtf16WithoutBomAndLegacyFallback() {
        assertEquals(Charsets.UTF_16LE, EditorCharsets.detect("plain text".toByteArray(Charsets.UTF_16LE)).charset)
        assertEquals(Charsets.UTF_16BE, EditorCharsets.detect("plain text".toByteArray(Charsets.UTF_16BE)).charset)
        assertEquals(Charsets.UTF_8, EditorCharsets.detect("caf\u00e9 \u20ac".toByteArray()).charset)
        val latin = "caf\u00e9".toByteArray(Charsets.ISO_8859_1)
        assertEquals(DecodedText("caf\u00e9", EditorCharsets.detect(latin).charset), EditorCharsets.decode(latin))
    }

    @Test
    fun byteLengthMatchesEncodedSize() {
        val text = "a\u00e9\u20ac\uD83D\uDE00"
        listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16, Charsets.ISO_8859_1).forEach { charset ->
            assertEquals(text.toByteArray(charset).size.toLong(), EditorCharsets.byteLength(text, charset), charset.name())
        }
        assertEquals(0L, EditorCharsets.byteLength("", Charsets.UTF_16))
    }

    @Test
    fun reencodeReportsFirstUnrepresentableCharacterWithPosition() {
        val outcome = EditorCharsets.reencode("ok\nsecond \u20ac line \u4e2d", Charsets.ISO_8859_1)
        val failure = assertIs<ReencodeOutcome.Unrepresentable>(outcome)
        assertEquals(UnrepresentableChar(index = 10, codePoint = 0x20AC, line = 2, column = 8), failure.character)
        assertEquals("U+20AC", failure.character.unicodeName)
        assertEquals("\u20ac", failure.character.display)
        assertEquals(Charsets.UTF_8, failure.suggestion)
    }

    @Test
    fun reencodeSucceedsWhenEveryCharacterFits() {
        val outcome = assertIs<ReencodeOutcome.Encoded>(EditorCharsets.reencode("caf\u00e9", Charsets.ISO_8859_1))
        assertContentEquals("caf\u00e9".toByteArray(Charsets.ISO_8859_1), outcome.bytes)
        assertNull(EditorCharsets.firstUnrepresentable("\uD83D\uDE00", Charsets.UTF_8))
        assertEquals(0xD83D, EditorCharsets.firstUnrepresentable("a\uD83D", Charsets.UTF_8)?.codePoint)
    }

    @Test
    fun likelyCharsetKeepsCompatibleSelection() {
        assertEquals(Charsets.US_ASCII, EditorCharsets.likelyFor("abc", Charsets.US_ASCII))
        assertEquals(Charsets.UTF_8, EditorCharsets.likelyFor("\u20ac", Charsets.US_ASCII))
    }

    @Test
    fun metricsCountLogicalCharactersBytesAndLines() {
        val normalized = "ab\n\u00e9\n"
        assertEquals(ContentMetrics(chars = 5, bytes = 6, lines = 3), TextMetrics.measure(normalized, LineEnding.LF, Charsets.UTF_8))
        assertEquals(ContentMetrics(chars = 7, bytes = 8, lines = 3), TextMetrics.measure(normalized, LineEnding.CRLF, Charsets.UTF_8))
        assertEquals(ContentMetrics(chars = 0, bytes = 0, lines = 1), TextMetrics.measure("", LineEnding.CRLF, Charsets.UTF_8))
        assertEquals(4L, TextMetrics.selectedChars("a\nb", LineEnding.CRLF))
    }

    @Test
    fun copyAsRendersPlainBase64AndHex() {
        assertEquals("hi", CopyAsFormat.PLAIN.render("hi", Charsets.UTF_8))
        assertEquals("aGk=", CopyAsFormat.BASE64.render("hi", Charsets.UTF_8))
        assertEquals("6869", CopyAsFormat.HEX.render("hi", Charsets.UTF_8).lowercase())
    }
}
