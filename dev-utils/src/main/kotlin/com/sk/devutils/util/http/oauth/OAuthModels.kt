package com.sk.devutils.util.http.oauth

import com.fasterxml.jackson.databind.JsonNode
import com.sk.devutils.util.http.HttpModelJson
import com.sk.devutils.util.http.HttpField
import java.time.Instant

enum class OAuthClientAuth { CLIENT_SECRET_BASIC, CLIENT_SECRET_POST, NONE }

enum class OAuthGrant { CLIENT_CREDENTIALS, AUTHORIZATION_CODE_PKCE, AUTHORIZATION_CODE, PASSWORD, REFRESH_TOKEN, IMPLICIT, DEVICE_CODE, TOKEN_EXCHANGE }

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
    val redirectHost: String = "127.0.0.1"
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
