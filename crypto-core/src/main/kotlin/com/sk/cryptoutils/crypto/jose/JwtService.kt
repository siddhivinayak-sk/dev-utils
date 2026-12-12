package com.sk.cryptoutils.crypto.jose

import com.nimbusds.jose.JOSEObject
import com.nimbusds.jose.JWEObject
import com.nimbusds.jose.JWSObject
import com.nimbusds.jose.PlainObject
import com.nimbusds.jose.util.JSONObjectUtils
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.PlainJWT
import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import java.nio.charset.StandardCharsets
import java.util.Date

enum class JwtMode { SIGNED, ENCRYPTED, NESTED, UNSECURED }

enum class JwtTimeMode { ABSOLUTE, OFFSET }

data class JwtTimeSpec(val mode: JwtTimeMode, val value: Long)

data class JwtClaims(
    val issuer: String? = null,
    val subject: String? = null,
    val audience: List<String> = emptyList(),
    val expiration: JwtTimeSpec? = null,
    val notBefore: JwtTimeSpec? = null,
    val issuedAt: JwtTimeSpec? = null,
    val jwtId: String? = null,
    val customJson: String? = null,
    val bodyJson: String? = null
)

data class JwtCreateRequest(
    val mode: JwtMode,
    val claims: JwtClaims,
    val signAlgorithm: String? = null,
    val keyManagement: String? = null,
    val contentEncryption: String? = null,
    val keyId: String? = null,
    val nowEpochSeconds: Long = System.currentTimeMillis() / 1000,
    val includeNestedContentType: Boolean = true
)

data class JwtValidateRequest(
    val mode: JwtMode,
    val token: String,
    val signAlgorithm: String? = null,
    val keyManagement: String? = null,
    val contentEncryption: String? = null,
    val expectedIssuer: String? = null,
    val expectedAudience: String? = null,
    val clockSkewSeconds: Long = 0,
    val nowEpochSeconds: Long = System.currentTimeMillis() / 1000,
    val detectFromHeader: Boolean = false
)

data class JwtCheck(val name: String, val passed: Boolean, val reason: String)

data class JwtValidateResult(
    val checks: List<JwtCheck>,
    val headerJson: String,
    val claimsJson: String,
    val valid: Boolean,
    val mode: JwtMode? = null,
    val signatureVerified: Boolean = true
)

class JwtService(
    private val jwsService: JwsService = JwsService(),
    private val jweService: JweService = JweService()
) {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    fun create(request: JwtCreateRequest, signingKey: KeyMaterial?, encryptionKey: KeyMaterial?): String {
        val claimsSet = buildClaims(request.claims, request.nowEpochSeconds)
        return when (request.mode) {
            JwtMode.UNSECURED -> PlainJWT(claimsSet).serialize()
            JwtMode.SIGNED -> signClaims(request, claimsSet, signingKey)
            JwtMode.ENCRYPTED -> encryptPayload(request, claimsBytes(claimsSet), encryptionKey, nested = false)
            JwtMode.NESTED -> {
                val inner = signClaims(request, claimsSet, signingKey)
                encryptPayload(request, inner.toByteArray(StandardCharsets.UTF_8), encryptionKey, nested = true)
            }
        }
    }

    fun validate(request: JwtValidateRequest, signingKey: KeyMaterial?, encryptionKey: KeyMaterial?): JwtValidateResult {
        val token = request.token.trim()
        val mode = if (request.detectFromHeader) detectMode(token) else request.mode
        val result = when (mode) {
            JwtMode.UNSECURED -> validateUnsecured(request, token, trusted = request.mode == JwtMode.UNSECURED)
            JwtMode.SIGNED -> validateSigned(request, token, signingKey)
            JwtMode.ENCRYPTED -> validateEncrypted(request, token, encryptionKey)
            JwtMode.NESTED -> validateNested(request, token, signingKey, encryptionKey)
        }
        return result.copy(mode = mode)
    }

    fun detectMode(token: String): JwtMode = when (val parsed = JOSEObject.parse(token.trim())) {
        is PlainObject -> JwtMode.UNSECURED
        is JWSObject -> JwtMode.SIGNED
        is JWEObject -> if (parsed.header.contentType.equals(TYPE_JWT, ignoreCase = true)) JwtMode.NESTED else JwtMode.ENCRYPTED
        else -> throw IllegalArgumentException("The token is not a compact JWS, JWE, or unsecured JWT")
    }

    private fun signClaims(request: JwtCreateRequest, claimsSet: JWTClaimsSet, signingKey: KeyMaterial?): String {
        val algorithm = requireNotNull(request.signAlgorithm) { "A sign algorithm is required" }
        val key = requireNotNull(signingKey) { "A signing key is required" }
        val signRequest = JwsSignRequest(
            algorithmId = algorithm,
            payload = claimsBytes(claimsSet),
            header = JwsHeaderParams(keyId = request.keyId, type = TYPE_JWT)
        )
        return jwsService.sign(signRequest, key)
    }

    private fun encryptPayload(
        request: JwtCreateRequest,
        payload: ByteArray,
        encryptionKey: KeyMaterial?,
        nested: Boolean
    ): String {
        val keyManagement = requireNotNull(request.keyManagement) { "A key management algorithm is required" }
        val contentEncryption = requireNotNull(request.contentEncryption) { "A content encryption algorithm is required" }
        val key = requireNotNull(encryptionKey) { "An encryption key is required" }
        val header = JweHeaderOptions(
            keyId = request.keyId,
            type = TYPE_JWT,
            contentType = if (nested && request.includeNestedContentType) TYPE_JWT else null
        )
        val encryptRequest = JweEncryptRequest(
            keyManagement = keyManagement,
            contentEncryption = contentEncryption,
            serialization = JweSerialization.COMPACT,
            header = header,
            pbes2SaltLength = DEFAULT_SALT_LENGTH,
            pbes2Count = DEFAULT_PBES2_COUNT,
            payload = payload
        )
        return jweService.encrypt(key, encryptRequest)
    }

    private fun validateSigned(request: JwtValidateRequest, token: String, signingKey: KeyMaterial?): JwtValidateResult {
        if (signingKey == null) return decodeSigned(request, token)
        val algorithm = signAlgorithmOf(request, token)
        val result = jwsService.verify(JwsVerifyRequest(algorithm, token), signingKey)
        val signatureCheck = signatureCheck(result)
        val claimsJson = String(result.payload, StandardCharsets.UTF_8)
        return assemble(request, signatureCheck, result.headerJson, claimsJson)
    }

    private fun decodeSigned(request: JwtValidateRequest, token: String): JwtValidateResult {
        val jws = JWSObject.parse(token)
        val headerJson = JSONObjectUtils.toJSONString(jws.header.toJSONObject())
        val claimsJson = jws.payload?.toString().orEmpty()
        val check = JwtCheck(CHECK_SIGNATURE, false, NOT_VERIFIED_REASON)
        return assemble(request, check, headerJson, claimsJson).copy(signatureVerified = false)
    }

    private fun signAlgorithmOf(request: JwtValidateRequest, token: String): String =
        if (request.detectFromHeader) {
            JWSObject.parse(token).header.algorithm.name
        } else {
            requireNotNull(request.signAlgorithm) { "A sign algorithm is required" }
        }

    private fun encryptionOf(request: JwtValidateRequest, token: String): Pair<String, String> {
        if (request.detectFromHeader) return jweService.headerAlgorithms(token)
        val keyManagement = requireNotNull(request.keyManagement) { "A key management algorithm is required" }
        val contentEncryption = requireNotNull(request.contentEncryption) { "A content encryption algorithm is required" }
        return keyManagement to contentEncryption
    }

    private fun validateEncrypted(request: JwtValidateRequest, token: String, encryptionKey: KeyMaterial?): JwtValidateResult {
        val (keyManagement, contentEncryption) = encryptionOf(request, token)
        val key = requireNotNull(encryptionKey) { "An encryption key is required" }
        val decrypted = jweService.decrypt(
            key,
            JweDecryptRequest(keyManagement, contentEncryption, JweService.MAX_PBES2_COUNT, token)
        )
        val check = JwtCheck(CHECK_SIGNATURE, true, "Token decrypted successfully")
        val claimsJson = String(decrypted.payload, StandardCharsets.UTF_8)
        return assemble(request, check, decrypted.protectedHeader, claimsJson)
    }

    private fun validateNested(
        request: JwtValidateRequest,
        token: String,
        signingKey: KeyMaterial?,
        encryptionKey: KeyMaterial?
    ): JwtValidateResult {
        val (keyManagement, contentEncryption) = encryptionOf(request, token)
        val encKey = requireNotNull(encryptionKey) { "An encryption key is required" }
        val sigKey = requireNotNull(signingKey) { "A signing key is required" }
        val decrypted = jweService.decrypt(
            encKey,
            JweDecryptRequest(keyManagement, contentEncryption, JweService.MAX_PBES2_COUNT, token)
        )
        val inner = String(decrypted.payload, StandardCharsets.UTF_8).trim()
        val algorithm = signAlgorithmOf(request, inner)
        val result = jwsService.verify(JwsVerifyRequest(algorithm, inner), sigKey)
        val signatureCheck = signatureCheck(result)
        val claimsJson = String(result.payload, StandardCharsets.UTF_8)
        return assemble(request, signatureCheck, result.headerJson, claimsJson)
    }

    private fun validateUnsecured(request: JwtValidateRequest, token: String, trusted: Boolean): JwtValidateResult {
        val plain = PlainJWT.parse(token)
        val headerJson = JSONObjectUtils.toJSONString(plain.header.toJSONObject())
        val claimsJson = plain.jwtClaimsSet.toString()
        val check = if (trusted) {
            JwtCheck(CHECK_SIGNATURE, true, "Unsecured token (alg=none); no signature to verify")
        } else {
            JwtCheck(CHECK_SIGNATURE, false, "The token header says alg=none, so the token has no signature to verify")
        }
        return assemble(request, check, headerJson, claimsJson)
    }

    private fun assemble(
        request: JwtValidateRequest,
        signatureCheck: JwtCheck,
        headerJson: String,
        claimsJson: String
    ): JwtValidateResult {
        val claimsSet = parseClaims(claimsJson)
        val checks = mutableListOf(signatureCheck)
        checks.add(expiryCheck(claimsSet, request))
        checks.add(notBeforeCheck(claimsSet, request))
        checks.add(issuerCheck(claimsSet, request))
        checks.add(audienceCheck(claimsSet, request))
        return JwtValidateResult(checks, headerJson, claimsJson, checks.all { it.passed })
    }

    private fun signatureCheck(result: JwsVerifyResult): JwtCheck = when {
        result.algorithmMismatch -> JwtCheck(
            CHECK_SIGNATURE,
            false,
            "Header algorithm ${result.headerAlgorithm ?: "-"} does not match expected ${result.expectedAlgorithm}"
        )
        result.valid -> JwtCheck(CHECK_SIGNATURE, true, "Signature verified")
        else -> JwtCheck(CHECK_SIGNATURE, false, "Signature verification failed")
    }

    private fun expiryCheck(claimsSet: JWTClaimsSet, request: JwtValidateRequest): JwtCheck {
        val expiry = claimsSet.expirationTime ?: return JwtCheck(CHECK_EXPIRY, true, "No exp claim present")
        val expirySeconds = expiry.time / 1000
        val passed = request.nowEpochSeconds <= expirySeconds + request.clockSkewSeconds
        val reason = if (passed) "Token has not expired" else "Token expired at ${isoTime(expiry)}"
        return JwtCheck(CHECK_EXPIRY, passed, reason)
    }

    private fun notBeforeCheck(claimsSet: JWTClaimsSet, request: JwtValidateRequest): JwtCheck {
        val notBefore = claimsSet.notBeforeTime ?: return JwtCheck(CHECK_NOT_BEFORE, true, "No nbf claim present")
        val notBeforeSeconds = notBefore.time / 1000
        val passed = request.nowEpochSeconds + request.clockSkewSeconds >= notBeforeSeconds
        val reason = if (passed) "Token is active" else "Token not valid before ${isoTime(notBefore)}"
        return JwtCheck(CHECK_NOT_BEFORE, passed, reason)
    }

    private fun issuerCheck(claimsSet: JWTClaimsSet, request: JwtValidateRequest): JwtCheck {
        val expected = request.expectedIssuer?.takeIf { it.isNotBlank() }
            ?: return JwtCheck(CHECK_ISSUER, true, "No expected issuer configured")
        val actual = claimsSet.issuer
        val passed = actual == expected
        val reason = if (passed) "Issuer matches" else "Issuer '${actual ?: "-"}' does not match expected '$expected'"
        return JwtCheck(CHECK_ISSUER, passed, reason)
    }

    private fun audienceCheck(claimsSet: JWTClaimsSet, request: JwtValidateRequest): JwtCheck {
        val expected = request.expectedAudience?.takeIf { it.isNotBlank() }
            ?: return JwtCheck(CHECK_AUDIENCE, true, "No expected audience configured")
        val actual = claimsSet.audience ?: emptyList()
        val passed = actual.contains(expected)
        val reason = if (passed) "Audience matches" else "Audience $actual does not contain expected '$expected'"
        return JwtCheck(CHECK_AUDIENCE, passed, reason)
    }

    private fun buildClaims(claims: JwtClaims, now: Long): JWTClaimsSet {
        val builder = JWTClaimsSet.Builder()
        applyCustomClaims(builder, claims.bodyJson)
        claims.issuer?.takeIf { it.isNotBlank() }?.let { builder.issuer(it) }
        claims.subject?.takeIf { it.isNotBlank() }?.let { builder.subject(it) }
        if (claims.audience.isNotEmpty()) builder.audience(claims.audience)
        claims.jwtId?.takeIf { it.isNotBlank() }?.let { builder.jwtID(it) }
        claims.expiration?.let { builder.expirationTime(resolveTime(it, now)) }
        claims.notBefore?.let { builder.notBeforeTime(resolveTime(it, now)) }
        claims.issuedAt?.let { builder.issueTime(resolveTime(it, now)) }
        applyCustomClaims(builder, claims.customJson)
        return builder.build()
    }

    private fun applyCustomClaims(builder: JWTClaimsSet.Builder, customJson: String?) {
        val text = customJson?.takeIf { it.isNotBlank() } ?: return
        val parsed = JSONObjectUtils.parse(text)
        parsed.forEach { (key, value) -> builder.claim(key, value) }
    }

    private fun resolveTime(spec: JwtTimeSpec, now: Long): Date = when (spec.mode) {
        JwtTimeMode.ABSOLUTE -> Date(spec.value * 1000)
        JwtTimeMode.OFFSET -> Date((now + spec.value) * 1000)
    }

    private fun claimsBytes(claimsSet: JWTClaimsSet): ByteArray =
        claimsSet.toString().toByteArray(StandardCharsets.UTF_8)

    private fun parseClaims(claimsJson: String): JWTClaimsSet =
        if (claimsJson.isBlank()) JWTClaimsSet.Builder().build() else JWTClaimsSet.parse(claimsJson)

    private fun isoTime(date: Date): String = date.toInstant().toString()

    companion object {
        const val TYPE_JWT = "JWT"
        const val CHECK_SIGNATURE = "signature"
        const val CHECK_EXPIRY = "expiry"
        const val CHECK_NOT_BEFORE = "notBefore"
        const val CHECK_ISSUER = "issuer"
        const val CHECK_AUDIENCE = "audience"

        val SIGN_ALGORITHMS: List<String> = listOf(
            "HS256", "HS384", "HS512",
            "RS256", "RS384", "RS512",
            "PS256", "PS384", "PS512",
            "ES256", "ES256K", "ES384", "ES512",
            "EdDSA"
        )

        const val NOT_VERIFIED_REASON = "Not verified: no key was provided, so the token was only decoded"

        private const val DEFAULT_SALT_LENGTH = 16
        private const val DEFAULT_PBES2_COUNT = 10000
    }
}
