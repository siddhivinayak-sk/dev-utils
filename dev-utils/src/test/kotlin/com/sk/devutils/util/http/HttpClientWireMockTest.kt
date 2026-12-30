package com.sk.devutils.util.http

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.http.oauth.GatewayBrowserSettings
import com.sk.devutils.util.http.oauth.GatewaySessionManager
import com.sk.devutils.util.http.oauth.OAuthClientConfig
import com.sk.devutils.util.http.oauth.OAuthFlowRunner
import com.sk.devutils.util.http.oauth.OAuthGatewaySession
import com.sk.devutils.util.http.stream.SseConfig
import com.sk.devutils.util.http.stream.SseSession
import com.sk.devutils.util.http.stream.StreamKind
import com.sk.devutils.util.http.stream.StreamLogFilter
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class HttpClientWireMockTest {
    private val http = System.getProperty("devutils.wiremockUrl").orEmpty()
    private val https = System.getProperty("devutils.wiremockHttpsUrl").orEmpty()
    private val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(TrustAll), null) }
    private val core = HttpClientCore(HttpClientSettings(sslContext = ssl, version = HttpClient.Version.HTTP_1_1))
    private val never = CancellationToken.NEVER

    @BeforeEach
    fun requireWireMock() = assumeTrue(http.isNotEmpty() && https.isNotEmpty())

    @Test
    fun `REST calls and every redirect hop are captured in request traffic`() {
        val session = HttpClientSession()
        val created = session.send(HttpRequestModel(method = "POST", url = "$http/devutils/api/items",
            headers = listOf(HttpField("Content-Type", "application/json")), body = HttpBody.Raw("""{"name":"third"}""", "application/json")),
            HttpSafetyHook.ALLOW).outcome as HttpOutcome.Success
        assertEquals(201, created.result.status)
        assertTrue(created.result.bodyText().contains(""""received":{"name":"third"}"""))
        val redirected = session.send(HttpRequestModel(url = "$http/devutils/redirect/start"), HttpSafetyHook.ALLOW)
        assertEquals(200, (redirected.outcome as HttpOutcome.Success).result.status)
        assertEquals(listOf("/devutils/redirect/start", "/devutils/redirect/middle", "/devutils/api/items"),
            redirected.exchanges.map { URI.create(it.url).path })
    }

    @Test
    fun `gateway protected IdP logs in once then discovery token introspection revocation and API calls reuse the cached cookie`() {
        var logins = 0
        val manager = GatewaySessionManager(core, login = { settings, _ ->
            logins++
            OAuthGatewaySession(settings.origins, browserLogin("/devutils/gateway/oauth2/callback", "/devutils/idp/.well-known/openid-configuration"),
                settings.path)
        })
        val settings = GatewayBrowserSettings(URI.create("$https/devutils/idp/.well-known/openid-configuration"), listOf(URI.create(https)), "/devutils")
        val gateway = manager.prepare(settings, null, never)!!
        assertEquals(gateway.headerFor(settings.loginUri), manager.prepare(settings, null, never)!!.headerFor(settings.loginUri))
        assertEquals(1, logins)
        val flow = OAuthFlowRunner(core, hook = HttpSafetyHook.ALLOW)
        val endpoints = flow.discover("$https/devutils/idp", gateway)
        val config = OAuthClientConfig(tokenUrl = endpoints.tokenUrl!!, clientId = "dev-utils", clientSecret = "secret",
            introspectionUrl = endpoints.introspectionUrl, revocationUrl = endpoints.revocationUrl, gatewaySession = gateway)
        val tokens = flow.clientCredentials(config)
        assertEquals("wm-access-token", tokens.accessToken)
        assertEquals("wm-refreshed-token", flow.refresh(config, tokens.refreshToken!!).accessToken)
        assertTrue(flow.introspect(config, tokens.accessToken).contains("\"active\":true"))
        flow.revoke(config, tokens.accessToken)
        val api = HttpClientSession().send(HttpRequestModel(url = "$https/devutils/idp/api/profile", auth = HttpAuth.Bearer(tokens.accessToken),
            tls = TlsOptions(trustAll = true)), HttpSafetyHook.ALLOW, gatewaySession = gateway).outcome as HttpOutcome.Success
        assertTrue(api.result.bodyText().contains("gateway-user"))
    }

    @Test
    fun `browser cookie endpoint signs in once and later requests reuse the cached session`() {
        var logins = 0
        val target = URI.create("$https/devutils/function/api/data")
        val manager = GatewaySessionManager(core, login = { settings, _ ->
            logins++
            OAuthGatewaySession(settings.origins, browserLogin("/devutils/.auth/login/aad/callback", target.path), settings.path)
        })
        val settings = GatewayBrowserSettings(target, listOf(URI.create(https)), "/", discovery = false, cookieUri = target)
        val session = HttpClientSession(gatewaySessions = manager)
        val model = HttpRequestModel(url = target.toString(), auth = HttpAuth.BrowserCookie(""), tls = TlsOptions(trustAll = true))
        repeat(2) {
            val cookie = manager.prepare(settings, null, never)
            val sent = session.send(model, HttpSafetyHook.ALLOW, gatewaySession = cookie).outcome as HttpOutcome.Success
            assertEquals(200, sent.result.status)
            assertTrue(sent.result.bodyText().contains("\"authenticated\":true"))
        }
        assertEquals(1, logins)
        val stale = OAuthGatewaySession(listOf(URI.create(https)), "AppServiceAuthSession=expired", "/")
        val failure = session.send(model, HttpSafetyHook.ALLOW, gatewaySession = stale).outcome as HttpOutcome.Failure
        assertTrue(failure.failure.message.contains("gateway_login_required"))
    }

    @Test
    fun `server sent events stream is parsed`() {
        SseSession(core, SseConfig(URI.create("$http/devutils/sse")), HttpSafetyHook.ALLOW).use { sse ->
            sse.start()
            assertTrue(sse.awaitDone(5000))
            assertEquals(listOf("hello", "world"), sse.log.filter(StreamLogFilter(kinds = setOf(StreamKind.EVENT))).map { it.text() })
        }
    }

    private fun browserLogin(callback: String, returnPath: String): String {
        val client = HttpClient.newBuilder().sslContext(ssl).followRedirects(HttpClient.Redirect.NEVER).build()
        val response = client.send(HttpRequest.newBuilder(URI.create("$https$callback"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("rd=$returnPath")).build(), HttpResponse.BodyHandlers.discarding())
        assertEquals(returnPath, response.headers().firstValue("Location").orElseThrow())
        return response.headers().firstValue("Set-Cookie").orElseThrow().substringBefore(';')
    }

    private object TrustAll : X509ExtendedTrustManager() {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) = Unit
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
