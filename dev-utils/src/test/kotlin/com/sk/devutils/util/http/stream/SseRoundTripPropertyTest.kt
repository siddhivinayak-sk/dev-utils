package com.sk.devutils.util.http.stream

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.printableAscii
import io.kotest.property.arbitrary.string
import io.kotest.property.arbitrary.bind
import io.kotest.property.checkAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName

class SseRoundTripPropertyTest {

    private val lineChars = Arb.string(0..20, Arb.choice(
        Codepoint.printableAscii(),
        Arb.int(0xA0..0x2FFF).map(::Codepoint),
        Arb.int(0x1F300..0x1F64F).map(::Codepoint)
    ))

    private val dataArb = Arb.list(lineChars, 1..4).map { it.joinToString("\n") }

    private val typeArb = Arb.string(1..10, Codepoint.printableAscii())

    private val idArb = Arb.string(0..10, Codepoint.printableAscii()).orNull(0.4)

    private val retryArb = Arb.long(0L..1_000_000L).orNull(0.5)

    private val eventArb = Arb.bind(typeArb, dataArb, idArb, retryArb) { type, data, id, retry ->
        SseEvent(type = type, data = data, id = id, retry = retry)
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: devutils-v1-1-expansion, Property 14: Server-Sent Events format/parse round trip (Validates: Requirements 28.22)")
    fun formattedSseEventsParseBackRegardlessOfChunkingAndLineEndings(): Unit = runBlocking {
        checkAll(
            PropTestConfig(iterations = 200),
            Arb.list(eventArb, 0..6),
            Arb.element("\n", "\r", "\r\n"),
            Arb.list(Arb.int(0..1000), 0..8)
        ) { events, eol, cuts ->
            val wire = SseEventFormatter.format(events).replace("\n", eol)
            val points = cuts.map { if (wire.isEmpty()) 0 else it % (wire.length + 1) }.distinct().sorted()
            val parser = SseEventParser(clock = { 0L })
            val parsed = mutableListOf<SseEvent>()
            var start = 0
            for (p in points + wire.length) {
                parsed += parser.feed(wire.substring(start, p))
                start = p
            }
            assertEquals(events, parsed)
        }
    }
}
