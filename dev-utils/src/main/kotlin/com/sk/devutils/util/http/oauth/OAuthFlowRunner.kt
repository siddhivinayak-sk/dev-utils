package com.sk.devutils.util.http.oauth

import com.fasterxml.jackson.databind.JsonNode
import com.sk.devutils.util.http.CoreRequest
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpCoreException
import com.sk.devutils.util.http.HttpModelJson
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.HttpWarning
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpRequest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.util.Base64

class OAuthFlowRunner(
    private val core: HttpClientCore = HttpClientCore(),
    private val clock: Clock = Clock.systemUTC(),
    private val hook: HttpSafetyHook = HttpSafetyHook.DENY,
    private val random: SecureRandom = SecureRandom(),
    private val inspector: TokenInspector = TokenInspector(clock)
) {
    fun discover(issuer: String): OAuthEndpoints {
        val uri = URI.create(issuer.trim().trimEnd('/') + DISCOVERY_PATH)
        val response = try {
            core.fetch(CoreRequest(uri, "GET", mapOf("Accept" to "application/json")), hook)
        } catch (e: HttpCoreException) {
            throw OAuthException(null, "discovery_failed", e.message, e)
        }
        if (response.response.status !in HTTP_OK_RANGE) {
            throw OAuthException(response.response.status, "discovery_failed")
        }
        val node = readJson(response.body) ?: throw OAuthException(response.response.status, "discovery_invalid")
        return OAuthEndpoints(
            authorizationUrl = node.text("authorization_endpoint"),
            tokenUrl = node.text("token_endpoint"),
            revocationUrl = node.text("revocation_endpoint"),
            introspectionUrl = node.text("introspection_endpoint"),
            jwksUri = node.text("jwks_uri")
        )
    }

    fun clientCredentials(config: OAuthClientConfig): OAuthTokenSet =
        requestToken(config, linkedMapOf("grant_type" to "client_credentials").withScope(config))

    fun password(config: OAuthClientConfig, username: String, password: String): OAuthTokenSet =
        requestToken(
            config,
            linkedMapOf("grant_type" to "password", "username" to username, "password" to password).withScope(config)
        )

    fun refresh(config: OAuthClientConfig, refreshToken: String): OAuthTokenSet {
        val renewed = requestToken(
            config,
            linkedMapOf("grant_type" to "refresh_token", "refresh_token" to refreshToken).withScope(config)
        )
        return if (renewed.refreshToken == null) renewed.copy(refreshToken = refreshToken) else renewed
    }

    fun authorizationCode(
        config: OAuthClientConfig,
        launcher: (authorizationUrl: String, redirectUri: String) -> Unit,
        timeout: Duration = LoopbackListener.DEFAULT_TIMEOUT
    ): OAuthAuthorizationResult {
        val authorizationUrl = config.authorizationUrl ?: throw OAuthException(null, "missing_authorization_url")
        confirmSecure(URI.create(authorizationUrl))
        val verifier = PkceGenerator.verifier(random)
        val state = PkceGenerator.randomValue(random)
        val nonce = if (config.scope.split(' ').contains("openid")) PkceGenerator.randomValue(random) else null
        val callback = LoopbackListener(config.redirectPort).use { listener ->
            val params = linkedMapOf(
                "response_type" to "code",
                "client_id" to config.clientId,
                "redirect_uri" to listener.redirectUri,
                "state" to state,
                "code_challenge" to PkceGenerator.challenge(verifier),
                "code_challenge_method" to "S256"
            )
            if (config.scope.isNotBlank()) params["scope"] = config.scope
            config.audience?.let { params["audience"] = it }
            config.resource?.let { params["resource"] = it }
            nonce?.let { params["nonce"] = it }
            params.putAll(config.authorizationParams)
            launcher(withQuery(authorizationUrl, params), listener.redirectUri)
            listener.await(timeout) to listener.redirectUri
        }
        val (values, redirectUri) = callback
        values["error"]?.let { throw OAuthException(null, it, values["error_description"]) }
        if (values["state"] != state) {
            throw OAuthException(null, "state_mismatch", "The state value of the callback differs from the created value")
        }
        val code = values["code"] ?: throw OAuthException(null, "missing_code")
        val tokens = requestToken(
            config,
            linkedMapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to redirectUri,
                "code_verifier" to verifier
            )
        )
        return OAuthAuthorizationResult(tokens, inspector.checkNonce(tokens.idToken, nonce))
    }

    fun implicitFromRedirect(redirectUrl: String, expectedState: String, sentNonce: String? = null): OAuthAuthorizationResult {
        val fragment = URI.create(redirectUrl.trim()).rawFragment
        val values = LoopbackListener.parse(fragment)
        values["error"]?.let { throw OAuthException(null, it, values["error_description"]) }
        if (values["state"] != expectedState) {
            throw OAuthException(null, "state_mismatch", "The state value of the callback differs from the created value")
        }
        val access = values["access_token"] ?: throw OAuthException(null, "missing_access_token")
        val now = clock.instant()
        val tokens = OAuthTokenSet(
            accessToken = access,
            tokenType = values["token_type"] ?: "Bearer",
            idToken = values["id_token"],
            scope = values["scope"].orEmpty(),
            obtainedAt = now,
            expiresAt = values["expires_in"]?.toLongOrNull()?.let { now.plusSeconds(it) }
        )
        return OAuthAuthorizationResult(tokens, inspector.checkNonce(tokens.idToken, sentNonce))
    }

    fun revoke(config: OAuthClientConfig, token: String, hint: String = "access_token") {
        val url = config.revocationUrl ?: throw OAuthException(null, "missing_revocation_url")
        val response = post(config, url, linkedMapOf("token" to token, "token_type_hint" to hint))
        if (response.status !in HTTP_OK_RANGE) throw failure(response.status, response.body)
    }

    fun introspect(config: OAuthClientConfig, token: String): String {
        val url = config.introspectionUrl ?: throw OAuthException(null, "missing_introspection_url")
        val response = post(config, url, linkedMapOf("token" to token))
        if (response.status !in HTTP_OK_RANGE) throw failure(response.status, response.body)
        return String(response.body, Charsets.UTF_8)
    }

    private fun requestToken(config: OAuthClientConfig, form: LinkedHashMap<String, String>): OAuthTokenSet {
        config.audience?.let { form["audience"] = it }
        config.resource?.let { form["resource"] = it }
        form.putAll(config.tokenParams)
        val response = post(config, config.tokenUrl, form)
        if (response.status !in HTTP_OK_RANGE) throw failure(response.status, response.body)
        val node = readJson(response.body) ?: throw OAuthException(response.status, "invalid_token_response")
        val access = node.text("access_token") ?: throw OAuthException(response.status, "invalid_token_response", "access_token is missing")
        val now = clock.instant()
        return OAuthTokenSet(
            accessToken = access,
            tokenType = node.text("token_type") ?: "Bearer",
            refreshToken = node.text("refresh_token"),
            idToken = node.text("id_token"),
            scope = node.text("scope") ?: config.scope,
            obtainedAt = now,
            expiresAt = node.get("expires_in")?.takeIf { it.canConvertToLong() }?.asLong()?.let { now.plusSeconds(it) }
        )
    }

    private class Reply(val status: Int, val body: ByteArray)

    private fun post(config: OAuthClientConfig, url: String, form: LinkedHashMap<String, String>): Reply {
        val uri = URI.create(url)
        confirmSecure(uri)
        val headers = linkedMapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json")
        when (config.clientAuth) {
            OAuthClientAuth.CLIENT_SECRET_BASIC -> {
                val credentials = "${formEncode(config.clientId)}:${formEncode(config.clientSecret.orEmpty())}"
                headers["Authorization"] = "Basic " + Base64.getEncoder().encodeToString(credentials.toByteArray(Charsets.UTF_8))
            }
            OAuthClientAuth.CLIENT_SECRET_POST -> {
                form["client_id"] = config.clientId
                config.clientSecret?.let { form["client_secret"] = it }
            }
            OAuthClientAuth.NONE -> form["client_id"] = config.clientId
        }
        val body = form.entries.joinToString("&") { "${formEncode(it.key)}=${formEncode(it.value)}" }
        val request = CoreRequest(uri, "POST", headers, HttpRequest.BodyPublishers.ofString(body), hasCredentials = true)
        return try {
            val response = core.fetch(request, hook)
            Reply(response.response.status, response.body)
        } catch (e: HttpCoreException) {
            throw OAuthException(null, "request_failed", e.message, e)
        }
    }

    private fun confirmSecure(uri: URI) {
        if (uri.scheme.equals("http", ignoreCase = true) && !hook.confirm(HttpWarning.PlainHttp(uri))) {
            throw OAuthException(null, "refused", "Plain HTTP endpoint was not confirmed")
        }
    }

    private fun failure(status: Int, body: ByteArray): OAuthException {
        val node = readJson(body)
        return OAuthException(status, node?.text("error") ?: "http_error", node?.text("error_description"))
    }

    private fun readJson(body: ByteArray): JsonNode? =
        try {
            HttpModelJson.mapper.readTree(body)?.takeIf { it.isObject }
        } catch (_: java.io.IOException) {
            null
        }

    private fun JsonNode.text(name: String): String? = get(name)?.takeIf { it.isTextual }?.asText()

    private fun LinkedHashMap<String, String>.withScope(config: OAuthClientConfig): LinkedHashMap<String, String> {
        if (config.scope.isNotBlank()) this["scope"] = config.scope
        return this
    }

    private fun withQuery(url: String, params: Map<String, String>): String {
        val query = params.entries.joinToString("&") { "${formEncode(it.key)}=${formEncode(it.value)}" }
        return url + (if (url.contains('?')) "&" else "?") + query
    }

    private fun formEncode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)

    private companion object {
        const val DISCOVERY_PATH = "/.well-known/openid-configuration"
        val HTTP_OK_RANGE = 200..299
    }
}
