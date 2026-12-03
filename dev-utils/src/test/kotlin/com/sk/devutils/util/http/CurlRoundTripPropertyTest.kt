package com.sk.devutils.util.http

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

class CurlRoundTripPropertyTest {

    private val awkwardChars: Arb<Codepoint> = Arb.choice(
        Arb.int(0x20..0x7E),
        Arb.element(0x27, 0x22, 0x5C, 0x60, 0x24, 0x25, 0x5E, 0x26, 0x20, 0x3B, 0x3A, 0x7C),
        Arb.int(0xC0..0x2FF),
        Arb.int(0x4E00..0x4E50),
        Arb.int(0x1F300..0x1F64F)
    ).map(::Codepoint)

    private fun awkward(range: IntRange): Arb<String> = Arb.string(range, awkwardChars)

    private val methods = Arb.element("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD")

    private val urls: Arb<String> = Arb.bind(
        Arb.element("http", "https"),
        Arb.string(1..10, Codepoint.alphanumeric()),
        awkward(0..20)
    ) { scheme, host, rest -> "$scheme://$host.example.com/$rest" }

    private val headerNames: Arb<String> = Arb.string(1..10, Codepoint.alphanumeric()).map { "X-$it" }

    private val headerValues: Arb<String> = awkward(1..25).filter { it == it.trim() && it.isNotEmpty() }

    private val headers: Arb<List<HttpField>> = Arb.list(
        Arb.bind(headerNames, headerValues, Arb.element(true)) { n, v, e -> HttpField(n, v, e) },
        0..4
    )

    private val bodies: Arb<HttpBody> = Arb.choice(
        Arb.element<HttpBody>(HttpBody.None),
        awkward(0..40).map { HttpBody.Raw(it.replace("\r", ""), "text/plain") },
        awkward(1..40).map { HttpBody.Raw(it.replace("\r", ""), "application/json") }
    )

    private val dialects = Arb.element(ShellDialect.BASH, ShellDialect.POWERSHELL, ShellDialect.CMD)

    @OptIn(ExperimentalKotest::class)
    @Test
    fun `render then parse returns an equivalent request for every dialect`(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 200), methods, urls, headers, bodies, dialects) { method, url, hdrs, body, dialect ->
            val model = HttpRequestModel(method = method, url = url, headers = hdrs, body = body)
            val command = CurlCodec.render(model, dialect, includeSecrets = true)
            val parsed = CurlCodec.parse(command, dialect).request
            assertEquals(method, parsed.method, command)
            assertEquals(url, parsed.url, command)
            assertEquals(hdrs, parsed.headers, command)
            assertEquals(body, parsed.body, command)
        }
    }
}
