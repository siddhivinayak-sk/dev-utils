package com.sk.devutils.util.http.oauth

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.http.CoreRequest
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.HttpModelJson
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.ResponseEvaluator
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class GatewayBrowserSettings(val loginUri: URI, val origins: List<URI>, val path: String,
    val discovery: Boolean = true, val cookieUri: URI = loginUri) {
    init {
        OAuthGatewaySession.validateScope(origins, path)
        require(loginUri.scheme.equals("https", true) && !loginUri.host.isNullOrBlank() &&
            loginUri.rawUserInfo == null && loginUri.rawFragment == null &&
            (!discovery || loginUri.rawQuery == null && loginUri.rawPath.endsWith("/.well-known/openid-configuration"))) {
            if (discovery) "Managed gateway login requires an HTTPS issuer or OpenID configuration URL without credentials, query or fragment."
            else "Browser cookie authentication requires an HTTPS login/check URL without credentials or fragment."
        }
        require(OAuthGatewaySession(origins, "_oauth2_proxy=", path).appliesTo(loginUri)) {
            "The managed login URL must match a configured gateway origin and path."
        }
        require(OAuthGatewaySession(origins, "_oauth2_proxy=", path).appliesTo(cookieUri)) {
            "The cookie target must match a configured HTTPS origin and path."
        }
    }
}

class GatewayCookieCache {
    private val sessions = ConcurrentHashMap<String, OAuthGatewaySession>()

    fun find(uri: URI): OAuthGatewaySession? = sessions[key(uri)]?.takeUnless { it.isExpired() }

    fun store(session: OAuthGatewaySession) = session.origins.forEach { sessions[key(it)] = session }

    fun evict(uri: URI) {
        sessions.remove(key(uri))?.origins?.forEach { origin -> sessions.remove(key(origin)) }
    }

    fun clear() = sessions.clear()

    private fun key(uri: URI): String =
        "${uri.scheme.lowercase()}://${uri.host.orEmpty().lowercase()}:${if (uri.port == -1) 443 else uri.port}"
}

class GatewaySessionManager(
    core: HttpClientCore = HttpClientCore(HttpClientSettings(requestTimeout = Duration.ofSeconds(25),
        totalTimeout = Duration.ofSeconds(25))),
    private val login: (GatewayBrowserSettings, CancellationToken) -> OAuthGatewaySession = GatewayBrowserLogin::authenticate,
    private val probe: (GatewayBrowserSettings, OAuthGatewaySession?, CancellationToken) -> Boolean =
        { settings, session, cancel -> needsLogin(core, settings, session, cancel) },
    val cache: GatewayCookieCache = GatewayCookieCache()
) {
    fun prepare(settings: GatewayBrowserSettings, current: OAuthGatewaySession?, cancel: CancellationToken): OAuthGatewaySession? {
        checkCancelled(cancel)
        val candidate = (cache.find(settings.loginUri) ?: current?.takeUnless { it.isExpired() })
            ?.scopedTo(settings.origins, settings.path)?.takeIf { it.hasMatchingCookies(settings.loginUri) }
        if (!probe(settings, candidate, cancel)) {
            checkCancelled(cancel)
            candidate?.let(cache::store)
            return candidate
        }
        if (candidate != null) cache.evict(settings.loginUri)
        val imported = login(settings, cancel)
        checkCancelled(cancel)
        if (probe(settings, imported, cancel)) {
            throw OAuthException(null, "gateway_login_failed", "The imported gateway session did not pass native HTTP verification.")
        }
        checkCancelled(cancel)
        cache.store(imported)
        return imported
    }

    fun invalidate(uri: URI) = cache.evict(uri)

    companion object {
        internal val LOGIN_PATH = Regex("(?i)(log-?in|sign-?in|sign_in|oauth2|authorize|/\\.auth/|callback|saml|sso)")

        internal fun loginRedirect(source: URI, location: String?): Boolean {
            val target = location?.let { runCatching { source.resolve(it) }.getOrNull() } ?: return true
            val sameOrigin = target.host.equals(source.host, true) &&
                (if (target.port == -1) 443 else target.port) == (if (source.port == -1) 443 else source.port)
            return !sameOrigin || LOGIN_PATH.containsMatchIn(target.rawPath.orEmpty())
        }

        private fun needsLogin(core: HttpClientCore, settings: GatewayBrowserSettings, session: OAuthGatewaySession?,
            cancel: CancellationToken): Boolean {
            checkCancelled(cancel)
            val headers = linkedMapOf("Accept" to "application/json")
            session?.let { headers["Cookie"] = it.headerFor(settings.loginUri) }
            if (!settings.discovery) {
                val response = core.open(CoreRequest(settings.loginUri, "GET", headers,
                    hasCredentials = session != null, followRedirects = false), HttpSafetyHook.ALLOW)
                response.body().close()
                checkCancelled(cancel)
                return when (response.statusCode()) {
                    401 -> true
                    403 -> session == null
                    301, 302, 303, 307, 308 -> loginRedirect(settings.loginUri, response.headers().firstValue("Location").orElse(null))
                    else -> false
                }
            }
            val reply = core.fetch(CoreRequest(settings.loginUri, "GET", headers,
                hasCredentials = session != null, followRedirects = false), HttpSafetyHook.ALLOW)
            checkCancelled(cancel)
            val status = reply.response.status
            val type = ResponseEvaluator.header(reply.response.headers, "Content-Type").firstOrNull().orEmpty()
            val start = reply.body.toString(Charsets.UTF_8).trimStart().take(64)
            if (status in setOf(301, 302, 303, 307, 308, 401, 403) || type.contains("text/html", true) ||
                type.contains("application/xhtml+xml", true) || start.startsWith("<html", true) ||
                start.startsWith("<!doctype html", true)) return true
            if (status != 200 || !type.contains("application/json", true)) {
                throw OAuthException(status, "gateway_probe_failed", "The managed login URL did not return discovery JSON.")
            }
            val document = try {
                HttpModelJson.mapper.readTree(reply.body)
            } catch (failure: com.fasterxml.jackson.core.JsonProcessingException) {
                throw OAuthException(status, "gateway_probe_failed", "Invalid discovery JSON.")
            }
            if (document?.isObject != true || !document.path("token_endpoint").isTextual) {
                throw OAuthException(status, "gateway_probe_failed", "The login URL must return an OAuth discovery document.")
            }
            return false
        }

        internal fun checkCancelled(cancel: CancellationToken) {
            if (cancel.cancelled || Thread.currentThread().isInterrupted) throw OAuthException(null, "cancelled")
        }
    }
}

internal object GatewayBrowserLogin {
    private const val MAX_RESULT = 64 * 1024

    fun authenticate(settings: GatewayBrowserSettings, cancel: CancellationToken): OAuthGatewaySession {
        GatewaySessionManager.checkCancelled(cancel)
        val directory = Files.createTempDirectory("devutils-gateway-")
        var process: Process? = null
        try {
            val executable = Path.of(System.getProperty("java.home"), "bin",
                if (System.getProperty("os.name").startsWith("Windows", true)) "java.exe" else "java")
            process = ProcessBuilder(executable.toString(), "--enable-native-access=ALL-UNNAMED",
                "-cp", System.getProperty("java.class.path"), GatewayLoginBrowser::class.java.name,
                settings.loginUri.toASCIIString(), directory.toString(), settings.discovery.toString(), settings.cookieUri.toASCIIString())
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val child = process
            val result = CompletableFuture.supplyAsync {
                child.inputStream.use { stream ->
                    val bytes = stream.readNBytes(MAX_RESULT + 1)
                    if (bytes.size > MAX_RESULT) throw OAuthException(null, "gateway_browser_failed", "Browser result exceeded its limit.")
                    bytes
                }
            }
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(6)
            while (!child.waitFor(100, TimeUnit.MILLISECONDS)) {
                GatewaySessionManager.checkCancelled(cancel)
                if (System.nanoTime() >= deadline) throw OAuthException(null, "gateway_login_timeout")
            }
            GatewaySessionManager.checkCancelled(cancel)
            val bytes = result.get(5, TimeUnit.SECONDS)
            if (child.exitValue() != 0 || bytes.isEmpty()) throw OAuthException(null, "gateway_browser_failed",
                "The isolated JavaFX browser exited without a result.")
            return decode(settings, bytes)
        } finally {
            val interrupted = Thread.interrupted()
            process?.let { child ->
                child.descendants().forEach { it.destroyForcibly() }
                if (child.isAlive) child.destroyForcibly()
                child.waitFor(5, TimeUnit.SECONDS)
            }
            try {
                Files.walk(directory).use { paths ->
                    paths.sorted(Comparator.reverseOrder()).forEach(Files::delete)
                }
            } finally {
                if (interrupted) Thread.currentThread().interrupt()
            }
        }
    }

    internal fun decode(settings: GatewayBrowserSettings, bytes: ByteArray): OAuthGatewaySession {
        val node = try {
            HttpModelJson.mapper.readTree(bytes)
        } catch (failure: com.fasterxml.jackson.core.JsonProcessingException) {
            throw OAuthException(null, "gateway_browser_failed", "Invalid isolated browser response.")
        }
        if (node?.path("ok")?.asBoolean() != true) {
            val error = node?.path("error")?.asText().orEmpty()
            val type = node?.path("errorType")?.asText()?.takeIf { it.matches(Regex("[A-Za-z0-9_]{1,80}")) }
            throw OAuthException(null, if (error in setOf("cancelled", "gateway_login_timeout", "gateway_cookies_missing"))
                error else "gateway_browser_failed", "Managed gateway login did not complete." + (type?.let { " ($it)" } ?: ""))
        }
        val cookies = node.path("cookies")
        require(cookies.isArray && cookies.size() in 1..32) { "Invalid managed gateway cookie count." }
        val pairs = linkedMapOf<String, String>()
        val paths = linkedMapOf<String, String>()
        cookies.forEach { cookie ->
            val name = cookie.path("name").asText()
            require(!settings.discovery || name == "_oauth2_proxy" || name.matches(Regex("_oauth2_proxy_[0-9]+"))) {
                "The browser returned an unsupported gateway cookie."
            }
            require(cookie.path("secure").asBoolean() && cookie.path("value").isTextual && cookie.path("value").asText().isNotEmpty() &&
                cookie.path("path").isTextual && name !in pairs) { "Invalid managed gateway cookie metadata." }
            pairs[name] = cookie.path("value").asText()
            paths[name] = cookie.path("path").asText()
        }
        val expiry = node.get("expiresAt")?.takeUnless { it.isNull }?.let {
            require(it.isIntegralNumber && it.canConvertToLong()) { "Invalid managed gateway cookie expiry." }
            Instant.ofEpochSecond(it.asLong())
        }
        val session = OAuthGatewaySession(settings.origins, pairs.entries.joinToString("; ") { "${it.key}=${it.value}" },
            settings.path, expiry, paths)
        session.headerFor(settings.cookieUri)
        return session
    }
}
