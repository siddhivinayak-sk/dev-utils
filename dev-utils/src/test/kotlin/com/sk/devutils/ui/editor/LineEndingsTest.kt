package com.sk.devutils.ui.editor

import com.sk.devutils.persist.LineEnding
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LineEndingsTest {

    @Test
    fun countsEachLineEndingKindSeparately() {
        val counts = LineEndings.count("a\r\nb\nc\rd\r\n")
        assertEquals(LineEndingCounts(lf = 1, crlf = 2, cr = 1), counts)
        assertTrue(counts.mixed)
        assertFalse(LineEndings.count("a\nb\n").mixed)
    }

    @Test
    fun detectsPredominantLineEnding() {
        assertEquals(LineEnding.CRLF, LineEndings.detect("a\r\nb\r\nc\nd"))
        assertEquals(LineEnding.CR, LineEndings.detect("a\rb\rc"))
        assertEquals(LineEnding.LF, LineEndings.detect("a\nb\r\nc\n"))
    }

    @Test
    fun detectionWithoutLineBreaksOrWithTieUsesFallback() {
        assertEquals(LineEnding.CRLF, LineEndings.detect("single line", LineEnding.CRLF))
        assertEquals(LineEnding.CR, LineEndings.detect("a\nb\rc", LineEnding.CR))
    }

    @Test
    fun convertsEveryLineEndingToTarget() {
        val mixed = "one\r\ntwo\nthree\rfour"
        assertEquals("one\r\ntwo\r\nthree\r\nfour", LineEndings.convert(mixed, LineEnding.CRLF))
        assertEquals("one\ntwo\nthree\nfour", LineEndings.normalize(mixed))
        assertEquals("one\rtwo\rthree\rfour", LineEndings.convert(mixed, LineEnding.CR))
    }

    @Test
    fun convertedTextContainsOnlyTargetEndingAndKeepsLines() {
        val random = Random(SEED)
        val pieces = listOf("a", "bc", "\r", "\n", "\r\n", "é", " ")
        repeat(ITERATIONS) {
            val text = buildString { repeat(random.nextInt(0, 40)) { append(pieces.random(random)) } }
            val lines = LineEndings.count(text).total
            LineEnding.entries.forEach { target ->
                val converted = LineEndings.convert(text, target)
                val counts = LineEndings.count(converted)
                assertEquals(lines, counts.total, "line count changed for ${target.name}")
                assertFalse(counts.mixed)
                if (lines > 0) assertEquals(target, LineEndings.detect(converted))
                assertEquals(LineEndings.normalize(text), LineEndings.normalize(converted))
            }
        }
    }

    private companion object {
        const val SEED = 46L
        const val ITERATIONS = 200
    }
}
