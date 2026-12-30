package com.sk.devutils.util.http.oauth

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.net.URI
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class GatewayBrowserLoginTest {
    private val origin = URI.create("https://gateway.example")
    private val settings = GatewayBrowserSettings(URI.create("$origin/auth/.well-known/openid-configuration"),
        listOf(origin, URI.create("https://api.example")), "/")
    private val session = OAuthGatewaySession(settings.origins, "_oauth2_proxy_0=test-secret", "/")

    @Test
    fun `issuer and exact configuration URL resolve to the same managed discovery target`() {
        for (issuer in listOf("$origin/auth", "$origin/auth/", "  $origin/auth  ", settings.loginUri.toString())) {
            assertEquals(settings.loginUri, settings.copy(loginUri = OAuthFlowRunner.discoveryUri(issuer)).loginUri)
        }
        assertEquals(URI.create("$origin/.well-known/openid-configuration"), OAuthFlowRunner.discoveryUri("$origin/"))
    }

    @Test
    fun `managed URL must be exact discovery inside explicit HTTPS scope`() {
        for (url in listOf("http://gateway.example/auth/.well-known/openid-configuration",
            "https://other.example/auth/.well-known/openid-configuration",
            "https://gateway.example/token", "${settings.loginUri}?secret=value", "${settings.loginUri}#fragment")) {
            assertFailsWith<IllegalArgumentException> { settings.copy(loginUri = URI.create(url)) }
        }
        assertFailsWith<IllegalArgumentException> { settings.copy(path = "/other") }
    }

    @Test
    fun `valid session and unprotected discovery do not open browser and cached sessions are reused`() {
        var probes = 0
        val manager = GatewaySessionManager(login = { _, _ -> error("Must not open browser") },
            probe = { _, _, _ -> probes++; false })
        assertSame(session, manager.prepare(settings, session, CancellationToken.NEVER))
        assertSame(session, manager.prepare(settings, null, CancellationToken.NEVER))
        assertEquals(null, GatewaySessionManager(login = { _, _ -> error("Must not open browser") },
            probe = { _, _, _ -> probes++; false }).prepare(settings, null, CancellationToken.NEVER))
        assertEquals(3, probes)
    }

    @Test
    fun `login is attempted once and must pass native verification`() {
        var logins = 0
        val seen = mutableListOf<OAuthGatewaySession?>()
        val manager = GatewaySessionManager(login = { _, _ -> logins++; session },
            probe = { _, current, _ -> seen += current; current == null })
        assertSame(session, manager.prepare(settings, null, CancellationToken.NEVER))
        assertEquals(listOf(null, session), seen)
        assertEquals(1, logins)
        val refused = GatewaySessionManager(login = { _, _ -> logins++; session }, probe = { _, _, _ -> true })
        assertEquals("gateway_login_failed", assertFailsWith<OAuthException> {
            refused.prepare(settings, null, CancellationToken.NEVER)
        }.error)
        assertEquals(2, logins)
    }

    @Test
    fun `cancelled login is not verified or returned and expired session is not sent`() {
        var stopped = false
        var probes = 0
        val cancel = object : CancellationToken { override val cancelled get() = stopped }
        val manager = GatewaySessionManager(login = { _, _ -> stopped = true; session },
            probe = { _, current, _ -> probes++; assertEquals(null, current); true })
        val expired = OAuthGatewaySession(settings.origins, "_oauth2_proxy_0=expired", "/", Instant.EPOCH)
        assertEquals("cancelled", assertFailsWith<OAuthException> { manager.prepare(settings, expired, cancel) }.error)
        assertEquals(1, probes)
        assertEquals("cancelled", assertFailsWith<OAuthException> { manager.prepare(settings, null, cancel) }.error)
        assertEquals(1, probes)
    }

    @Test
    fun `browser result permits only gateway cookies and respects paths expiry and redaction`() {
        val result = """{"ok":true,"cookies":[
            {"name":"_oauth2_proxy_0","value":"root-secret","path":"/","secure":true},
            {"name":"_oauth2_proxy_1","value":"auth-secret","path":"/auth","secure":true}]}"""
        val imported = GatewayBrowserLogin.decode(settings, result.toByteArray())
        assertEquals("_oauth2_proxy_0=root-secret; _oauth2_proxy_1=auth-secret", imported.headerFor(settings.loginUri))
        assertEquals("_oauth2_proxy_0=root-secret", imported.headerFor(URI.create("https://api.example/resource")))
        assertEquals("_oauth2_proxy_0=root-secret", imported.headerFor(URI.create("$origin/author")))
        assertFalse(imported.toString().contains("secret"))
        assertFalse(imported.redact(result).contains("root-secret"))
        assertFalse(imported.redact(result).contains("auth-secret"))
        for (invalid in listOf(result.replace("_oauth2_proxy_0", "entra_session"),
            result.replace("\"secure\":true", "\"secure\":false"), result.replace("\"path\":\"/\"", "\"path\":\"/?x\""))) {
            assertFailsWith<IllegalArgumentException> { GatewayBrowserLogin.decode(settings, invalid.toByteArray()) }
        }
        val expired = result.replace("\"ok\":true", "\"ok\":true,\"expiresAt\":0")
        assertEquals("gateway_login_required", assertFailsWith<OAuthException> {
            GatewayBrowserLogin.decode(settings, expired.toByteArray())
        }.error)
        assertTrue(session.appliesTo(settings.loginUri))
        assertFailsWith<IllegalArgumentException> { session.headerFor(URI.create("https://untrusted.example")) }
    }

    @Test
    fun `malformed and unsuccessful helper replies never expose their contents`() {
        for (result in listOf("""{"ok":false,"error":"secret-value"}""", "{secret-value")) {
            val failure = assertFailsWith<OAuthException> { GatewayBrowserLogin.decode(settings, result.toByteArray()) }
            assertEquals("gateway_browser_failed", failure.error)
            assertFalse(failure.message.orEmpty().contains("secret-value"))
        }

        assertEquals("cancelled", assertFailsWith<OAuthException> {
            GatewayBrowserLogin.decode(settings, """{"ok":false,"error":"cancelled"}""".toByteArray())
        }.error)
    }

    @Test
    fun `endpoint browser cookies support App Service names with exact origin path and expiry scope`() {
        val endpoint = URI.create("https://api.example/function")
        val settings = GatewayBrowserSettings(URI.create("https://api.example/check?read=true"),
            listOf(URI.create("https://api.example")), "/", discovery = false, cookieUri = endpoint)
        val result = """{"ok":true,"cookies":[{"name":"AppServiceAuthSession","value":"app-session",
            "path":"/","secure":true},{"name":"AppServiceAuthSession1","value":"app-chunk",
            "path":"/function","secure":true}]}"""
        val session = GatewayBrowserLogin.decode(settings, result.toByteArray())
        assertEquals("AppServiceAuthSession=app-session; AppServiceAuthSession1=app-chunk", session.headerFor(endpoint))
        assertEquals("AppServiceAuthSession=app-session", session.headerFor(settings.loginUri))
        assertFalse(session.appliesTo(URI.create("https://login.microsoftonline.com/")))
        assertFalse(session.appliesTo(URI.create("https://api.example:444/function")))
        assertFailsWith<IllegalArgumentException> { settings.copy(loginUri = URI.create("https://other.example/check")) }
        assertFailsWith<IllegalArgumentException> {
            GatewayBrowserLogin.decode(settings, result.replace("\"secure\":true", "\"secure\":false").toByteArray())
        }
    }
}
