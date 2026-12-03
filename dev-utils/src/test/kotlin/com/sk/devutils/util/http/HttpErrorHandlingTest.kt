package com.sk.devutils.util.http

import com.sk.devutils.util.http.oauth.OAuthClientAuth
import com.sk.devutils.util.http.oauth.OAuthClientConfig
import com.sk.devutils.util.http.oauth.OAuthException
import com.sk.devutils.util.http.oauth.OAuthFlowRunner
import com.sk.devutils.util.http.stream.SseConfig
import com.sk.devutils.util.http.stream.SseSession
import com.sk.devutils.util.http.stream.StreamState
import com.sk.devutils.util.http.stream.WebSocketConfig
import com.sk.devutils.util.http.stream.WebSocketSession
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.time.Clock
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class HttpErrorHandlingTest {

    private lateinit var server: HttpServer
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private val allow = HttpSafetyHook.ALLOW

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/slow") { ex ->
            Thread.sleep(SLOW_MILLIS)
            ex.sendResponseHeaders(200, -1)
            ex.close()
        }
        server.createContext("/loop") { ex ->
            ex.responseHeaders.add("Location", "/loop")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/hop") { ex ->
            ex.responseHeaders.add("Location", "/ok")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/big") { ex ->
            val body = ByteArray(BIG_SIZE)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/plain") { ex ->
            val body = "<html>boom</html>".toByteArray()
            ex.responseHeaders.add("Content-Type", "text/html")
            ex.sendResponseHeaders(500, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
    }

    @AfterEach
    fun stop() {
        server.stop(0)
    }

    private fun executor() = HttpRequestExecutor(guard = PrivateAddressGuard { emptyList() })

    private fun closedPort(): Int = ServerSocket(0, 0, InetAddress.getLoopbackAddress()).use { it.localPort }

    private fun failure(outcome: HttpOutcome): HttpFailure = (outcome as HttpOutcome.Failure).failure

    private fun secretModel(url: String, options: HttpRequestOptions = HttpRequestOptions()) = HttpRequestModel(
        url = url,
        query = listOf(HttpField("api_key", SECRET)),
        headers = listOf(HttpField("X-Key", SECRET)),
        auth = HttpAuth.Bearer(SECRET),
        version = HttpVersionChoice.HTTP_1_1,
        options = options
    )

    private fun assertNoSecret(failure: HttpFailure) {
        assertFalse(failure.message.contains(SECRET))
        assertFalse((failure.cause ?: "").contains(SECRET))
    }

    @Test
    fun `connection refused is reported as a connect failure without secrets`() {
        val outcome = executor().execute(secretModel("http://127.0.0.1:${closedPort()}/x"), hook = allow)
        val failure = failure(outcome)
        assertEquals(FailureStage.CONNECT, failure.stage)
        assertNoSecret(failure)
    }

    @Test
    fun `unresolvable host is reported as a dns failure without secrets`() {
        val outcome = executor().execute(secretModel("http://no-such-host.invalid/x"), hook = allow)
        val failure = failure(outcome)
        assertEquals(FailureStage.DNS, failure.stage)
        assertNoSecret(failure)
    }

    @Test
    fun `slow server is reported as a timeout without secrets`() {
        val options = HttpRequestOptions(totalTimeoutSeconds = 1, readTimeoutSeconds = 1)
        val failure = failure(executor().execute(secretModel("$base/slow", options), hook = allow))
        assertEquals(FailureStage.TIMEOUT, failure.stage)
        assertNoSecret(failure)
    }

    @Test
    fun `redirect size and plain-http-to-https policy failures carry their stage`() {
        val loop = failure(
            executor().execute(secretModel("$base/loop", HttpRequestOptions(maxRedirects = 2)), hook = allow)
        )
        assertEquals(FailureStage.REDIRECT, loop.stage)
        val downgrade = failure(
            executor().execute(secretModel("$base/hop", HttpRequestOptions(httpsOnlyRedirects = true)), hook = allow)
        )
        assertEquals(FailureStage.REDIRECT, downgrade.stage)
        val big = failure(
            executor().execute(secretModel("$base/big", HttpRequestOptions(maxBodyBytes = BIG_SIZE / 2L)), hook = allow)
        )
        assertEquals(FailureStage.SIZE, big.stage)
        listOf(loop, downgrade, big).forEach(::assertNoSecret)
    }

    @Test
    fun `unresolved variable sends no request and records no history`() {
        val executor = executor()
        val error = assertThrows<UnresolvedVariablesException> {
            executor.execute(HttpRequestModel(url = "$base/big", headers = listOf(HttpField("X", "{{nope}}"))), hook = allow)
        }
        assertEquals(setOf("nope"), error.names)
        assertTrue(executor.history.entries().isEmpty())
    }

    @Test
    fun `curl parse errors name the problem`() {
        val unterminated = assertThrows<CurlParseException> { CurlCodec.parse("curl -H 'X: a https://example.com") }
        assertTrue(unterminated.message!!.contains("quote"))
        val missingValue = assertThrows<CurlParseException> { CurlCodec.parse("curl https://example.com -H") }
        assertTrue(missingValue.message!!.contains("-H") || missingValue.message!!.contains("header", ignoreCase = true))
        assertThrows<CurlParseException> { CurlCodec.parse("curl -X POST") }
        assertThrows<CurlParseException> { CurlCodec.parse("wget https://example.com") }
    }

    @Test
    fun `har import errors identify the failing entry`() {
        assertThrows<HarFormatException> { HarCodec.import("{\"log\": ") }
        assertThrows<HarFormatException> { HarCodec.import("{}") }
        val error = assertThrows<HarFormatException> {
            HarCodec.import("""{"log":{"entries":[{"request":{"method":"GET","url":"http://a"}}]}}""")
        }
        assertTrue(error.message!!.contains("Entry 1"))
    }

    @Test
    fun `openapi yaml syntax error reports a position`() {
        val error = assertThrows<ImportException> { OpenApiImporter().import("openapi: 3.0.0\npaths: [unclosed\n  - x: : :\n") }
        assertNotNull(error.line)
        assertTrue(error.message!!.contains("line"))
    }

    @Test
    fun `sse connection failure ends in a failed state with a message`() {
        val core = HttpClientCore(HttpClientSettings(version = HttpClient.Version.HTTP_1_1, guardPrivateAddresses = false))
        val session = SseSession(core, SseConfig(URI("http://127.0.0.1:${closedPort()}/sse")), allow)
        session.start()
        assertTrue(session.awaitDone(WAIT_MILLIS))
        assertEquals(StreamState.FAILED, session.state)
        assertFalse(session.failure.isNullOrBlank())
    }

    @Test
    fun `websocket refused connection and rejected handshake fail the session`() {
        val core = HttpClientCore(HttpClientSettings(version = HttpClient.Version.HTTP_1_1, guardPrivateAddresses = false))
        val refused = WebSocketSession(core, WebSocketConfig(URI("ws://127.0.0.1:${closedPort()}/")), allow)
        assertThrows<HttpCoreException> { refused.connect() }
        assertEquals(StreamState.FAILED, refused.state)
        val rejected = WebSocketSession(core, WebSocketConfig(URI("ws://127.0.0.1:${server.address.port}/plain")), allow)
        assertThrows<HttpCoreException> { rejected.connect() }
        assertEquals(StreamState.FAILED, rejected.state)
    }

    @Test
    fun `oauth endpoint failures never include the client secret`() {
        val runner = OAuthFlowRunner(
            HttpClientCore(HttpClientSettings(version = HttpClient.Version.HTTP_1_1, guardPrivateAddresses = false)),
            Clock.systemUTC(),
            allow
        )
        fun config(url: String) = OAuthClientConfig(
            tokenUrl = url,
            clientId = "cid",
            clientSecret = SECRET,
            clientAuth = OAuthClientAuth.CLIENT_SECRET_POST
        )
        val htmlError = assertThrows<OAuthException> { runner.clientCredentials(config("$base/plain")) }
        assertEquals(500, htmlError.httpStatus)
        assertEquals("http_error", htmlError.error)
        assertFalse(htmlError.message!!.contains(SECRET))
        val refused = assertThrows<OAuthException> { runner.clientCredentials(config("http://127.0.0.1:${closedPort()}/t")) }
        assertEquals("request_failed", refused.error)
        assertFalse(refused.message!!.contains(SECRET))
    }

    private companion object {
        const val SECRET = "s3cr3t-Value-42"
        const val BIG_SIZE = 200_000
        const val SLOW_MILLIS = 3000L
        const val WAIT_MILLIS = 10_000L
    }
}
