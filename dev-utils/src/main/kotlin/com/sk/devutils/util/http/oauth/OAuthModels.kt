package com.sk.devutils.util.http.oauth

import com.fasterxml.jackson.databind.JsonNode
import com.sk.devutils.util.http.HttpModelJson
import com.sk.devutils.util.http.HttpField
import com.sk.devutils.util.http.ResponseEvaluator
import java.net.URI
import java.time.Instant

enum class OAuthClientAuth { CLIENT_SECRET_BASIC, CLIENT_SECRET_POST, NONE }

enum class OAuthGrant { CLIENT_CREDENTIALS, AUTHORIZATION_CODE_PKCE, AUTHORIZATION_CODE, PASSWORD, REFRESH_TOKEN, IMPLICIT, DEVICE_CODE, TOKEN_EXCHANGE }

class OAuthGatewaySession(
    origins: List<URI>,
    val cookieHeader: String,
    val path: String = "/",
    val expiresAt: Instant? = null,
    cookiePaths: Map<String, String> = emptyMap()
) {
    val origins: List<URI> = origins.toList()
    private val cookiePaths = cookiePaths.toMap()
    private val cookieValues: List<String>
    private val cookieNames: Set<String>

    init {
        validateScope(this.origins, path)
        require(cookieHeader.isNotBlank()) { "Enter the gateway Cookie request header value." }
        require(cookieHeader.all { it in ' '..'~' }) { "Gateway cookies must be a single line of ASCII name=value pairs." }
        cookieValues = cookieHeader.split(';').map { pair ->
            val parts = pair.trim().split('=', limit = 2)
            require(parts.size == 2 && COOKIE_NAME.matches(parts[0])) {
                "Gateway cookies must be name=value pairs separated by semicolons, without the Cookie: prefix."
            }
            val value = parts[1].removeSurrounding("\"")
            require(value.all { it == '!' || it in '#'..'+' || it in '-'..':' || it in '<'..'[' || it in ']'..'~' }) {
                "Gateway cookie values contain invalid characters."
            }
            value
        }.filter { it.isNotEmpty() }.sortedByDescending { it.length }
        cookieNames = cookieHeader.split(';').map { it.trim().substringBefore('=') }.toSet()
        require(this.cookiePaths.keys.all { it in cookieNames } && this.cookiePaths.values.all(::validPath)) {
            "Invalid gateway cookie paths."
        }
    }

    fun isExpired(now: Instant = Instant.now()): Boolean = expiresAt?.let { !it.isAfter(now) } == true

    fun scopedTo(origins: List<URI>, path: String): OAuthGatewaySession =
        if (origins == this.origins && path == this.path) this
        else OAuthGatewaySession(origins, cookieHeader, path, expiresAt, cookiePaths)

    fun headerFor(uri: URI): String {
        require(appliesTo(uri)) { "Request is outside the configured gateway scope." }
        if (isExpired()) throw OAuthException(null, "gateway_login_required", "Gateway session has expired. Sign in again.")
        val header = matchingHeader(uri)
        if (header.isEmpty()) throw OAuthException(null, "gateway_login_required", "No gateway cookies match the request path.")
        return header
    }

    internal fun hasMatchingCookies(uri: URI): Boolean = appliesTo(uri) && matchingHeader(uri).isNotEmpty()

    private fun matchingHeader(uri: URI): String =
        cookieHeader.split(';').map(String::trim).filter { pair ->
            cookiePaths[pair.substringBefore('=')]?.let { matchesPath(uri.rawPath.orEmpty().ifEmpty { "/" }, it) } != false
        }.joinToString("; ")

    fun appliesTo(uri: URI): Boolean {
        val requestPath = uri.rawPath.orEmpty().ifEmpty { "/" }
        return uri.scheme.equals("https", true) && origins.any { origin ->
            uri.host.equals(origin.host, true) && effectivePort(uri) == effectivePort(origin)
        } &&
            matchesPath(requestPath, path)
    }

    internal fun loginRequired(status: Int, headers: Map<String, List<String>>, bodyStart: String, expectsJson: Boolean = true): Boolean {
        val contentType = ResponseEvaluator.header(headers, "Content-Type").firstOrNull().orEmpty()
        val start = bodyStart.trimStart().take(64)
        val html = contentType.contains("text/html", true) || contentType.contains("application/xhtml+xml", true) ||
            start.startsWith("<!doctype html", true) || start.startsWith("<html", true)
        return status in setOf(301, 302, 303, 307, 308) || (expectsJson || status in setOf(401, 403)) && html
    }

    internal fun withoutSessionCookies(headers: Map<String, List<String>>): Map<String, List<String>> =
        headers.mapValues { (name, values) ->
            if (name.equals("Set-Cookie", true)) values.filterNot { it.substringBefore('=').trim() in cookieNames }
            else values
        }.filterValues { it.isNotEmpty() }

    internal fun redact(text: String): String =
        cookieValues.fold(text.replace(cookieHeader, "[gateway cookies hidden]")) { result, value ->
            result.replace(value, "[gateway cookie hidden]")
        }

    override fun toString(): String = "OAuthGatewaySession(origins=$origins, path=$path)"

    private fun effectivePort(uri: URI): Int = if (uri.port == -1) 443 else uri.port

    companion object {
        fun validateScope(origins: List<URI>, path: String) {
            require(origins.isNotEmpty() && origins.all { origin ->
                origin.scheme.equals("https", true) && !origin.host.isNullOrBlank() &&
                    origin.rawUserInfo == null && origin.rawQuery == null && origin.rawFragment == null &&
                    origin.rawPath.orEmpty() in setOf("", "/") && (origin.port == -1 || origin.port in 1..65535)
            }) { "Gateway origins must be HTTPS origins without paths, credentials, queries or fragments." }
            require(validPath(path)) { "Gateway cookie path must start with / and contain no spaces, query or fragment." }
        }

        private fun validPath(path: String): Boolean =
            path.startsWith('/') && path.none { it <= ' ' || it.code >= 127 || it in "?#" }

        internal fun matchesPath(request: String, path: String): Boolean =
            request == path || request.startsWith(path) && (path.endsWith('/') || request.getOrNull(path.length) == '/')

        internal const val LOGIN_REQUIRED_MESSAGE =
            "Gateway login required. Sign in in your browser and replace the gateway session cookies. Use a direct endpoint URL; gateway-authenticated requests do not follow redirects."
        private val COOKIE_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
    }
}

data class OAuthTokenExchange(
    val subjectToken: String,
    val subjectTokenType: String,
    val actorToken: String? = null,
    val actorTokenType: String? = null,
    val requestedTokenType: String? = null
) {
    override fun toString(): String = "OAuthTokenExchange(subjectTokenType=$subjectTokenType, actorTokenType=$actorTokenType)"
}

data class OAuthClientConfig(
    val tokenUrl: String,
    val clientId: String,
    val authorizationUrl: String? = null,
    val clientSecret: String? = null,
    val clientAuth: OAuthClientAuth = OAuthClientAuth.CLIENT_SECRET_BASIC,
    val scope: String = "",
    val audience: String? = null,
    val resource: String? = null,
    val tokenParams: Map<String, String> = emptyMap(),
    val authorizationParams: Map<String, String> = emptyMap(),
    val revocationUrl: String? = null,
    val introspectionUrl: String? = null,
    val redirectPort: Int = 0,
    val deviceAuthorizationUrl: String? = null,
    val tokenQuery: List<HttpField> = emptyList(),
    val tokenHeaders: Map<String, String> = emptyMap(),
    val redirectHost: String = "127.0.0.1",
    val gatewaySession: OAuthGatewaySession? = null
) {
    override fun toString(): String = "OAuthClientConfig(tokenUrl=$tokenUrl, clientId=$clientId, clientAuth=$clientAuth)"
}

data class OAuthEndpoints(
    val authorizationUrl: String?,
    val tokenUrl: String?,
    val revocationUrl: String?,
    val introspectionUrl: String?,
    val jwksUri: String?,
    val deviceAuthorizationUrl: String? = null
)

data class DeviceAuthorization(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val verificationUriComplete: String?,
    val expiresInSeconds: Long,
    val intervalSeconds: Long
) {
    val browserUri: String get() = verificationUriComplete ?: verificationUri

    override fun toString(): String =
        "DeviceAuthorization(userCode=$userCode, verificationUri=$verificationUri, expiresInSeconds=$expiresInSeconds, intervalSeconds=$intervalSeconds)"
}

data class OAuthTokenSet(
    val accessToken: String,
    val tokenType: String = "Bearer",
    val refreshToken: String? = null,
    val idToken: String? = null,
    val scope: String = "",
    val obtainedAt: Instant,
    val expiresAt: Instant? = null,
    val rawResponse: String? = null,
    val responseCookies: List<String> = emptyList()
) {
    override fun toString(): String = "OAuthTokenSet(tokenType=$tokenType, scope=$scope, expiresAt=$expiresAt)"

    fun toJson(): String {
        val node = HttpModelJson.mapper.createObjectNode()
        node.put("access_token", accessToken)
        node.put("token_type", tokenType)
        refreshToken?.let { node.put("refresh_token", it) }
        idToken?.let { node.put("id_token", it) }
        node.put("scope", scope)
        node.put("obtained_at", obtainedAt.toString())
        expiresAt?.let { node.put("expires_at", it.toString()) }
        return HttpModelJson.mapper.writeValueAsString(node)
    }

    companion object {
        fun fromJson(text: String): OAuthTokenSet {
            val node = HttpModelJson.mapper.readTree(text)
            return OAuthTokenSet(
                accessToken = node.text("access_token") ?: error("missing access_token"),
                tokenType = node.text("token_type") ?: "Bearer",
                refreshToken = node.text("refresh_token"),
                idToken = node.text("id_token"),
                scope = node.text("scope").orEmpty(),
                obtainedAt = Instant.parse(node.text("obtained_at") ?: error("missing obtained_at")),
                expiresAt = node.text("expires_at")?.let(Instant::parse)
            )
        }

        private fun JsonNode.text(name: String): String? = get(name)?.takeIf { it.isTextual }?.asText()
    }
}

class OAuthException(
    val httpStatus: Int?,
    val error: String,
    val errorDescription: String? = null,
    cause: Throwable? = null
) : RuntimeException(
    buildString {
        httpStatus?.let { append("HTTP ").append(it).append(": ") }
        append(error)
        if (!errorDescription.isNullOrBlank()) append(" - ").append(errorDescription)
    },
    cause
)

enum class NonceCheck { MATCH, MISMATCH, MISSING }

data class OAuthAuthorizationResult(val tokens: OAuthTokenSet, val nonceCheck: NonceCheck?)
