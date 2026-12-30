package com.sk.devutils.util.http.oauth

import com.sk.devutils.live.LiveSupport
import com.sk.devutils.util.http.EnvVariable
import com.sk.devutils.util.http.EnvironmentSet
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.HttpAuth
import com.sk.devutils.util.http.HttpField
import com.sk.devutils.util.http.HttpEnvironment
import com.sk.devutils.util.http.HttpOutcome
import com.sk.devutils.util.http.HttpRequestModel
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.TlsOptions
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

class OAuthGatewaySessionTest {
    @TempDir
    lateinit var directory: Path

    private data class Recorded(val path: String, val cookie: String?, val authorization: String?, val body: String, val method: String)

    private lateinit var server: HttpsServer
    private lateinit var core: HttpClientCore
    private lateinit var tls: TlsOptions
    private val requests = CopyOnWriteArrayList<Recorded>()
    private val logs = CopyOnWriteArrayList<String>()
    private var replyOverride: Pair<Int, String>? = null
    private var contentType = "application/json"
    private var gatewayRedirects = false
    private val base get() = "https://localhost:${server.address.port}"
    private val session get() = OAuthGatewaySession(listOf(URI.create(base)), COOKIES, "/auth")

    @BeforeEach
    fun start() {
        val ca = LiveSupport.newCa(directory, "gateway-ca")
        tls = TlsOptions(trustStore = LiveSupport.trustStoreOf(ca.certificate()!!))
        core = HttpClientCore(HttpClientSettings(
            sslContext = LiveSupport.sslContextTrusting(ca.certificate()!!),
            version = HttpClient.Version.HTTP_1_1
        ))
        server = HttpsServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.httpsConfigurator = HttpsConfigurator(ca.leafContext("localhost"))
        server.createContext("/") { exchange ->
            val cookie = exchange.requestHeaders.getFirst("Cookie")
            val path = exchange.requestURI.path
            requests += Recorded(path, cookie, exchange.requestHeaders.getFirst("Authorization"),
                exchange.requestBody.readAllBytes().toString(Charsets.UTF_8), exchange.requestMethod)
            val standard = when {
                cookie != COOKIES && gatewayRedirects -> 302 to ""
                cookie != COOKIES -> 401 to """{"error":"invalid_client"}"""
                path.endsWith("/.well-known/openid-configuration") ->
                    200 to """{"token_endpoint":"$base/auth/token","introspection_endpoint":"$base/auth/introspect","revocation_endpoint":"$base/auth/revoke","device_authorization_endpoint":"$base/auth/device"}"""
                path == "/auth/device" ->
                    200 to """{"device_code":"test-device","user_code":"1234","verification_uri":"$base/verify","expires_in":600,"interval":1}"""
                path == "/auth/introspect" -> 200 to """{"active":true}"""
                path == "/auth/revoke" -> 200 to "{}"
                else -> 200 to """{"access_token":"test-access","refresh_token":"test-refresh","expires_in":120}"""
            }
            val (status, body) = replyOverride ?: standard
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", contentType)
            exchange.responseHeaders.add("Set-Cookie", "_oauth2_proxy_0=rotated-gateway-secret; Secure; HttpOnly")
            if (status in 300..399) exchange.responseHeaders.add("Location", "$base/auth/login")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @AfterEach
    fun stop() {
        server.stop(0)
    }

    private fun runner() = OAuthFlowRunner(core, hook = HttpSafetyHook.ALLOW, sleeper = { _, _ -> }, trace = logs::add)

    @Test
    fun `endpoint browser login verifies with GET then sends the actual POST exactly once`() {
        gatewayRedirects = true
        var logins = 0
        val settings = GatewayBrowserSettings(URI.create("$base/auth/check"), listOf(URI.create(base)), "/auth",
            discovery = false, cookieUri = URI.create("$base/auth/action"))
        val manager = GatewaySessionManager(core, login = { _, _ -> logins++; session })
        val verified = manager.prepare(settings, null, com.sk.cryptoutils.crypto.spi.CancellationToken.NEVER)
        val client = HttpClientSession()
        val result = client.send(HttpRequestModel(method = "POST", url = "$base/auth/action", tls = tls,
            auth = HttpAuth.BrowserCookie(settings.loginUri.toString()),
            body = com.sk.devutils.util.http.HttpBody.Raw("actual mutation")),
            HttpSafetyHook.ALLOW, gatewaySession = verified)
        assertTrue(result.outcome is HttpOutcome.Success)
        assertEquals(1, logins)
        assertEquals(listOf("GET", "GET", "POST"), requests.map { it.method })
        assertEquals("actual mutation", requests.last().body)
        assertEquals(COOKIES, requests.last().cookie)
        assertEquals("********", result.exchanges.single().requestHeaders.single { it.name.equals("Cookie", true) }.value)
        assertFalse(result.exchanges.single().responseHeaders.any { it.name.equals("Set-Cookie", true) })
        assertTrue(client.history.entries(true).single().request.auth is HttpAuth.BrowserCookie)
    }

    @Test
    fun `cached gateway cookies are reused across prepares and a fresh login happens only after invalidation`() {
        gatewayRedirects = true
        var logins = 0
        val settings = GatewayBrowserSettings(URI.create("$base/auth/check"), listOf(URI.create(base)), "/auth", discovery = false)
        val manager = GatewaySessionManager(core, login = { _, _ -> logins++; session })
        val never = com.sk.cryptoutils.crypto.spi.CancellationToken.NEVER
        val first = manager.prepare(settings, null, never)
        requests.clear()
        val reused = manager.prepare(settings, null, never)
        assertEquals(1, logins)
        assertEquals(first?.headerFor(settings.loginUri), reused?.headerFor(settings.loginUri))
        assertEquals(listOf(COOKIES), requests.map { it.cookie })
        manager.invalidate(URI.create("$base/auth/api"))
        manager.prepare(settings, null, never)
        assertEquals(2, logins)
        val shared = GatewaySessionManager(core, login = { _, _ -> logins++; session }, cache = manager.cache)
        shared.prepare(GatewayBrowserSettings(URI.create("$base/auth/.well-known/openid-configuration"), listOf(URI.create(base)), "/auth"), null, never)
        assertEquals(2, logins)
    }

    @Test
    fun `endpoint probe requires login only for unauthorized responses and redirects into a sign-in flow`() {
        var logins = 0
        val settings = GatewayBrowserSettings(URI.create("$base/auth/page"), listOf(URI.create(base)), "/auth", discovery = false)
        val manager = GatewaySessionManager(core, login = { _, _ -> logins++; session })
        replyOverride = 200 to "<html>Public page</html>"
        contentType = "text/html"
        assertEquals(null, manager.prepare(settings, null, com.sk.cryptoutils.crypto.spi.CancellationToken.NEVER))
        assertEquals(0, logins)
        val api = URI.create("https://api.example/data")
        assertTrue(GatewaySessionManager.loginRedirect(api, "https://login.microsoftonline.com/tenant/oauth2/v2.0/authorize"))
        assertTrue(GatewaySessionManager.loginRedirect(api, "/.auth/login/aad"))
        assertTrue(GatewaySessionManager.loginRedirect(api, null))
        assertFalse(GatewaySessionManager.loginRedirect(api, "/data/"))
    }

    private fun config() = OAuthClientConfig(
        tokenUrl = "$base/auth/token",
        clientId = "test-client",
        clientSecret = "test-secret",
        introspectionUrl = "$base/auth/introspect",
        revocationUrl = "$base/auth/revoke",
        deviceAuthorizationUrl = "$base/auth/device",
        gatewaySession = session
    )

    @Test
    fun `managed login uses only discovery GET checks before sending token POST once`() {
        gatewayRedirects = true
        var logins = 0
        val settings = GatewayBrowserSettings(URI.create("$base/auth/.well-known/openid-configuration"), listOf(URI.create(base)), "/auth")
        val manager = GatewaySessionManager(core = core, login = { _, _ -> logins++; session })
        val imported = manager.prepare(settings, null, com.sk.cryptoutils.crypto.spi.CancellationToken.NEVER)
        assertEquals(1, logins)
        assertEquals(listOf("GET", "GET"), requests.map { it.method })
        assertTrue(requests.all { it.path.endsWith("/.well-known/openid-configuration") && it.authorization == null && it.body.isEmpty() })
        assertEquals(null, requests.first().cookie)
        assertEquals(COOKIES, requests.last().cookie)
        assertEquals("test-access", runner().clientCredentials(config().copy(gatewaySession = imported)).accessToken)
        assertEquals(listOf("GET", "GET", "POST"), requests.map { it.method })
        manager.prepare(settings, imported, com.sk.cryptoutils.crypto.spi.CancellationToken.NEVER)
        assertEquals(1, logins)
    }

    @Test
    fun `gateway cookies accompany discovery and every backchannel operation independently of client authentication`() {
        val flow = runner()
        val config = config()
        assertEquals(config.tokenUrl, flow.discover("$base/auth", session).tokenUrl)
        val tokens = flow.clientCredentials(config)
        assertEquals("test-access", tokens.accessToken)
        assertEquals("test-access", flow.refresh(config, "test-refresh").accessToken)
        assertEquals("""{"active":true}""", flow.introspect(config, tokens.accessToken))
        flow.revoke(config, tokens.accessToken)
        assertEquals("test-access", flow.deviceCode(config, {}).accessToken)
        assertEquals(7, requests.size)
        assertTrue(requests.all { it.cookie == COOKIES })
        assertEquals(null, requests.first().authorization)
        assertTrue(requests.drop(1).all { it.authorization?.startsWith("Basic ") == true })
        assertTrue(requests.any { it.body.contains("grant_type=refresh_token") })
        assertTrue(requests.any { it.path == "/auth/device" })
        assertTrue(requests.any { it.body.contains("device_code=test-device") })
        assertFalse(logs.joinToString().contains("chunk-one-secret"))
        assertFalse(logs.joinToString().contains("chunk-two-secret"))
        assertFalse(logs.joinToString().contains("rotated-gateway-secret"))
        assertFalse(config.toString().contains("chunk-one-secret"))
        assertFalse(session.toString().contains("chunk-one-secret"))
        assertFalse(tokens.toJson().contains("gateway"))
    }

    @Test
    fun `gateway cookies are not sent to another host port or path`() {
        val flow = runner()
        val config = config()
        for (differentOrigin in listOf(URI.create("https://localhost"), URI.create(base.replace("localhost", "127.0.0.1")))) {
            val other = config.copy(gatewaySession = OAuthGatewaySession(listOf(differentOrigin), COOKIES, "/auth"))
            assertEquals("invalid_client", assertThrows<OAuthException> { flow.clientCredentials(other) }.error)
        }
        for (path in listOf("/authentication/token", "/other/token")) {
            assertEquals("invalid_client", assertThrows<OAuthException> {
                flow.clientCredentials(config.copy(tokenUrl = "$base$path"))
            }.error)
        }
        assertTrue(requests.all { it.cookie == null })

        val scoped = OAuthGatewaySession(listOf(URI.create("https://gateway.example"), URI.create("https://api.example")), COOKIES, "/auth")
        assertTrue(scoped.appliesTo(URI.create("https://GATEWAY.example:443/auth")))
        assertTrue(scoped.appliesTo(URI.create("https://gateway.example/auth/token")))
        assertFalse(scoped.appliesTo(URI.create("http://gateway.example/auth/token")))
        assertFalse(scoped.appliesTo(URI.create("https://gateway.example:444/auth/token")))
        assertFalse(scoped.appliesTo(URI.create("https://gateway.example/authentication")))
        assertTrue(scoped.appliesTo(URI.create("https://api.example/auth/resource")))
        assertFalse(scoped.appliesTo(URI.create("https://sub.api.example/auth/resource")))
        assertFalse(scoped.appliesTo(URI.create("https://api.example.attacker.test/auth/resource")))
    }

    @Test
    fun `the same transient cookies authenticate the IdP and a separately allowlisted API without entering history exports or the cookie jar`() {
        val api = HttpsServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        api.httpsConfigurator = HttpsConfigurator(server.httpsConfigurator.sslContext)
        val apiRequests = CopyOnWriteArrayList<Recorded>()
        api.createContext("/api") { exchange ->
            apiRequests += Recorded(exchange.requestURI.path, exchange.requestHeaders.getFirst("Cookie"),
                exchange.requestHeaders.getFirst("Authorization"), "", exchange.requestMethod)
            val body = "{}".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.responseHeaders.add("Set-Cookie", "_oauth2_proxy_0=api-rotated-secret; Secure; Path=/")
            exchange.responseHeaders.add("Set-Cookie", "application=preserved; Secure; Path=/")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        api.start()
        try {
            val apiOrigin = "https://localhost:${api.address.port}"
            val shared = OAuthGatewaySession(listOf(URI.create(base), URI.create(apiOrigin)), COOKIES)
            val tokens = runner().clientCredentials(config().copy(gatewaySession = shared))
            val client = HttpClientSession()
            val model = HttpRequestModel(
                url = "{{api}}/api",
                auth = HttpAuth.Bearer(tokens.accessToken),
                headers = listOf(HttpField("Cookie", "manual=preserved; _oauth2_proxy_0=stale-value")),
                tls = tls
            )
            client.environments = EnvironmentSet(environments = listOf(
                HttpEnvironment(name = "test", variables = listOf(
                    EnvVariable("api", apiOrigin)
                ))
            ), activeName = "test")
            val sent = client.send(model, HttpSafetyHook.ALLOW, gatewaySession = shared)
            assertEquals(200, (sent.outcome as HttpOutcome.Success).result.status)
            assertEquals(COOKIES, requests.single().cookie)
            val received = apiRequests.single()
            assertEquals("Bearer test-access", received.authorization)
            assertTrue(received.cookie.orEmpty().contains(COOKIES))
            assertTrue(received.cookie.orEmpty().contains("manual=preserved"))
            assertFalse(received.cookie.orEmpty().contains("stale-value"))
            assertEquals(model, client.history.entries(includeSecrets = true).single().request)
            assertFalse(client.exportHar(sent.exchanges.map { it.id }, true).contains("chunk-one-secret"))
            assertFalse(client.exportHar(sent.exchanges.map { it.id }, true).contains("api-rotated-secret"))
            assertFalse(client.cookieJar().headerFor(URI.create("$apiOrigin/api")).orEmpty().contains("_oauth2_proxy"))
            assertTrue(client.cookieJar().headerFor(URI.create("$apiOrigin/api")).orEmpty().contains("application=preserved"))

            client.send(model, HttpSafetyHook.ALLOW)
            assertFalse(apiRequests.last().cookie.orEmpty().contains("chunk-one-secret"))
            val unlistedClient = HttpClientSession().apply { environments = client.environments }
            unlistedClient.send(model, HttpSafetyHook.ALLOW, gatewaySession = session)
            assertFalse(apiRequests.last().cookie.orEmpty().contains("chunk-one-secret"))
        } finally {
            api.stop(0)
        }
    }

    @Test
    fun `HTTP Client gateway redirects and HTML stop without following or retrying the request`() {
        val client = HttpClientSession()
        val model = HttpRequestModel(url = "$base/auth/api", auth = HttpAuth.Bearer("api-token"), tls = tls)
        for ((status, body) in listOf(307 to "{}", 401 to "<html>Sign in</html>")) {
            requests.clear()
            replyOverride = status to body
            val sent = client.send(model, HttpSafetyHook.ALLOW, gatewaySession = session)
            val failure = (sent.outcome as HttpOutcome.Failure).failure
            assertTrue(failure.message.contains("gateway_login_required"))
            assertEquals(1, requests.size)
            assertEquals(COOKIES, requests.single().cookie)
        }
        replyOverride = 200 to "<html>Authenticated HTML response</html>"
        val success = client.send(model, HttpSafetyHook.ALLOW, gatewaySession = session).outcome as HttpOutcome.Success
        assertEquals(200, success.result.status)
        assertTrue(success.result.bodyText().contains("Authenticated HTML response"))
    }

    @Test
    fun `gateway redirects are stopped before cookies or OAuth bodies reach the login target`() {
        val flow = runner()
        for (status in listOf(301, 302, 303, 307, 308)) {
            requests.clear()
            replyOverride = status to "{}"
            val failure = assertThrows<OAuthException> { flow.clientCredentials(config()) }
            assertEquals("gateway_login_required", failure.error)
            assertEquals(status, failure.httpStatus)
            assertEquals(listOf("/auth/token"), requests.map { it.path })
        }
        requests.clear()
        assertEquals("gateway_login_required", assertThrows<OAuthException> {
            flow.discover("$base/auth", session)
        }.error)
        assertEquals(1, requests.size)
    }

    @Test
    fun `HTML gateway login responses are reported but JSON OAuth errors remain distinguishable and redacted`() {
        val flow = runner()
        for ((status, type) in listOf(200 to "text/html", 403 to "application/xhtml+xml", 401 to "text/plain")) {
            replyOverride = status to "<!DOCTYPE html><html>Sign in</html>"
            contentType = type
            val failure = assertThrows<OAuthException> { flow.introspect(config(), "test-access") }
            assertEquals("gateway_login_required", failure.error)
            assertEquals(status, failure.httpStatus)
        }
        replyOverride = 401 to """{"error":"invalid_client","error_description":"Echo chunk-one-secret and chunk-two-secret"}"""
        contentType = "application/json"
        val failure = assertThrows<OAuthException> { flow.clientCredentials(config()) }
        assertEquals("invalid_client", failure.error)
        assertEquals(401, failure.httpStatus)
        assertFalse(failure.message!!.contains("chunk-one-secret"))
        assertFalse(failure.message!!.contains("chunk-two-secret"))
        assertFalse(logs.joinToString().contains("chunk-one-secret"))
        assertFalse(logs.joinToString().contains("chunk-two-secret"))
    }

    @Test
    fun `invalid session configuration and competing token cookies fail without sending a request or revealing values`() {
        for (origin in listOf("http://gateway.example", "https://user:pass@gateway.example",
            "https://gateway.example/auth", "https://gateway.example?query", "https://gateway.example#fragment")) {
            assertThrows<IllegalArgumentException> { OAuthGatewaySession(listOf(URI.create(base), URI.create(origin)), COOKIES) }
        }
        for (cookie in listOf("", "Cookie: $COOKIES", "session=chunk-one-secret\r\nX-Injected: yes", "session=has space")) {
            val failure = assertThrows<IllegalArgumentException> { OAuthGatewaySession(listOf(URI.create(base)), cookie) }
            assertFalse(failure.message!!.contains("chunk-one-secret"))
        }
        assertThrows<IllegalArgumentException> { OAuthGatewaySession(emptyList(), COOKIES) }
        assertThrows<IllegalArgumentException> { OAuthGatewaySession(listOf(URI.create(base)), COOKIES, "auth") }
        val failure = assertThrows<OAuthException> {
            runner().clientCredentials(config().copy(tokenHeaders = mapOf("cookie" to "competing=secret")))
        }
        assertEquals("conflicting_gateway_cookie", failure.error)
        assertTrue(requests.isEmpty())
    }

    private companion object {
        const val COOKIES = "_oauth2_proxy_0=chunk-one-secret; _oauth2_proxy_1=chunk-two-secret"
    }
}
