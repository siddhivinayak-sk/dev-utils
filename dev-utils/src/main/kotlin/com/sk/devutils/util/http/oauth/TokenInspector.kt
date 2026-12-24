package com.sk.devutils.util.http.oauth

import com.sk.devutils.util.http.SecretMasker
import com.sk.devutils.util.jose.JoseComboCodec
import com.sk.devutils.util.jose.TokenType
import com.sk.devutils.util.jose.UnwrapOptions
import java.time.Clock
import java.time.Duration
import java.time.Instant

enum class InspectedTokenKind { ACCESS, REFRESH, ID }

data class InspectedToken(
    val kind: InspectedTokenKind,
    val display: String,
    val decodable: Boolean,
    val headerJson: String?,
    val claimsJson: String?
)

data class TokenInspection(
    val tokenType: String,
    val scope: String,
    val expiresAt: Instant?,
    val remaining: Duration?,
    val expired: Boolean,
    val tokens: List<InspectedToken>
)

class TokenInspector(
    private val clock: Clock = Clock.systemUTC(),
    private val codec: JoseComboCodec = JoseComboCodec(clock)
) {
    fun inspect(tokens: OAuthTokenSet, reveal: Boolean = false): TokenInspection {
        val now = clock.instant()
        val remaining = tokens.expiresAt?.let { Duration.between(now, it) }
        val entries = buildList {
            add(describe(InspectedTokenKind.ACCESS, tokens.accessToken, reveal))
            tokens.refreshToken?.let { add(describe(InspectedTokenKind.REFRESH, it, reveal)) }
            tokens.idToken?.let { add(describe(InspectedTokenKind.ID, it, reveal)) }
        }
        return TokenInspection(
            tokenType = tokens.tokenType,
            scope = tokens.scope,
            expiresAt = tokens.expiresAt,
            remaining = remaining,
            expired = remaining != null && !remaining.isPositive,
            tokens = entries
        )
    }

    fun decode(token: String): InspectedToken = describe(InspectedTokenKind.ACCESS, token, true)

    fun claim(token: String, name: String): String? {
        val claims = decode(token).claimsJson ?: return null
        val node = com.sk.devutils.util.http.HttpModelJson.mapper.readTree(claims)
        return node.get(name)?.takeIf { it.isValueNode }?.asText()
    }

    fun checkNonce(idToken: String?, sent: String?): NonceCheck? {
        if (sent == null) return null
        if (idToken == null) return NonceCheck.MISSING
        val actual = claim(idToken, "nonce") ?: return NonceCheck.MISSING
        return if (actual == sent) NonceCheck.MATCH else NonceCheck.MISMATCH
    }

    private fun describe(kind: InspectedTokenKind, token: String, reveal: Boolean): InspectedToken {
        val shown = if (reveal) token else SecretMasker.MASK
        if (!looksLikeJwt(token)) return InspectedToken(kind, shown, false, null, null)
        val report = try {
            codec.unwrap(token, UnwrapOptions(tokenType = TokenType.JWT))
        } catch (_: RuntimeException) {
            return InspectedToken(kind, shown, false, null, null)
        }
        val claims = report.claimsJson
        return InspectedToken(kind, shown, claims != null, report.jwsHeader, claims)
    }

    private fun looksLikeJwt(token: String): Boolean {
        val parts = token.split('.')
        return parts.size == JWS_PARTS && parts[0].isNotEmpty() && parts.all { part -> part.all { it.isLetterOrDigit() || it == '-' || it == '_' } }
    }

    private companion object {
        const val JWS_PARTS = 3
    }
}
