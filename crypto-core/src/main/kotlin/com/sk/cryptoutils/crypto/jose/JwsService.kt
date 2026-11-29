package com.sk.cryptoutils.crypto.jose

import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.JWSObject
import com.nimbusds.jose.JWSObjectJSON
import com.nimbusds.jose.JWSSigner
import com.nimbusds.jose.JWSVerifier
import com.nimbusds.jose.Payload
import com.nimbusds.jose.crypto.ECDSASigner
import com.nimbusds.jose.crypto.ECDSAVerifier
import com.nimbusds.jose.crypto.Ed25519Signer
import com.nimbusds.jose.crypto.Ed25519Verifier
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jose.crypto.MACVerifier
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.crypto.RSASSAVerifier
import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.jwk.OctetKeyPair
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.util.JSONObjectUtils
import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.KeyMaterial

enum class JwsFamily { HMAC, RSA, EC, EDWARDS }

enum class JwsSerialization { COMPACT, JSON_GENERAL, JSON_FLATTENED }

data class JwsHeaderParams(
    val keyId: String? = null,
    val type: String? = null,
    val contentType: String? = null
)

data class JwsSignRequest(
    val algorithmId: String,
    val payload: ByteArray,
    val header: JwsHeaderParams = JwsHeaderParams(),
    val serialization: JwsSerialization = JwsSerialization.COMPACT,
    val detached: Boolean = false,
    val base64Payload: Boolean = true
)

data class JwsVerifyRequest(
    val expectedAlgorithmId: String,
    val input: String,
    val detachedPayload: ByteArray? = null
)

data class JwsVerifyResult(
    val valid: Boolean,
    val headerJson: String,
    val payload: ByteArray,
    val headerAlgorithm: String?,
    val expectedAlgorithm: String,
    val algorithmMismatch: Boolean
)

class JwsService(private val converter: JwkConverter = JwkConverter()) {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    fun sign(request: JwsSignRequest, material: KeyMaterial): String {
        val algorithm = JWSAlgorithm.parse(request.algorithmId)
        val signer = signerFor(request.algorithmId, material)
        val header = buildHeader(algorithm, request.header, request.base64Payload)
        return when (request.serialization) {
            JwsSerialization.COMPACT -> signCompact(header, signer, request)
            JwsSerialization.JSON_GENERAL -> signJson(header, signer, request, general = true)
            JwsSerialization.JSON_FLATTENED -> signJson(header, signer, request, general = false)
        }
    }

    fun verify(request: JwsVerifyRequest, material: KeyMaterial): JwsVerifyResult {
        val input = request.input.trim()
        return if (input.startsWith("{")) verifyJson(request, material, input)
        else verifyCompact(request, material, input)
    }

    private fun signCompact(header: JWSHeader, signer: JWSSigner, request: JwsSignRequest): String {
        val jwsObject = JWSObject(header, Payload(request.payload))
        jwsObject.sign(signer)
        return jwsObject.serialize(request.detached)
    }

    private fun signJson(
        header: JWSHeader,
        signer: JWSSigner,
        request: JwsSignRequest,
        general: Boolean
    ): String {
        val jwsObject = JWSObjectJSON(Payload(request.payload))
        jwsObject.sign(header, signer)
        return if (general) jwsObject.serializeGeneral() else jwsObject.serializeFlattened()
    }

    private fun verifyCompact(
        request: JwsVerifyRequest,
        material: KeyMaterial,
        input: String
    ): JwsVerifyResult {
        val jwsObject = request.detachedPayload?.let { JWSObject.parse(input, Payload(it)) }
            ?: JWSObject.parse(input)
        val headerAlgorithm = jwsObject.header.algorithm?.name
        val headerJson = headerJson(jwsObject.header)
        val payload = jwsObject.payload?.toBytes() ?: ByteArray(0)
        if (headerAlgorithm != request.expectedAlgorithmId) {
            return mismatch(headerJson, payload, headerAlgorithm, request.expectedAlgorithmId)
        }
        val verifier = verifierFor(request.expectedAlgorithmId, material)
        val valid = jwsObject.verify(verifier)
        return JwsVerifyResult(valid, headerJson, payload, headerAlgorithm, request.expectedAlgorithmId, false)
    }

    private fun verifyJson(
        request: JwsVerifyRequest,
        material: KeyMaterial,
        input: String
    ): JwsVerifyResult {
        val jwsObject = JWSObjectJSON.parse(input)
        val payload = jwsObject.payload?.toBytes() ?: ByteArray(0)
        val signature = jwsObject.signatures.firstOrNull()
            ?: return mismatch("{}", payload, null, request.expectedAlgorithmId)
        val headerAlgorithm = signature.header.algorithm?.name
        val headerJson = headerJson(signature.header)
        if (headerAlgorithm != request.expectedAlgorithmId) {
            return mismatch(headerJson, payload, headerAlgorithm, request.expectedAlgorithmId)
        }
        val verifier = verifierFor(request.expectedAlgorithmId, material)
        val valid = signature.verify(verifier)
        return JwsVerifyResult(valid, headerJson, payload, headerAlgorithm, request.expectedAlgorithmId, false)
    }

    private fun mismatch(
        headerJson: String,
        payload: ByteArray,
        headerAlgorithm: String?,
        expectedAlgorithm: String
    ): JwsVerifyResult = JwsVerifyResult(
        valid = false,
        headerJson = headerJson,
        payload = payload,
        headerAlgorithm = headerAlgorithm,
        expectedAlgorithm = expectedAlgorithm,
        algorithmMismatch = true
    )

    private fun buildHeader(
        algorithm: JWSAlgorithm,
        header: JwsHeaderParams,
        base64Payload: Boolean
    ): JWSHeader {
        val builder = JWSHeader.Builder(algorithm)
        header.keyId?.takeIf { it.isNotBlank() }?.let { builder.keyID(it) }
        header.type?.takeIf { it.isNotBlank() }?.let { builder.type(JOSEObjectType(it)) }
        header.contentType?.takeIf { it.isNotBlank() }?.let { builder.contentType(it) }
        if (!base64Payload) {
            builder.base64URLEncodePayload(false)
            builder.criticalParams(setOf(B64_PARAM))
        }
        return builder.build()
    }

    private fun headerJson(header: JWSHeader): String =
        JSONObjectUtils.toJSONString(header.toJSONObject())

    private fun signerFor(algorithmId: String, material: KeyMaterial): JWSSigner =
        when (familyOf(algorithmId)) {
            JwsFamily.HMAC -> MACSigner(symmetricBytes(material))
            JwsFamily.RSA -> RSASSASigner(converter.toJwk(material) as RSAKey)
            JwsFamily.EC -> ECDSASigner(converter.toJwk(material) as ECKey)
            JwsFamily.EDWARDS -> Ed25519Signer(converter.toJwk(material) as OctetKeyPair)
        }

    private fun verifierFor(algorithmId: String, material: KeyMaterial): JWSVerifier =
        when (familyOf(algorithmId)) {
            JwsFamily.HMAC -> MACVerifier(symmetricBytes(material))
            JwsFamily.RSA -> RSASSAVerifier(converter.toJwk(material) as RSAKey)
            JwsFamily.EC -> ECDSAVerifier(converter.toJwk(material) as ECKey)
            JwsFamily.EDWARDS -> Ed25519Verifier((converter.toJwk(material) as OctetKeyPair).toPublicJWK())
        }

    private fun symmetricBytes(material: KeyMaterial): ByteArray =
        (material as? KeyMaterial.Symmetric)?.secret?.bytes
            ?: throw IllegalArgumentException("HMAC requires a symmetric key")

    companion object {
        const val B64_PARAM = "b64"

        fun familyOf(algorithmId: String): JwsFamily = when {
            algorithmId.startsWith("HS") -> JwsFamily.HMAC
            algorithmId.startsWith("RS") || algorithmId.startsWith("PS") -> JwsFamily.RSA
            algorithmId.startsWith("ES") -> JwsFamily.EC
            algorithmId == "EdDSA" -> JwsFamily.EDWARDS
            else -> throw IllegalArgumentException("Unknown JWS algorithm '$algorithmId'")
        }
    }
}
