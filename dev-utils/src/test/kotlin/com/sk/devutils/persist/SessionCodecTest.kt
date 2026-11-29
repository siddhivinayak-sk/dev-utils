package com.sk.devutils.persist

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class SessionCodecTest {

    private val codec = SessionCodec(maxTabContentBytes = 8)

    @Test
    fun contentWithinCapIsKept() {
        val content = TabContent.Stored("abcdefgh")
        assertSame(content, codec.capContent(content))
    }

    @Test
    fun shortContentSkipsEncodingAndIsKept() {
        val content = TabContent.Stored("ab")
        assertSame(content, codec.capContent(content))
    }

    @Test
    fun contentBeyondCapBecomesTruncationMarker() {
        assertEquals(TabContent.Truncated(9), codec.capContent(TabContent.Stored("abcdefghi")))
    }

    @Test
    fun capCountsUtf8BytesNotCharacters() {
        assertEquals(TabContent.Stored("ééé"), codec.capContent(TabContent.Stored("ééé")))
        assertEquals(TabContent.Truncated(10), codec.capContent(TabContent.Stored("ééééé")))
        assertEquals(TabContent.Truncated(12), codec.capContent(TabContent.Stored("\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00")))
    }

    @Test
    fun existingTruncationMarkerIsUnchanged() {
        val marker = TabContent.Truncated(42)
        assertSame(marker, codec.capContent(marker))
    }

    @Test
    fun zeroCapTruncatesAnyNonEmptyContent() {
        val zero = SessionCodec(0)
        assertEquals(TabContent.Stored(""), zero.capContent(TabContent.Stored("")))
        assertEquals(TabContent.Truncated(1), zero.capContent(TabContent.Stored("x")))
    }

    @Test
    fun capStateAppliesToEveryTabOnly() {
        val policy = SessionPolicy()
        val small = policy.emptyTab().copy(inputContent = TabContent.Stored("tiny"))
        val large = policy.emptyTab().copy(inputContent = TabContent.Stored("much too large"))
        val state = policy.emptySession().copy(tabs = listOf(small, large), activeTabIndex = 1)
        val capped = codec.capState(state)
        assertEquals(small, capped.tabs[0])
        assertEquals(TabContent.Truncated(14), capped.tabs[1].inputContent)
        assertEquals(listOf(1), capped.truncatedTabIndices)
        assertEquals(state.copy(tabs = capped.tabs), capped)
    }

    @Test
    fun negativeCapIsRejected() {
        assertFailsWith<IllegalArgumentException> { SessionCodec(-1) }
    }

    @Test
    fun stringMapRoundTripsSpecialCharactersAndOrder() {
        val values = linkedMapOf(
            "mode" to "encode",
            "quote" to "say \"hi\"\n\ttab",
            "unicode" to "日本語 \uD83D\uDE00",
            "empty" to ""
        )
        val decoded = codec.decodeStringMap(codec.encodeStringMap(values))
        assertEquals(values, decoded)
        assertEquals(values.keys.toList(), decoded.keys.toList())
        assertEquals(emptyMap(), codec.decodeStringMap(codec.encodeStringMap(emptyMap())))
    }

    @Test
    fun malformedOrNonStringMapsAreRejected() {
        assertFailsWith<SessionFormatException> { codec.decodeStringMap("{not json") }
        assertFailsWith<SessionFormatException> { codec.decodeStringMap("[\"a\"]") }
        assertFailsWith<SessionFormatException> { codec.decodeStringMap("{\"a\":1}") }
        assertFailsWith<SessionFormatException> { codec.decodeStringMap("") }
    }

    @Test
    fun contentColumnsRoundTrip() {
        val stored = TabContent.Stored("hello")
        val truncated = TabContent.Truncated(2048)
        for (content in listOf(stored, truncated)) {
            val decoded = codec.decodeContent(
                codec.contentKind(content),
                codec.contentText(content),
                codec.originalBytes(content)
            )
            assertEquals(content, decoded)
        }
        assertNull(codec.contentText(truncated))
        assertNull(codec.originalBytes(stored))
    }

    @Test
    fun invalidContentColumnsAreRejected() {
        assertFailsWith<SessionFormatException> { codec.decodeContent("STORED", null, null) }
        assertFailsWith<SessionFormatException> { codec.decodeContent("TRUNCATED", null, null) }
        assertFailsWith<SessionFormatException> { codec.decodeContent("TRUNCATED", null, -5) }
        assertFailsWith<SessionFormatException> { codec.decodeContent("OTHER", "x", null) }
    }

    @Test
    fun lineEndingsAndInstantsDecode() {
        LineEnding.entries.forEach { assertEquals(it, codec.decodeLineEnding(it.name)) }
        assertFailsWith<SessionFormatException> { codec.decodeLineEnding("lf") }
        val instant = Instant.parse("2024-05-06T07:08:09.123456789Z")
        assertEquals(instant, codec.decodeInstant(codec.encodeInstant(instant)))
        assertFailsWith<SessionFormatException> { codec.decodeInstant("yesterday") }
    }
}
