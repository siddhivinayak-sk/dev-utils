package com.sk.devutils.util.http

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.printableAscii
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName

class HarRoundTripPropertyTest {

    private val tokens = Arb.string(1..10, Codepoint.alphanumeric())
    private val printable = Arb.string(0..20, Codepoint.printableAscii())

    private val headers: Arb<List<HttpField>> =
        Arb.list(arbitrary { HttpField(tokens.bind(), printable.bind()) }, 0..5)

    private val bodies: Arb<CappedBody> = Arb.choice(
        Arb.string(0..60, Codepoint.printableAscii()).map { CappedBody.of(it.toByteArray(Charsets.UTF_8)) },
        Arb.string(0..30, Arb.choice(Arb.int(0x20..0x7E), Arb.int(0xA0..0x2FFF)).map(::Codepoint))
            .map { CappedBody.of(it.toByteArray(Charsets.UTF_8)) },
        Arb.byteArray(Arb.int(0..64), Arb.byte()).map { CappedBody.of(it) }
    )

    private val timings: Arb<ExchangeTiming> = arbitrary {
        val phase = Arb.long(0L..5000L).orNull(0.3)
        ExchangeTiming(phase.bind(), phase.bind(), phase.bind(), phase.bind(), phase.bind())
    }

    private val exchanges: Arb<HttpExchange> = arbitrary {
        val responseBody = bodies.bind()
        HttpExchange(
            startedAt = Instant.ofEpochMilli(Arb.long(0L..4_000_000_000_000L).bind()),
            source = Arb.element(ExchangeSource.entries).bind(),
            method = Arb.element("GET", "POST", "PUT", "DELETE", "PATCH").bind(),
            url = "https://" + tokens.bind().lowercase() + ".example.com/" + tokens.bind() + "?k=" + tokens.bind(),
            httpVersion = Arb.element("HTTP/1.1", "HTTP/2").bind(),
            requestHeaders = headers.bind(),
            requestBody = bodies.bind(),
            status = Arb.int(100..599).bind(),
            statusText = tokens.bind(),
            responseHeaders = headers.bind(),
            responseBody = responseBody,
            durationMillis = Arb.long(0L..100_000L).bind(),
            hop = Arb.int(0..5).bind(),
            redirect = Arb.boolean().bind(),
            timing = timings.bind(),
            encodedSize = responseBody.totalSize,
            decodedSize = responseBody.totalSize,
            contentEncodings = Arb.list(Arb.element("gzip", "br", "deflate"), 0..2).bind()
        )
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: devutils-v1-1-expansion, Property 10: HAR export/import round trip (Validates: Requirements 14.13)")
    fun exportingWithSecretsAndImportingReturnsEquivalentExchanges(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 100), Arb.list(exchanges, 0..4)) { original ->
            val restored = HarCodec.import(HarCodec.export(original, includeSecrets = true))
            assertEquals(original.size, restored.size)
            original.zip(restored).forEach { (a, b) ->
                assertEquals(a, b)
                assertEquals(a.requestBody.bytes.toList(), b.requestBody.bytes.toList())
                assertEquals(a.responseBody.bytes.toList(), b.responseBody.bytes.toList())
            }
        }
    }
}
