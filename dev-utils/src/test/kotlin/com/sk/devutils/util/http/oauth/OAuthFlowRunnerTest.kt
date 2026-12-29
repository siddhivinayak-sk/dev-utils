package com.sk.devutils.util.http.oauth

import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.HttpField
import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class OAuthFlowRunnerTest {

    private lateinit var server: HttpServer
    private val requests = CopyOnWriteArrayList<Pair<String?, String>>()
    private val requestQueries = CopyOnWriteArrayList<String>()
    private val customHeaders = CopyOnWriteArrayList<String>()
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private val now = Instant.parse("2030-01-01T00:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/token") { ex ->
            val body = String(ex.requestBody.readAllBytes())
            requests += ex.requestHeaders.getFirst("Authorization") to body
            requestQueries += ex.requestURI.rawQuery.orEmpty()
            customHeaders += ex.requestHeaders.getFirst("X-Tenant").orEmpty()
            val (status, json) = if (body.contains("grant_type=bad")) {
                400 to """{"error":"invalid_grant","error_description":"nope"}"""
            } else {
                200 to """{"access_token":"${jwt("""{"sub":"u","nonce":"n1"}""")}","token_type":"Bearer","expires_in":120,"refresh_token":"r1","scope":"a b","custom":"extra-value"}"""
            }
            val bytes = json.toByteArray()
            ex.responseHeaders.add("Set-Cookie", "session=secret-cookie; HttpOnly")
            ex.responseHeaders.add("Set-Cookie", "other=second; Secure")
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @AfterEach
    fun stop() {
        server.stop(0)
    }

    private fun runner() = OAuthFlowRunner(
        HttpClientCore(HttpClientSettings().copy(version = HttpClient.Version.HTTP_1_1)),
        clock,
        HttpSafetyHook.ALLOW
    )

    private fun config(auth: OAuthClientAuth = OAuthClientAuth.CLIENT_SECRET_BASIC) = OAuthClientConfig(
        tokenUrl = "$base/token",
        clientId = "cid",
        clientSecret = "sec",
        clientAuth = auth,
        scope = "a b",
        authorizationUrl = "$base/authorize"
    )

    private fun jwt(claims: String): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        return enc.encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray()) + "." +
            enc.encodeToString(claims.toByteArray()) + "." + enc.encodeToString("sig".toByteArray())
    }

    @Test
    fun `authorization without PKCE uses a hostname callback and logs exchanges`() {
        val logs = mutableListOf<String>()
        val flow = OAuthFlowRunner(HttpClientCore(), clock, HttpSafetyHook.ALLOW, trace = logs::add)
        val result = flow.authorizationCode(config().copy(redirectHost = "localhost"), { url, redirect ->
            assertFalse(url.contains("code_challenge"))
            assertEquals("localhost", URI.create(redirect).host)
            val state = LoopbackListener.parse(URI.create(url).rawQuery).getValue("state")
            (URI.create("$redirect?code=code-without-pkce&state=$state").toURL().openConnection() as HttpURLConnection).let {
                assertEquals(200, it.responseCode)
                it.disconnect()
            }
        }, pkce = false)
        assertTrue(result.tokens.accessToken.isNotEmpty())
        assertFalse(requests.single().second.contains("code_verifier"))
        assertTrue(requests.single().second.contains("redirect_uri=http%3A%2F%2Flocalhost"))
        assertTrue(logs.any { it.startsWith("BROWSER GET") })
        assertTrue(logs.any { it.startsWith("CALLBACK GET") })
        assertTrue(logs.any { it.contains("grant_type=authorization_code") })
        assertTrue(logs.any { it.contains("HTTP 200") && it.contains("set-cookie:") && it.contains("extra-value") })
    }

    @Test
    fun `closing the listener cancels a waiting flow and allows the port to be reused`() {
        val listener = LoopbackListener()
        val port = URI.create(listener.redirectUri).port
        val result = java.util.concurrent.CompletableFuture.supplyAsync {
            assertThrows<OAuthException> { listener.await() }
        }
        listener.close()
        assertEquals("cancelled", result.get(3, java.util.concurrent.TimeUnit.SECONDS).error)
        LoopbackListener(port).use { assertEquals(port, URI.create(it.redirectUri).port) }
    }

    @Test
    fun `S256 challenge matches the RFC 7636 vector and verifier is within bounds`() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            PkceGenerator.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")
        )
        val verifier = PkceGenerator.verifier()
        assertTrue(verifier.length in 43..128)
        assertTrue(verifier.all { it.isLetterOrDigit() || it in "-._~" })
    }

    @Test
    fun `client credentials sends basic auth and computes expiry`() {
        val tokens = runner().clientCredentials(config())
        assertEquals(now.plusSeconds(120), tokens.expiresAt)
        val (auth, body) = requests.single()
        assertTrue(auth!!.startsWith("Basic "))
        assertTrue(body.contains("grant_type=client_credentials"))
        assertFalse(body.contains("client_secret"))
        val view = TokenInspector(clock).inspect(tokens)
        assertEquals(Duration.ofSeconds(120), view.remaining)
        assertTrue(view.tokens.first().decodable)
        assertEquals("********", view.tokens.first().display)
    }

    @Test
    fun `token response retains custom fields and all cookies without persisting them`() {
        val tokens = runner().clientCredentials(config())
        assertTrue(tokens.rawResponse!!.contains("extra-value"))
        assertEquals(listOf("session=secret-cookie; HttpOnly", "other=second; Secure").toSet(), tokens.responseCookies.toSet())
        assertFalse(tokens.toString().contains("secret-cookie"))
        assertFalse(tokens.toJson().contains("secret-cookie"))
        assertFalse(tokens.toJson().contains("extra-value"))
    }

    @Test
    fun `token exchange sends subject actor and optional fields`() {
        val exchange = OAuthTokenExchange(
            subjectToken = "subject + token",
            subjectTokenType = "urn:ietf:params:oauth:token-type:access_token",
            actorToken = "actor",
            actorTokenType = "urn:ietf:params:oauth:token-type:jwt",
            requestedTokenType = "urn:ietf:params:oauth:token-type:jwt"
        )
        val result = runner().tokenExchange(config().copy(audience = "api", resource = "https://example.test/"), exchange)
        assertTrue(result.accessToken.isNotEmpty())
        val form = requests.single().second.split('&').associate {
            val pair = it.split('=', limit = 2)
            java.net.URLDecoder.decode(pair[0], Charsets.UTF_8) to java.net.URLDecoder.decode(pair[1], Charsets.UTF_8)
        }
        assertEquals("urn:ietf:params:oauth:grant-type:token-exchange", form["grant_type"])
        assertEquals(exchange.subjectToken, form["subject_token"])
        assertEquals(exchange.subjectTokenType, form["subject_token_type"])
        assertEquals(exchange.actorToken, form["actor_token"])
        assertEquals(exchange.actorTokenType, form["actor_token_type"])
        assertEquals(exchange.requestedTokenType, form["requested_token_type"])
        assertEquals("api", form["audience"])
        assertEquals("https://example.test/", form["resource"])
        assertEquals("a b", form["scope"])
    }

    @Test
    fun `token exchange rejects an incomplete actor before sending a request`() {
        val failure = assertThrows<OAuthException> {
            runner().tokenExchange(config(), OAuthTokenExchange("subject", "type", actorToken = "actor"))
        }
        assertEquals("invalid_actor_token", failure.error)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `token requests include custom query headers and body fields`() {
            val config = config().copy(
                tokenUrl = "$base/token?existing=ok",
                tokenQuery = listOf(HttpField("tenant", "a b"), HttpField("tenant", "second"), HttpField("ignored", "x", false)),
                tokenHeaders = mapOf("X-Tenant" to "team"),
                tokenParams = mapOf("custom" to "value")
            )
            runner().clientCredentials(config)
            assertEquals("existing=ok&tenant=a+b&tenant=second", requestQueries.single())
            assertEquals("team", customHeaders.single())
            assertTrue(requests.single().second.contains("custom=value"))
    }

    @Test
    fun `authorization extras cannot replace state and token headers cannot replace authentication`() {
            val authFailure = assertThrows<OAuthException> {
                runner().authorizationCode(config().copy(authorizationParams = mapOf("state" to "unsafe")), { _, _ -> })
            }
            assertEquals("reserved_authorization_parameter", authFailure.error)
            val headerFailure = assertThrows<OAuthException> {
                runner().clientCredentials(config().copy(tokenHeaders = mapOf("authorization" to "unsafe")))
            }
            assertEquals("reserved_token_header", headerFailure.error)
            assertTrue(requests.isEmpty())
    }

    @Test
    fun `discovery accepts a supplied metadata document`() {
            val endpoints = runner().discoveryDocument("""{"authorization_endpoint":"https://id.test/auth","token_endpoint":"https://id.test/token"}""")
            assertEquals("https://id.test/auth", endpoints.authorizationUrl)
            assertEquals("https://id.test/token", endpoints.tokenUrl)
            assertEquals("discovery_invalid", assertThrows<OAuthException> { runner().discoveryDocument("[]") }.error)
    }

    @Test
    fun `token endpoint error is reported without secrets`() {
        val failure = assertThrows<OAuthException> {
            runner().clientCredentials(config(OAuthClientAuth.CLIENT_SECRET_POST).copy(tokenParams = mapOf("grant_type" to "bad")))
        }
        assertEquals(400, failure.httpStatus)
        assertEquals("invalid_grant", failure.error)
        assertFalse(failure.message!!.contains("sec"))
    }

    @Test
    fun `authorization code flow rejects state mismatch and accepts the matching callback`() {
        fun callback(url: String, redirect: String, wrongState: Boolean) = thread {
            val state = Regex("state=([^&]+)").find(url)!!.groupValues[1]
            val sent = if (wrongState) "other" else state
            val conn = URI.create("$redirect?code=abc&state=$sent").toURL().openConnection() as HttpURLConnection
            conn.responseCode
        }

        val mismatch = assertThrows<OAuthException> {
            runner().authorizationCode(config(), { url, redirect -> callback(url, redirect, true) })
        }
        assertEquals("state_mismatch", mismatch.error)
        assertTrue(requests.isEmpty())

        var verifierChallenge: String? = null
        val result = runner().authorizationCode(config(), { url, redirect ->
            verifierChallenge = Regex("code_challenge=([^&]+)").find(url)!!.groupValues[1]
            assertTrue(url.contains("code_challenge_method=S256"))
            assertTrue(redirect.startsWith("http://127.0.0.1:"))
            callback(url, redirect, false)
        })
        val body = requests.single().second
        val sentVerifier = java.net.URLDecoder.decode(Regex("code_verifier=([^&]+)").find(body)!!.groupValues[1], Charsets.UTF_8)
        assertEquals(verifierChallenge, PkceGenerator.challenge(sentVerifier))
        assertNull(result.nonceCheck)
    }

    @Test
    fun `authorization code uses a previously reserved callback listener`() {
        val listener = LoopbackListener()
        val redirect = listener.redirectUri
        val probeStatus = java.util.concurrent.atomic.AtomicInteger()
        runner().authorizationCode(config(), { url, actual ->
            assertEquals(redirect, actual)
            val state = Regex("state=([^&]+)").find(url)!!.groupValues[1]
            thread {
                probeStatus.set((URI.create(actual).toURL().openConnection() as HttpURLConnection).responseCode)
                (URI.create("$actual?code=abc&state=$state").toURL().openConnection() as HttpURLConnection).responseCode
            }
        }, listener = listener)
        assertEquals(400, probeStatus.get())
        assertTrue(requests.single().second.contains(java.net.URLEncoder.encode(redirect, Charsets.UTF_8)))
    }

    @Test
    fun `callback error sends no token request and listener times out`() {
        val failure = assertThrows<OAuthException> {
            runner().authorizationCode(config(), { _, redirect ->
                thread { (URI.create("$redirect?error=access_denied&error_description=no").toURL().openConnection() as HttpURLConnection).responseCode }
            })
        }
        assertEquals("access_denied", failure.error)
        assertTrue(requests.isEmpty())
        val timeout = assertThrows<OAuthException> {
            runner().authorizationCode(config(), { _, _ -> }, Duration.ofMillis(200))
        }
        assertEquals("timeout", timeout.error)
    }

    @Test
    fun `implicit redirect checks state and token store refreshes near expiry`() {
        val ok = runner().implicitFromRedirect("http://x/cb#access_token=t&expires_in=30&state=s1", "s1")
        assertEquals("t", ok.tokens.accessToken)
        assertEquals("state_mismatch", assertThrows<OAuthException> {
            runner().implicitFromRedirect("http://x/cb#access_token=t&state=zz", "s1")
        }.error)

        val store = OAuthTokenStore(clock)
        store.put("k", ok.tokens)
        val renewed = store.current("k", autoRefresh = true) { it.copy(accessToken = "new") }
        assertEquals("new", renewed!!.accessToken)
        assertNotNull(store.get("k"))
        assertEquals("Authorization" to "Bearer new", OAuthTokenStore.authorizationHeader(renewed))
    }

    @Test
    fun `nonce check compares the id token claim`() {
        val inspector = TokenInspector(clock)
        assertEquals(NonceCheck.MATCH, inspector.checkNonce(jwt("""{"nonce":"n1"}"""), "n1"))
        assertEquals(NonceCheck.MISMATCH, inspector.checkNonce(jwt("""{"nonce":"n2"}"""), "n1"))
        assertEquals(NonceCheck.MISSING, inspector.checkNonce(jwt("""{"sub":"x"}"""), "n1"))
        assertEquals(NonceCheck.MISSING, inspector.checkNonce(null, "n1"))
    }
}
