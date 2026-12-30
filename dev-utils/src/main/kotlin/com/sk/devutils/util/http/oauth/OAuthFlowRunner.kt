package com.sk.devutils.util.http.oauth

import com.fasterxml.jackson.databind.JsonNode
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.http.CoreRequest
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpCoreException
import com.sk.devutils.util.http.HttpModelJson
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.ResponseEvaluator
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
    private val inspector: TokenInspector = TokenInspector(clock),
    private val sleeper: (Duration, CancellationToken) -> Unit = ::sleepUnlessCancelled,
    private val trace: (String) -> Unit = {},
    private val cancellation: CancellationToken = CancellationToken.NEVER
) {
    fun discover(issuer: String, gatewaySession: OAuthGatewaySession? = null): OAuthEndpoints {
        val uri = discoveryUri(issuer)
        val response = try {
            fetch(CoreRequest(uri, "GET", mapOf("Accept" to "application/json")), gatewaySession = gatewaySession)
        } catch (e: HttpCoreException) {
            throw OAuthException(null, "discovery_failed", e.message, e)
        }
        if (response.response.status !in HTTP_OK_RANGE) {
            throw OAuthException(response.response.status, "discovery_failed")
        }
        return discoveryDocument(String(response.body, Charsets.UTF_8), response.response.status)
    }

    fun discoveryDocument(json: String, status: Int? = null): OAuthEndpoints {
        val node = readJson(json.toByteArray(Charsets.UTF_8)) ?: throw OAuthException(status, "discovery_invalid")
        return OAuthEndpoints(
            authorizationUrl = node.text("authorization_endpoint"),
            tokenUrl = node.text("token_endpoint"),
            revocationUrl = node.text("revocation_endpoint"),
            introspectionUrl = node.text("introspection_endpoint"),
            jwksUri = node.text("jwks_uri"),
            deviceAuthorizationUrl = node.text("device_authorization_endpoint")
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

    fun tokenExchange(config: OAuthClientConfig, exchange: OAuthTokenExchange): OAuthTokenSet {
        if (exchange.subjectToken.isBlank() || exchange.subjectTokenType.isBlank()) {
            throw OAuthException(null, "missing_subject_token")
        }
        if (exchange.actorToken.isNullOrBlank() != exchange.actorTokenType.isNullOrBlank()) {
            throw OAuthException(null, "invalid_actor_token")
        }
        val form = linkedMapOf(
            "grant_type" to TOKEN_EXCHANGE_GRANT_TYPE,
            "subject_token" to exchange.subjectToken,
            "subject_token_type" to exchange.subjectTokenType
        ).withScope(config)
        exchange.actorToken?.takeIf { it.isNotBlank() }?.let { form["actor_token"] = it }
        exchange.actorTokenType?.takeIf { it.isNotBlank() }?.let { form["actor_token_type"] = it }
        exchange.requestedTokenType?.takeIf { it.isNotBlank() }?.let { form["requested_token_type"] = it }
        return requestToken(config, form)
    }

    fun authorizationCode(
        config: OAuthClientConfig,
        launcher: (authorizationUrl: String, redirectUri: String) -> Unit,
        timeout: Duration = LoopbackListener.DEFAULT_TIMEOUT,
        listener: LoopbackListener? = null,
        pkce: Boolean = true
    ): OAuthAuthorizationResult {
        val authorizationUrl = config.authorizationUrl ?: throw OAuthException(null, "missing_authorization_url")
        confirmSecure(URI.create(authorizationUrl))
        val verifier = PkceGenerator.verifier(random)
        val state = PkceGenerator.randomValue(random)
        val nonce = if (config.scope.split(' ').contains("openid")) PkceGenerator.randomValue(random) else null
        val callback = (listener ?: LoopbackListener(config.redirectPort, host = config.redirectHost)).use { listener ->
            val params = linkedMapOf(
                "response_type" to "code",
                "client_id" to config.clientId,
                "redirect_uri" to listener.redirectUri,
                "state" to state
            )
            if (pkce) {
                params["code_challenge"] = PkceGenerator.challenge(verifier)
                params["code_challenge_method"] = "S256"
            }
            if (config.scope.isNotBlank()) params["scope"] = config.scope
            config.audience?.let { params["audience"] = it }
            config.resource?.let { params["resource"] = it }
            nonce?.let { params["nonce"] = it }
            val reserved = config.authorizationParams.keys.intersect(PROTECTED_AUTHORIZATION_PARAMS)
            if (reserved.isNotEmpty()) throw OAuthException(null, "reserved_authorization_parameter", reserved.joinToString(", "))
            params.putAll(config.authorizationParams)
            val url = withQuery(authorizationUrl, params)
            trace("BROWSER GET $url\nRedirect URI: ${listener.redirectUri}")
            checkCancelled()
            launcher(url, listener.redirectUri)
            val values = listener.await(timeout)
            trace("CALLBACK GET ${withQuery(listener.redirectUri, values)}")
            checkCancelled()
            values to listener.redirectUri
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
                "redirect_uri" to redirectUri
            ).apply { if (pkce) put("code_verifier", verifier) }
        )
        return OAuthAuthorizationResult(tokens, inspector.checkNonce(tokens.idToken, nonce))
    }

    fun implicitFromRedirect(redirectUrl: String, expectedState: String, sentNonce: String? = null): OAuthAuthorizationResult {
        val fragment = URI.create(redirectUrl.trim()).rawFragment
        val values = LoopbackListener.parse(fragment)
        trace("IMPLICIT CALLBACK $redirectUrl")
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

    fun deviceCode(
        config: OAuthClientConfig,
        onAuthorization: (DeviceAuthorization) -> Unit,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): OAuthTokenSet {
        val authorization = requestDeviceAuthorization(config)
        onAuthorization(authorization)
        return pollDeviceToken(config, authorization, cancellation)
    }

    fun revoke(config: OAuthClientConfig, token: String, hint: String = "access_token") {
        val url = config.revocationUrl ?: throw OAuthException(null, "missing_revocation_url")
        val response = post(config, url, linkedMapOf("token" to token, "token_type_hint" to hint))
        if (response.status !in HTTP_OK_RANGE) throw failure(response.status, response.body, config.gatewaySession)
    }

    fun introspect(config: OAuthClientConfig, token: String): String {
        val url = config.introspectionUrl ?: throw OAuthException(null, "missing_introspection_url")
        val response = post(config, url, linkedMapOf("token" to token))
        if (response.status !in HTTP_OK_RANGE) throw failure(response.status, response.body, config.gatewaySession)
        return String(response.body, Charsets.UTF_8)
    }

    private sealed interface DevicePoll {
        data class Granted(val tokens: OAuthTokenSet) : DevicePoll
        data object Pending : DevicePoll
        data object SlowDown : DevicePoll
    }

    private fun requestDeviceAuthorization(config: OAuthClientConfig): DeviceAuthorization {
        val url = config.deviceAuthorizationUrl ?: throw OAuthException(null, "missing_device_authorization_url")
        val form = linkedMapOf("client_id" to config.clientId).withScope(config)
        config.audience?.let { form["audience"] = it }
        config.resource?.let { form["resource"] = it }
        val response = post(config, url, form)
        if (response.status !in HTTP_OK_RANGE) throw failure(response.status, response.body, config.gatewaySession)
        val node = readJson(response.body) ?: throw OAuthException(response.status, "invalid_device_response")
        return parseDeviceAuthorization(response.status, node)
    }

    private fun parseDeviceAuthorization(status: Int, node: JsonNode): DeviceAuthorization {
        fun missing(name: String) = OAuthException(status, "invalid_device_response", "$name is missing")
        return DeviceAuthorization(
            deviceCode = node.text("device_code") ?: throw missing("device_code"),
            userCode = node.text("user_code") ?: throw missing("user_code"),
            verificationUri = node.text("verification_uri") ?: node.text("verification_url") ?: throw missing("verification_uri"),
            verificationUriComplete = node.text("verification_uri_complete"),
            expiresInSeconds = node.positiveLong("expires_in") ?: DEFAULT_DEVICE_EXPIRY_SECONDS,
            intervalSeconds = node.positiveLong("interval") ?: DEFAULT_DEVICE_INTERVAL_SECONDS
        )
    }

    private fun pollDeviceToken(
        config: OAuthClientConfig,
        authorization: DeviceAuthorization,
        cancellation: CancellationToken
    ): OAuthTokenSet {
        var interval = authorization.intervalSeconds
        var waited = 0L
        while (true) {
            sleeper(Duration.ofSeconds(interval), cancellation)
            if (cancellation.cancelled) throw OAuthException(null, "cancelled")
            waited += interval
            if (waited >= authorization.expiresInSeconds) {
                throw OAuthException(null, "expired_token", DEVICE_EXPIRED_DESCRIPTION)
            }
            when (val poll = pollDeviceOnce(config, authorization)) {
                is DevicePoll.Granted -> return poll.tokens
                DevicePoll.Pending -> Unit
                DevicePoll.SlowDown -> interval += SLOW_DOWN_STEP_SECONDS
            }
        }
    }

    private fun pollDeviceOnce(config: OAuthClientConfig, authorization: DeviceAuthorization): DevicePoll {
        val form = linkedMapOf("grant_type" to DEVICE_GRANT_TYPE, "device_code" to authorization.deviceCode)
        val response = post(config, config.tokenUrl, form.withTokenExtras(config), tokenRequest = true)
        if (response.status in HTTP_OK_RANGE) return DevicePoll.Granted(parseTokens(config, response))
        val error = failure(response.status, response.body, config.gatewaySession)
        return when (error.error) {
            "authorization_pending" -> DevicePoll.Pending
            "slow_down" -> DevicePoll.SlowDown
            "expired_token" -> throw error.withDescription(DEVICE_EXPIRED_DESCRIPTION)
            "access_denied" -> throw error.withDescription(DEVICE_DENIED_DESCRIPTION)
            else -> throw error
        }
    }

    private fun OAuthException.withDescription(fallback: String) =
        OAuthException(httpStatus, error, errorDescription ?: fallback)

    private fun requestToken(config: OAuthClientConfig, form: LinkedHashMap<String, String>): OAuthTokenSet {
        val response = post(config, config.tokenUrl, form.withTokenExtras(config), tokenRequest = true)
        if (response.status !in HTTP_OK_RANGE) throw failure(response.status, response.body, config.gatewaySession)
        return parseTokens(config, response)
    }

    private fun parseTokens(config: OAuthClientConfig, response: Reply): OAuthTokenSet {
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
            expiresAt = node.get("expires_in")?.takeIf { it.canConvertToLong() }?.asLong()?.let { now.plusSeconds(it) },
            rawResponse = response.body.toString(Charsets.UTF_8),
            responseCookies = response.cookies
        )
    }

    private class Reply(val status: Int, val body: ByteArray, val cookies: List<String>)

    private fun post(config: OAuthClientConfig, url: String, form: LinkedHashMap<String, String>, tokenRequest: Boolean = false): Reply {
        val query = if (tokenRequest) config.tokenQuery.filter { it.enabled }.map { it.name to it.value } else emptyList()
        val uri = URI.create(withQuery(url, query))
        confirmSecure(uri)
        val headers = linkedMapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json")
        if (tokenRequest) {
            config.tokenHeaders.forEach { (name, value) ->
                if (name.equals("Authorization", true) || name.equals("Content-Type", true)) {
                    throw OAuthException(null, "reserved_token_header", name)
                }
                if (config.gatewaySession != null && name.equals("Cookie", true)) {
                    throw OAuthException(null, "conflicting_gateway_cookie", "Remove Cookie from Token headers when using gateway session cookies.")
                }
                headers.keys.firstOrNull { it.equals(name, true) }?.let(headers::remove)
                headers[name] = value
            }
        }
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
            val response = fetch(request, body, config.gatewaySession)
            Reply(response.response.status, response.body, ResponseEvaluator.header(response.response.headers, "Set-Cookie"))
        } catch (e: HttpCoreException) {
            throw OAuthException(null, "request_failed", e.message, e)
        }
    }

    private fun checkCancelled() {
        if (cancellation.cancelled || Thread.currentThread().isInterrupted) throw OAuthException(null, "cancelled")
    }

    private fun fetch(
        request: CoreRequest,
        body: String = "",
        gatewaySession: OAuthGatewaySession? = null
    ): com.sk.devutils.util.http.BufferedResponse {
        checkCancelled()
        val session = gatewaySession?.takeIf { it.appliesTo(request.uri) }
        val usesGateway = session != null
        val outgoing = if (session != null) request.copy(
            headers = request.headers + ("Cookie" to session.headerFor(request.uri)),
            hasCredentials = true,
            followRedirects = false
        ) else request
        val record: (String) -> Unit = { trace(gatewaySession?.redact(it) ?: it) }
        record(buildString {
            appendLine("${outgoing.method} ${outgoing.uri}")
            outgoing.headers.forEach { (name, value) ->
                appendLine("$name: ${if (usesGateway && name.equals("Cookie", true)) "[gateway cookies hidden]" else value}")
            }
            appendLine()
            append(body)
        })
        return try {
            core.fetch(outgoing, hook).also { reply ->
                record(buildString {
                    reply.response.redirects.forEach { appendLine("REDIRECT ${it.status} ${it.uri}") }
                    appendLine("HTTP ${reply.response.status} ${reply.response.finalUri}")
                    reply.response.headers.forEach { (name, values) ->
                        values.forEach {
                            appendLine("$name: ${if (usesGateway && name.equals("Set-Cookie", true)) "[gateway cookies hidden]" else it}")
                        }
                    }
                    appendLine()
                    append(reply.body.toString(Charsets.UTF_8))
                })
                checkCancelled()
                if (session?.loginRequired(reply.response.status, reply.response.headers, reply.body.toString(Charsets.UTF_8)) == true) {
                    throw OAuthException(reply.response.status, "gateway_login_required", OAuthGatewaySession.LOGIN_REQUIRED_MESSAGE)
                }
            }
        } catch (failure: HttpCoreException) {
            record("ERROR ${failure.kind}: ${failure.message}")
            throw failure
        }
    }

    private fun confirmSecure(uri: URI) {
        if (uri.scheme.equals("http", ignoreCase = true) && !hook.confirm(HttpWarning.PlainHttp(uri))) {
            throw OAuthException(null, "refused", "Plain HTTP endpoint was not confirmed")
        }
    }

    private fun failure(status: Int, body: ByteArray, gatewaySession: OAuthGatewaySession? = null): OAuthException {
        val node = readJson(body)
        val error = node?.text("error") ?: "http_error"
        val description = node?.text("error_description")
        return OAuthException(status, gatewaySession?.redact(error) ?: error, description?.let { gatewaySession?.redact(it) ?: it })
    }

    private fun readJson(body: ByteArray): JsonNode? =
        try {
            HttpModelJson.mapper.readTree(body)?.takeIf { it.isObject }
        } catch (_: java.io.IOException) {
            null
        }

    private fun JsonNode.text(name: String): String? = get(name)?.takeIf { it.isTextual }?.asText()

    private fun JsonNode.positiveLong(name: String): Long? =
        get(name)?.takeIf { it.canConvertToLong() }?.asLong()?.takeIf { it > 0 }

    private fun LinkedHashMap<String, String>.withTokenExtras(config: OAuthClientConfig): LinkedHashMap<String, String> {
        config.audience?.let { this["audience"] = it }
        config.resource?.let { this["resource"] = it }
        putAll(config.tokenParams)
        return this
    }

    private fun LinkedHashMap<String, String>.withScope(config: OAuthClientConfig): LinkedHashMap<String, String> {
        if (config.scope.isNotBlank()) this["scope"] = config.scope
        return this
    }

    private fun withQuery(url: String, params: Map<String, String>): String =
        withQuery(url, params.entries.map { it.key to it.value })

    private fun withQuery(url: String, params: List<Pair<String, String>>): String {
        if (params.isEmpty()) return url
        val beforeFragment = url.substringBefore('#')
        val fragment = if ('#' in url) "#" + url.substringAfter('#') else ""
        val separator = when {
            '?' !in beforeFragment -> "?"
            beforeFragment.endsWith('?') || beforeFragment.endsWith('&') -> ""
            else -> "&"
        }
        val query = params.joinToString("&") { "${formEncode(it.first)}=${formEncode(it.second)}" }
        return beforeFragment + separator + query + fragment
    }

    private fun formEncode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)

    companion object {
        internal fun discoveryUri(issuer: String): URI {
            val input = issuer.trim()
            val supplied = URI.create(input)
            return if (supplied.path?.trimEnd('/')?.endsWith(DISCOVERY_PATH) == true) supplied
                else URI.create(input.trimEnd('/') + DISCOVERY_PATH)
        }

        private const val DISCOVERY_PATH = "/.well-known/openid-configuration"
        private const val DEVICE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
        private const val TOKEN_EXCHANGE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:token-exchange"
        private val PROTECTED_AUTHORIZATION_PARAMS = setOf(
            "response_type", "client_id", "redirect_uri", "state", "code_challenge", "code_challenge_method", "nonce"
        )
        private const val DEFAULT_DEVICE_INTERVAL_SECONDS = 5L
        private const val DEFAULT_DEVICE_EXPIRY_SECONDS = 600L
        private const val SLOW_DOWN_STEP_SECONDS = 5L
        private const val DEVICE_EXPIRED_DESCRIPTION = "The device code expired before the authorization finished"
        private const val DEVICE_DENIED_DESCRIPTION = "The user denied the authorization"
        private val HTTP_OK_RANGE = 200..299
    }
}

private val CANCEL_CHECK_SLICE: Duration = Duration.ofMillis(200)

internal fun sleepUnlessCancelled(duration: Duration, cancellation: CancellationToken) {
    var remaining = duration
    try {
        while (!remaining.isZero && !remaining.isNegative && !cancellation.cancelled) {
            val slice = minOf(remaining, CANCEL_CHECK_SLICE)
            Thread.sleep(slice.toMillis())
            remaining = remaining.minus(slice)
        }
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw OAuthException(null, "cancelled", cause = e)
    }
}
