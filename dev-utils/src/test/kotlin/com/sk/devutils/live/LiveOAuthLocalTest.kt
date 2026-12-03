package com.sk.devutils.live

import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.oauth.DeviceAuthorization
import com.sk.devutils.util.http.oauth.LoopbackListener
import com.sk.devutils.util.http.oauth.OAuthClientConfig
import com.sk.devutils.util.http.oauth.OAuthException
import com.sk.devutils.util.http.oauth.OAuthFlowRunner
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveOAuthLocalTest {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private val challenges = ConcurrentHashMap<String, Pair<String, String>>()
    private val refreshTokens = ConcurrentHashMap.newKeySet<String>()
    private val grants = CopyOnWriteArrayList<String>()
    private val devicePolls = AtomicInteger()
    private val counter = AtomicInteger()
    private val callbackStatuses = CopyOnWriteArrayList<Int>()
    private val sleeps = CopyOnWriteArrayList<Long>()

    @BeforeTest
    fun start() {
        server.createContext("/authorize") { exchange -> authorize(exchange) }
        server.createContext("/token") { exchange -> token(exchange) }
        server.createContext("/device") { exchange -> device(exchange) }
        server.createContext("/.well-known/openid-configuration") { exchange ->
            exchange.respond(200, """{"authorization_endpoint":"$base/authorize","token_endpoint":"$base/token","device_authorization_endpoint":"$base/device"}""")
        }
        server.start()
    }

    @AfterTest
    fun stop() = server.stop(0)

    private fun HttpExchange.respond(status: Int, body: String, extra: Map<String, String> = emptyMap()) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        responseHeaders.add("Content-Type", "application/json")
        extra.forEach { (name, value) -> responseHeaders.add(name, value) }
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isEmpty()) close() else responseBody.use { it.write(bytes) }
    }

    private fun authenticated(exchange: HttpExchange): Boolean =
        exchange.requestHeaders.getFirst("Authorization") == "Basic " + Base64.getEncoder().encodeToString("$CLIENT_ID:$SECRET".toByteArray())

    private fun authorize(exchange: HttpExchange) {
        val query = LoopbackListener.parse(exchange.requestURI.rawQuery)
        val valid = query["response_type"] == "code" && query["client_id"] == CLIENT_ID &&
            query["code_challenge_method"] == "S256" && query["code_challenge"] != null
        if (!valid) {
            exchange.respond(400, """{"error":"invalid_request"}""")
            return
        }
        val code = "code-${counter.incrementAndGet()}"
        challenges[code] = query.getValue("code_challenge") to query.getValue("redirect_uri")
        val location = "${query.getValue("redirect_uri")}?code=$code&state=${query.getValue("state")}"
        exchange.respond(302, "", mapOf("Location" to location))
    }

    private fun token(exchange: HttpExchange) {
        val form = LoopbackListener.parse(String(exchange.requestBody.readAllBytes(), StandardCharsets.UTF_8))
        if (!authenticated(exchange)) {
            exchange.respond(401, """{"error":"invalid_client"}""")
            return
        }
        val grant = form["grant_type"].orEmpty()
        grants += grant
        when (grant) {
            "authorization_code" -> authorizationCodeGrant(exchange, form)
            "client_credentials" -> exchange.respond(200, tokens(refresh = false))
            "refresh_token" -> if (form["refresh_token"] in refreshTokens) {
                exchange.respond(200, tokens(refresh = false))
            } else {
                exchange.respond(400, """{"error":"invalid_grant","error_description":"unknown refresh token"}""")
            }
            DEVICE_GRANT -> deviceGrant(exchange, form)
            else -> exchange.respond(400, """{"error":"unsupported_grant_type"}""")
        }
    }

    private fun authorizationCodeGrant(exchange: HttpExchange, form: Map<String, String>) {
        val issued = challenges.remove(form["code"])
        val verifier = form["code_verifier"].orEmpty()
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        )
        if (issued == null || issued.first != challenge || issued.second != form["redirect_uri"]) {
            exchange.respond(400, """{"error":"invalid_grant","error_description":"PKCE or redirect mismatch"}""")
            return
        }
        exchange.respond(200, tokens(refresh = true))
    }

    private fun deviceGrant(exchange: HttpExchange, form: Map<String, String>) {
        if (form["device_code"] != DEVICE_CODE) {
            exchange.respond(400, """{"error":"invalid_grant"}""")
            return
        }
        when (devicePolls.incrementAndGet()) {
            1 -> exchange.respond(400, """{"error":"authorization_pending"}""")
            2 -> exchange.respond(400, """{"error":"slow_down"}""")
            else -> exchange.respond(200, tokens(refresh = true))
        }
    }

    private fun device(exchange: HttpExchange) {
        val form = LoopbackListener.parse(String(exchange.requestBody.readAllBytes(), StandardCharsets.UTF_8))
        if (!authenticated(exchange) || form["client_id"] != CLIENT_ID) {
            exchange.respond(401, """{"error":"invalid_client"}""")
            return
        }
        exchange.respond(
            200,
            """{"device_code":"$DEVICE_CODE","user_code":"WDJB-MJHT","verification_uri":"$base/activate",""" +
                """"verification_uri_complete":"$base/activate?user_code=WDJB-MJHT","expires_in":600,"interval":1}"""
        )
    }

    private fun tokens(refresh: Boolean): String {
        val id = counter.incrementAndGet()
        val refreshPart = if (refresh) {
            val token = "refresh-$id"
            refreshTokens += token
            ""","refresh_token":"$token""""
        } else {
            ""
        }
        return """{"access_token":"at-$id","token_type":"Bearer","expires_in":300,"scope":"openid profile"$refreshPart}"""
    }

    private fun runner() = OAuthFlowRunner(
        HttpClientCore(HttpClientSettings(version = HttpClient.Version.HTTP_1_1)),
        hook = HttpSafetyHook.ALLOW,
        sleeper = { duration, _ -> sleeps += duration.seconds }
    )

    private fun config() = OAuthClientConfig(
        tokenUrl = "$base/token",
        authorizationUrl = "$base/authorize",
        deviceAuthorizationUrl = "$base/device",
        clientId = CLIENT_ID,
        clientSecret = SECRET,
        scope = "openid profile"
    )

    @Test
    fun `authorization code with PKCE completes through a real loopback listener and refresh renews the token`() {
        val browser = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
        var redirectUri = ""

        val result = runner().authorizationCode(
            config(),
            { url, redirect ->
                redirectUri = redirect
                thread {
                    val response = browser.send(HttpRequest.newBuilder(URI(url)).build(), HttpResponse.BodyHandlers.ofString())
                    callbackStatuses += response.statusCode()
                }
            },
            Duration.ofSeconds(WAIT_SECONDS)
        )

        assertTrue(result.tokens.accessToken.startsWith("at-"))
        val refresh = result.tokens.refreshToken!!
        assertTrue(redirectUri.startsWith("http://127.0.0.1:"))
        awaitTrue { callbackStatuses.isNotEmpty() }
        assertEquals(listOf(200), callbackStatuses.toList())
        assertEquals(listOf("authorization_code"), grants.toList())
        LiveSupport.report("oauth-local", "authorization code + PKCE through loopback listener $redirectUri: ok")

        val renewed = runner().refresh(config(), refresh)
        assertNotEquals(result.tokens.accessToken, renewed.accessToken)
        assertEquals(refresh, renewed.refreshToken)
        val rejected = assertFailsWith<OAuthException> { runner().refresh(config(), "not-a-token") }
        assertEquals("invalid_grant", rejected.error)
        assertEquals(400, rejected.httpStatus)
        LiveSupport.report("oauth-local", "refresh ok, unknown refresh token rejected: ${rejected.message}")
    }

    @Test
    fun `client credentials sends confidential client authentication and rejects a wrong secret`() {
        val tokens = runner().clientCredentials(config())

        assertTrue(tokens.accessToken.startsWith("at-"))
        assertNull(tokens.refreshToken)
        val failure = assertFailsWith<OAuthException> { runner().clientCredentials(config().copy(clientSecret = "wrong")) }
        assertEquals("invalid_client", failure.error)
        assertEquals(401, failure.httpStatus)
        LiveSupport.report("oauth-local", "client credentials ok, wrong secret rejected: ${failure.message}")
    }

    @Test
    fun `device code grant handles pending, slow down and success against real sockets`() {
        val shown = mutableListOf<DeviceAuthorization>()

        val tokens = runner().deviceCode(config(), { shown += it })

        assertTrue(tokens.accessToken.startsWith("at-"))
        assertTrue(tokens.refreshToken!!.startsWith("refresh-"))
        assertEquals("WDJB-MJHT", shown.single().userCode)
        assertEquals("$base/activate?user_code=WDJB-MJHT", shown.single().browserUri)
        assertEquals(3, devicePolls.get())
        assertEquals(listOf(1L, 1L, 6L), sleeps.toList())
        LiveSupport.report("oauth-local", "device code: pending, slow_down (interval 1 to 6), success; waits ${sleeps.toList()} s")
    }

    @Test
    fun `discovery reads the endpoints of the local authorization server`() {
        val endpoints = runner().discover(base)

        assertEquals("$base/authorize", endpoints.authorizationUrl)
        assertEquals("$base/token", endpoints.tokenUrl)
        assertEquals("$base/device", endpoints.deviceAuthorizationUrl)
    }

    private fun awaitTrue(timeoutMillis: Long = WAIT_SECONDS * MILLIS, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < end) Thread.sleep(POLL_MILLIS)
        assertTrue(condition(), "condition not reached in time")
    }

    private companion object {
        const val CLIENT_ID = "live-client"
        const val SECRET = "live-s3cret"
        const val DEVICE_CODE = "dev-code-1"
        const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
        const val WAIT_SECONDS = 20L
        const val MILLIS = 1000L
        const val POLL_MILLIS = 20L
    }
}
