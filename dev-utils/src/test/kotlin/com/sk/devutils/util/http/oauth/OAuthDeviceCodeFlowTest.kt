package com.sk.devutils.util.http.oauth

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.HttpSafetyHook
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.http.HttpClient
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class OAuthDeviceCodeFlowTest {

    private class Flag : CancellationToken {
        @Volatile
        var raised = false
        override val cancelled: Boolean get() = raised
    }

    private class Recorded(val authorization: String?, val body: String)

    private lateinit var server: HttpServer
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private val clock = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)
    private val deviceRequests = CopyOnWriteArrayList<Recorded>()
    private val tokenRequests = CopyOnWriteArrayList<Recorded>()
    private val tokenReplies = ConcurrentLinkedQueue<Pair<Int, String>>()
    private val sleeps = CopyOnWriteArrayList<Long>()
    private var deviceReply = DEVICE_REPLY

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/device") { ex -> reply(ex, 200, deviceReply, deviceRequests) }
        server.createContext("/token") { ex ->
            val (status, json) = tokenReplies.poll() ?: (400 to PENDING)
            reply(ex, status, json, tokenRequests)
        }
        server.createContext("/.well-known/openid-configuration") { ex ->
            reply(ex, 200, """{"token_endpoint":"$base/token","device_authorization_endpoint":"$base/device"}""", CopyOnWriteArrayList())
        }
        server.start()
    }

    @AfterEach
    fun stop() {
        server.stop(0)
    }

    private fun reply(ex: HttpExchange, status: Int, json: String, sink: MutableList<Recorded>) {
        sink += Recorded(ex.requestHeaders.getFirst("Authorization"), String(ex.requestBody.readAllBytes()))
        val bytes = json.toByteArray()
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun runner(
        hook: HttpSafetyHook = HttpSafetyHook.ALLOW,
        onSleep: (CancellationToken) -> Unit = {}
    ) = OAuthFlowRunner(
        HttpClientCore(HttpClientSettings().copy(version = HttpClient.Version.HTTP_1_1)),
        clock,
        hook,
        sleeper = { duration, cancellation ->
            sleeps += duration.seconds
            onSleep(cancellation)
        }
    )

    private fun config(auth: OAuthClientAuth = OAuthClientAuth.CLIENT_SECRET_BASIC) = OAuthClientConfig(
        tokenUrl = "$base/token",
        clientId = "cid",
        clientSecret = SECRET,
        clientAuth = auth,
        scope = "a b",
        deviceAuthorizationUrl = "$base/device"
    )

    @Test
    fun `device code succeeds after pending answers and sends the grant fields`() {
        tokenReplies += 400 to PENDING
        tokenReplies += 400 to PENDING
        tokenReplies += 200 to GRANTED
        val shown = mutableListOf<DeviceAuthorization>()

        val tokens = runner().deviceCode(config(), { shown += it })

        assertEquals("at1", tokens.accessToken)
        assertEquals("r1", tokens.refreshToken)
        assertEquals(clock.instant().plusSeconds(120), tokens.expiresAt)
        assertEquals(listOf(5L, 5L, 5L), sleeps.toList())
        val authorization = shown.single()
        assertEquals("WDJB-MJHT", authorization.userCode)
        assertEquals("https://idp.example/device", authorization.verificationUri)
        assertEquals("https://idp.example/device?user_code=WDJB-MJHT", authorization.browserUri)
        val device = deviceRequests.single()
        assertTrue(device.authorization!!.startsWith("Basic "))
        assertTrue(device.body.contains("client_id=cid"))
        assertTrue(device.body.contains("scope=a+b"))
        assertEquals(3, tokenRequests.size)
        val poll = tokenRequests.first().body
        assertTrue(poll.contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code"))
        assertTrue(poll.contains("device_code=dev123"))
        assertFalse(poll.contains(SECRET))
    }

    @Test
    fun `slow down adds five seconds to the polling interval`() {
        tokenReplies += 400 to SLOW_DOWN
        tokenReplies += 400 to PENDING
        tokenReplies += 200 to GRANTED

        runner().deviceCode(config(OAuthClientAuth.CLIENT_SECRET_POST), {})

        assertEquals(listOf(5L, 10L, 10L), sleeps.toList())
        assertTrue(tokenRequests.all { it.body.contains("client_secret=$SECRET") })
    }

    @Test
    fun `server interval is used and expired token ends the flow`() {
        deviceReply = DEVICE_REPLY.replace(""""interval":5""", """"interval":2""")
        tokenReplies += 400 to """{"error":"expired_token"}"""

        val failure = assertThrows<OAuthException> { runner().deviceCode(config(), {}) }

        assertEquals("expired_token", failure.error)
        assertEquals(400, failure.httpStatus)
        assertEquals(listOf(2L), sleeps.toList())
        assertEquals(1, tokenRequests.size)
        assertNoSecrets(failure)
    }

    @Test
    fun `device code deadline stops polling without a further request`() {
        deviceReply = DEVICE_REPLY.replace(""""expires_in":600""", """"expires_in":10""")

        val failure = assertThrows<OAuthException> { runner().deviceCode(config(), {}) }

        assertEquals("expired_token", failure.error)
        assertEquals(listOf(5L, 5L), sleeps.toList())
        assertEquals(1, tokenRequests.size)
    }

    @Test
    fun `access denied ends the flow and keeps secrets out of the error`() {
        tokenReplies += 400 to """{"error":"access_denied"}"""

        val failure = assertThrows<OAuthException> { runner().deviceCode(config(OAuthClientAuth.CLIENT_SECRET_POST), {}) }

        assertEquals("access_denied", failure.error)
        assertTrue(failure.errorDescription!!.isNotBlank())
        assertNoSecrets(failure)
    }

    @Test
    fun `cancellation stops polling before any token request`() {
        val cancellation = Flag()

        val failure = assertThrows<OAuthException> {
            runner(onSleep = { cancellation.raised = true }).deviceCode(config(), {}, cancellation)
        }

        assertEquals("cancelled", failure.error)
        assertTrue(tokenRequests.isEmpty())
    }

    @Test
    fun `cancellation after a pending answer sends no further request`() {
        val cancellation = Flag()
        tokenReplies += 400 to PENDING

        val failure = assertThrows<OAuthException> {
            runner(onSleep = { if (sleeps.size == 2) cancellation.raised = true }).deviceCode(config(), {}, cancellation)
        }

        assertEquals("cancelled", failure.error)
        assertEquals(1, tokenRequests.size)
    }

    @Test
    fun `default sleeper returns at once for a cancelled token`() {
        val cancellation = Flag().apply { raised = true }
        val started = System.nanoTime()
        sleepUnlessCancelled(Duration.ofSeconds(30), cancellation)
        assertTrue(Duration.ofNanos(System.nanoTime() - started) < Duration.ofSeconds(5))
    }

    @Test
    fun `missing device authorization url and malformed responses are reported`() {
        val missing = assertThrows<OAuthException> { runner().deviceCode(config().copy(deviceAuthorizationUrl = null), {}) }
        assertEquals("missing_device_authorization_url", missing.error)

        deviceReply = """{"user_code":"X"}"""
        val invalid = assertThrows<OAuthException> { runner().deviceCode(config(), {}) }
        assertEquals("invalid_device_response", invalid.error)
        assertTrue(tokenRequests.isEmpty())
    }

    @Test
    fun `plain http endpoint needs confirmation and is refused without it`() {
        val failure = assertThrows<OAuthException> { runner(HttpSafetyHook.DENY).deviceCode(config(), {}) }

        assertEquals("refused", failure.error)
        assertTrue(deviceRequests.isEmpty())
    }

    @Test
    fun `discovery reads the device authorization endpoint`() {
        val endpoints = runner().discover(base)

        assertEquals("$base/device", endpoints.deviceAuthorizationUrl)
        assertEquals("$base/token", endpoints.tokenUrl)
        assertNull(endpoints.authorizationUrl)
    }

    @Test
    fun `discovery accepts a complete well-known URL`() {
        val endpoints = runner().discover("$base/.well-known/openid-configuration")
        assertEquals("$base/device", endpoints.deviceAuthorizationUrl)
        assertEquals("$base/token", endpoints.tokenUrl)
    }

    private fun assertNoSecrets(failure: OAuthException) {
        assertFalse(failure.message!!.contains(SECRET))
        assertFalse(failure.message!!.contains("dev123"))
    }

    private companion object {
        const val SECRET = "s3cr3t-Value-42"
        const val PENDING = """{"error":"authorization_pending"}"""
        const val SLOW_DOWN = """{"error":"slow_down"}"""
        const val GRANTED = """{"access_token":"at1","token_type":"Bearer","expires_in":120,"refresh_token":"r1"}"""
        const val DEVICE_REPLY = """{"device_code":"dev123","user_code":"WDJB-MJHT","verification_uri":"https://idp.example/device",""" +
            """"verification_uri_complete":"https://idp.example/device?user_code=WDJB-MJHT","expires_in":600,"interval":5}"""
    }
}
