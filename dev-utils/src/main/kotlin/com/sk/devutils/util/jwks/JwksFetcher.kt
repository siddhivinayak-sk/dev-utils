package com.sk.devutils.util.jwks

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.http.BufferedResponse
import com.sk.devutils.util.http.CoreRequest
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.HttpCoreException
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.PrivateAddressGuard
import java.net.URI
import java.net.URISyntaxException
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Locale
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

data class JwksDocument(
    val requestedUrl: URI,
    val resolvedUrl: URI,
    val discoveryUrl: URI?,
    val json: String
)

class JwksFetcher(
    baseSettings: HttpClientSettings = HttpClientSettings(),
    guard: PrivateAddressGuard = PrivateAddressGuard(),
    core: HttpClientCore? = null
) {
    private val core: HttpClientCore = core ?: HttpClientCore(limited(baseSettings), guard)
    private val mapper: JsonMapper = JsonMapper.builder().build()

    fun fetch(input: String, hook: HttpSafetyHook): JwksDocument {
        val uri = parse(input)
        val first = attempt(uri, hook)
        val root = if (succeeded(first)) objectOf(first) else null
        if (root != null) {
            if (root.has(KEYS)) return JwksDocument(uri, uri, null, text(first))
            if (root.has(JWKS_URI)) return viaDiscovery(uri, uri, root, hook)
        }
        if (!isDiscovery(uri)) {
            val discoveryUri = issuerDiscoveryUri(uri)
            val discovery = try {
                attempt(discoveryUri, hook)
            } catch (e: JwksException) {
                null
            }
            val discoveryRoot = discovery?.takeIf { succeeded(it) }?.let { objectOf(it) }
            if (discoveryRoot != null && discoveryRoot.has(JWKS_URI)) {
                return viaDiscovery(uri, discoveryUri, discoveryRoot, hook)
            }
        }
        requireSuccess(first, uri)
        return JwksDocument(uri, uri, null, text(first))
    }

    private fun succeeded(response: BufferedResponse): Boolean = response.response.status in SUCCESS_RANGE

    private fun requireSuccess(response: BufferedResponse, uri: URI) {
        if (!succeeded(response)) {
            throw JwksException(
                Messages.text("utility.jwks.error.status", response.response.status.toString(), uri.toString())
            )
        }
    }

    private fun viaDiscovery(requested: URI, discoveryUri: URI, discovery: JsonNode, hook: HttpSafetyHook): JwksDocument {
        val raw = discovery.get(JWKS_URI)?.takeIf { it.isString }?.stringValue()
            ?: throw JwksException(Messages.text("utility.jwks.error.discovery.noJwksUri"))
        val resolved = try {
            discoveryUri.resolve(raw.trim())
        } catch (e: IllegalArgumentException) {
            throw JwksException(Messages.text("utility.jwks.error.discovery.badJwksUri", raw), e)
        }
        val scheme = resolved.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && scheme != "http") {
            throw JwksException(Messages.text("utility.jwks.error.discovery.badJwksUri", raw))
        }
        if (scheme == "http" && discoveryUri.scheme.equals("https", ignoreCase = true)) {
            throw JwksException(Messages.text("utility.jwks.error.discovery.downgrade", resolved.toString()))
        }
        val response = attempt(resolved, hook)
        requireSuccess(response, resolved)
        return JwksDocument(requested, resolved, discoveryUri, text(response))
    }

    private fun attempt(uri: URI, hook: HttpSafetyHook): BufferedResponse =
        try {
            core.fetch(CoreRequest(uri, headers = mapOf("Accept" to "application/json")), hook)
        } catch (e: HttpCoreException) {
            throw JwksException(failureMessage(e, uri), e)
        }

    private fun failureMessage(e: HttpCoreException, uri: URI): String = when (e.kind) {
        HttpCoreException.Kind.TIMEOUT -> Messages.text("utility.jwks.error.timeout", uri.toString())
        HttpCoreException.Kind.SIZE -> Messages.text("utility.jwks.error.size", uri.toString())
        HttpCoreException.Kind.REFUSED -> Messages.text("utility.jwks.error.refused", e.message.orEmpty())
        HttpCoreException.Kind.REDIRECT -> Messages.text("utility.jwks.error.redirect", e.message.orEmpty())
        HttpCoreException.Kind.IO -> Messages.text("utility.jwks.error.io", uri.toString(), e.message.orEmpty())
    }

    private fun objectOf(response: BufferedResponse): JsonNode? = try {
        mapper.readTree(text(response))?.takeIf { it.isObject }
    } catch (e: JacksonException) {
        null
    }

    private fun text(response: BufferedResponse): String = String(response.body, StandardCharsets.UTF_8)

    private fun isDiscovery(uri: URI): Boolean = uri.path.orEmpty().trimEnd('/').endsWith(DISCOVERY_PATH)

    private fun issuerDiscoveryUri(uri: URI): URI {
        val base = uri.toString().substringBefore('?').substringBefore('#').trimEnd('/')
        return URI.create(base + DISCOVERY_PATH)
    }

    private fun parse(input: String): URI {
        val uri = try {
            URI(input.trim())
        } catch (e: URISyntaxException) {
            throw JwksException(Messages.text("utility.jwks.error.url.invalid", input.trim()), e)
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && scheme != "http" || uri.host.isNullOrEmpty()) {
            throw JwksException(Messages.text("utility.jwks.error.url.invalid", input.trim()))
        }
        return uri
    }

    companion object {
        const val DISCOVERY_PATH = "/.well-known/openid-configuration"
        const val MAX_BYTES = 5L * 1024 * 1024
        const val MAX_REDIRECTS = 3
        val TIMEOUT: Duration = Duration.ofSeconds(10)
        private const val KEYS = "keys"
        private const val JWKS_URI = "jwks_uri"
        private val SUCCESS_RANGE = 200..299

        fun limited(base: HttpClientSettings): HttpClientSettings = base.copy(
            connectTimeout = minOf(base.connectTimeout, TIMEOUT),
            requestTimeout = minOf(base.requestTimeout, TIMEOUT),
            totalTimeout = minOf(base.totalTimeout, TIMEOUT),
            followRedirects = true,
            maxRedirects = minOf(base.maxRedirects, MAX_REDIRECTS),
            httpsOnlyRedirects = true,
            maxBodyBytes = minOf(base.maxBodyBytes, MAX_BYTES),
            warnOnPlainHttp = true,
            guardPrivateAddresses = true
        )
    }
}
