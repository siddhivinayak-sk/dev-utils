package com.sk.devutils.util.http

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HttpClientUtilityTest {

    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).also { s ->
        s.createContext("/echo") { exchange ->
            val body = exchange.requestBody.readAllBytes()
            val reply = ("""{"method":"${exchange.requestMethod}","body":"${String(body)}","x":"${exchange.requestHeaders.getFirst("X-Test")}"}""")
                .toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        }
        s.start()
    }

    private val base get() = "http://127.0.0.1:${server.address.port}"

    @AfterTest
    fun stop() = server.stop(0)

    private fun request(body: String, headers: String?, vararg options: Pair<String, String>) = UtilityRequest(
        body.toByteArray(), headers?.toByteArray(), options.toMap(), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED
    )

    @Test
    fun descriptorIsNetworkCategory() {
        assertEquals(UtilityCategory.NETWORK, HttpClientUtility().descriptor.category)
        assertEquals("http-client", HttpClientUtility().descriptor.id)
    }

    @Test
    fun sendsOneRequestWithHeadersAndBody() {
        val result = HttpClientUtility().run(
            request(
                "hi", "X-Test: {{v}}",
                "method" to "POST", "url" to "$base/echo", "contentType" to "text/plain",
                "variables" to "v=42", "allowPrivateAddress" to "true", "view" to "RAW"
            )
        )
        val text = String(result.output)
        assertEquals("200", result.details["status"])
        assertTrue(text.contains("\"method\":\"POST\"") && text.contains("\"body\":\"hi\"") && text.contains("\"x\":\"42\""), text)
    }

    @Test
    fun privateAddressNeedsConfirmationAndInvalidInputIsReported() {
        val denied = assertFailsWith<IllegalStateException> {
            HttpClientUtility().run(request("", null, "url" to "$base/echo"))
        }
        assertTrue(denied.message!!.contains("REFUSED"), denied.message)
        assertTrue(HttpClientUtility().validate(request("", "bad header", "url" to "ftp://x")).size >= 2)
    }
}
