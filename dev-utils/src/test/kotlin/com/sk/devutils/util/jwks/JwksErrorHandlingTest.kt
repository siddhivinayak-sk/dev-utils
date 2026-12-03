package com.sk.devutils.util.jwks

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JwksErrorHandlingTest {

    private var server: HttpServer? = null

    @AfterTest
    fun stop() {
        server?.stop(0)
    }

    private fun serve(body: String): String {
        val http = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        http.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            if (path == "/jwks") {
                val bytes = body.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } else {
                exchange.sendResponseHeaders(404, -1)
            }
            exchange.close()
        }
        http.start()
        server = http
        return "http://127.0.0.1:${http.address.port}/jwks"
    }

    private fun request(input: String, options: Map<String, String> = emptyMap()) = UtilityRequest(
        input.toByteArray(),
        null,
        options,
        Charsets.UTF_8,
        CancellationToken.NEVER,
        ProgressSink.IGNORED
    )

    @Test
    fun httpUrlRequiresConfirmation() {
        val utility = JwksConverterUtility()
        val findings = utility.validate(request("http://example.com/jwks"))
        assertEquals(listOf(JwksConverterUtility.OPTION_CONFIRM_HTTP), findings.map { it.optionKey })
        assertFailsWith<IllegalArgumentException> { utility.run(request("http://example.com/jwks")) }
        val confirmed = utility.validate(
            request("http://example.com/jwks", mapOf(JwksConverterUtility.OPTION_CONFIRM_HTTP to "true"))
        )
        assertTrue(confirmed.isEmpty())
    }

    @Test
    fun nonJwksResponseIsReported() {
        val url = serve("""{"hello":"world"}""")
        val options = mapOf(
            JwksConverterUtility.OPTION_CONFIRM_HTTP to "true",
            JwksConverterUtility.OPTION_CONFIRM_PRIVATE to "true"
        )
        val error = assertFailsWith<JwksException> { JwksConverterUtility().run(request(url, options)) }
        assertTrue(error.message.orEmpty().contains("not a JWKS"))
    }

    @Test
    fun nonJwksPastedJsonIsReported() {
        assertFailsWith<JwksException> { JwksConverterUtility().run(request("[1,2]")) }
    }

    @Test
    fun octAndUnsupportedCurveAreSkippedWithReason() {
        val json = """
            {"keys":[
              {"kty":"oct","kid":"sym","k":"c2VjcmV0"},
              {"kty":"EC","kid":"odd","crv":"P-999","x":"AQ","y":"AQ"}
            ]}
        """.trimIndent()
        val entries = JwksPemWriter().convert(json, includePrivate = false, now = Instant.EPOCH).entries
        assertEquals(2, entries.size)
        entries.forEach { entry ->
            assertTrue(entry.skipped)
            assertTrue(entry.skipReason.orEmpty().isNotBlank())
            assertNull(entry.publicPem)
        }
        assertTrue(entries[0].skipReason.orEmpty().contains("oct"))
    }
}
