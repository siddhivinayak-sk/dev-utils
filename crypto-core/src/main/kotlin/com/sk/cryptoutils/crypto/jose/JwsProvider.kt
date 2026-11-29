package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import java.nio.charset.StandardCharsets

class JwsProvider(private val service: JwsService = JwsService()) : OperationProvider {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    override val category: OperationCategory = OperationCategory.JWS

    override fun algorithms(): List<AlgorithmDescriptor> = ALGORITHMS.map { descriptor(it) }

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        val algorithm = find(request.algorithmId)
        if (algorithm == null) {
            findings.add(ValidationFinding("algorithmId", "Unknown JWS algorithm '${request.algorithmId}'"))
            return findings
        }
        validateKeyPresence(algorithm, request, findings)
        validateHmacKeyLength(algorithm, request, findings)
        validateSerialization(request, findings)
        return findings
    }

    private fun validateSerialization(
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        if (detachedOf(request) && serializationOf(request) != JwsSerialization.COMPACT) {
            findings.add(
                ValidationFinding(
                    PARAM_DETACHED,
                    "Detached payload is only supported with compact serialization"
                )
            )
        }
    }

    override fun execute(request: OperationRequest): OperationResult {
        val findings = validate(request)
        if (findings.isNotEmpty()) {
            return OperationResult(ByteArray(0), Outcome.FAILED, findings.associate { it.field to it.reason })
        }
        return try {
            if (request.direction == OperationDirection.FORWARD) {
                sign(request)
            } else {
                verify(request)
            }
        } catch (error: Exception) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
    }

    private fun sign(request: OperationRequest): OperationResult {
        val signRequest = JwsSignRequest(
            algorithmId = request.algorithmId,
            payload = request.input,
            header = headerParams(request),
            serialization = serializationOf(request),
            detached = detachedOf(request),
            base64Payload = base64Of(request)
        )
        val serialized = service.sign(signRequest, request.keyMaterial!!)
        return OperationResult(
            serialized.toByteArray(StandardCharsets.UTF_8),
            Outcome.SUCCEEDED,
            mapOf(
                "algorithm" to request.algorithmId,
                "serialization" to signRequest.serialization.name,
                "detached" to signRequest.detached.toString(),
                "b64" to signRequest.base64Payload.toString()
            )
        )
    }

    private fun verify(request: OperationRequest): OperationResult {
        val input = String(request.input, StandardCharsets.UTF_8).trim()
        val verifyRequest = JwsVerifyRequest(
            expectedAlgorithmId = request.algorithmId,
            input = input,
            detachedPayload = request.additionalData?.takeIf { it.isNotEmpty() }
        )
        val result = service.verify(verifyRequest, request.keyMaterial!!)
        val details = buildMap {
            put("algorithm", request.algorithmId)
            put("result", if (result.valid) "Valid" else "Invalid")
            put("header", result.headerJson)
            if (result.algorithmMismatch) {
                put("expectedAlgorithm", result.expectedAlgorithm)
                put("headerAlgorithm", result.headerAlgorithm ?: "-")
            }
        }
        return OperationResult(
            if (result.valid) result.payload else ByteArray(0),
            if (result.valid) Outcome.SUCCEEDED else Outcome.INTEGRITY_FAILURE,
            details
        )
    }

    private fun headerParams(request: OperationRequest): JwsHeaderParams = JwsHeaderParams(
        keyId = request.parameters.textValue(PARAM_KID),
        type = request.parameters.textValue(PARAM_TYP),
        contentType = request.parameters.textValue(PARAM_CTY)
    )

    private fun serializationOf(request: OperationRequest): JwsSerialization {
        val value = request.parameters.choiceValue(PARAM_SERIALIZATION) ?: return JwsSerialization.COMPACT
        return runCatching { JwsSerialization.valueOf(value) }.getOrDefault(JwsSerialization.COMPACT)
    }

    private fun detachedOf(request: OperationRequest): Boolean =
        request.parameters.boolValue(PARAM_DETACHED) ?: false

    private fun base64Of(request: OperationRequest): Boolean =
        request.parameters.boolValue(PARAM_B64) ?: true

    private fun validateKeyPresence(
        algorithm: JwsAlgorithm,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        val material = request.keyMaterial
        if (material == null) {
            findings.add(ValidationFinding("keyMaterial", "A key is required for JWS operations"))
            return
        }
        if (algorithm.family == JwsFamily.HMAC) {
            if (material !is KeyMaterial.Symmetric) {
                findings.add(ValidationFinding("keyMaterial", "HMAC requires a symmetric key"))
            }
            return
        }
        if (request.direction == OperationDirection.FORWARD) {
            val hasPrivate = when (material) {
                is KeyMaterial.PrivateOnly, is KeyMaterial.Pair -> true
                is KeyMaterial.Certificate -> material.privateKey != null
                else -> false
            }
            if (!hasPrivate) {
                findings.add(ValidationFinding("keyMaterial", "Signing requires a private key"))
            }
        } else {
            val hasPublic = when (material) {
                is KeyMaterial.PublicOnly, is KeyMaterial.Pair -> true
                is KeyMaterial.Certificate -> material.chain.isNotEmpty()
                else -> false
            }
            if (!hasPublic) {
                findings.add(ValidationFinding("keyMaterial", "Verification requires a public key"))
            }
        }
    }

    private fun validateHmacKeyLength(
        algorithm: JwsAlgorithm,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        if (algorithm.family != JwsFamily.HMAC) {
            return
        }
        val symmetric = request.keyMaterial as? KeyMaterial.Symmetric ?: return
        if (symmetric.bitLength < algorithm.minimumBitLength) {
            findings.add(
                ValidationFinding(
                    "keyMaterial",
                    "HMAC key for ${algorithm.id} must be at least ${algorithm.minimumBitLength} bits"
                )
            )
        }
    }

    private fun descriptor(algorithm: JwsAlgorithm): AlgorithmDescriptor = AlgorithmDescriptor(
        id = algorithm.id,
        displayName = algorithm.id,
        category = OperationCategory.JWS,
        standardReference = algorithm.reference,
        securityStatus = SecurityStatus.SECURE,
        keyRequirement = keyRequirement(algorithm),
        parameterSchema = SCHEMA,
        supportsDirection = true
    )

    private fun keyRequirement(algorithm: JwsAlgorithm): KeyRequirement = when (algorithm.family) {
        JwsFamily.HMAC -> KeyRequirement(KeyKind.SYMMETRIC, true, minimumBitLength = algorithm.minimumBitLength)
        JwsFamily.RSA -> KeyRequirement(KeyKind.RSA, true)
        JwsFamily.EC -> KeyRequirement(KeyKind.EC, true)
        JwsFamily.EDWARDS -> KeyRequirement(KeyKind.EDWARDS, true)
    }

    private fun find(algorithmId: String): JwsAlgorithm? = ALGORITHMS.find { it.id == algorithmId }

    private data class JwsAlgorithm(
        val id: String,
        val family: JwsFamily,
        val reference: String,
        val minimumBitLength: Int = 0
    )

    companion object {
        const val PARAM_KID = "kid"
        const val PARAM_TYP = "typ"
        const val PARAM_CTY = "cty"
        const val PARAM_SERIALIZATION = "serialization"
        const val PARAM_DETACHED = "detached"
        const val PARAM_B64 = "b64"

        private val SCHEMA = ParameterSchema(
            listOf(
                ParameterDefinition(PARAM_KID, "Key id (kid)", ParameterKind.TEXT, required = false),
                ParameterDefinition(PARAM_TYP, "Type (typ)", ParameterKind.TEXT, required = false),
                ParameterDefinition(PARAM_CTY, "Content type (cty)", ParameterKind.TEXT, required = false),
                ParameterDefinition(
                    PARAM_SERIALIZATION,
                    "Serialization",
                    ParameterKind.CHOICE,
                    required = false,
                    defaultValue = ParameterValue.Choice(JwsSerialization.COMPACT.name),
                    choices = JwsSerialization.entries.map { it.name }
                ),
                ParameterDefinition(
                    PARAM_DETACHED,
                    "Detached payload",
                    ParameterKind.BOOLEAN,
                    required = false,
                    defaultValue = ParameterValue.Bool(false)
                ),
                ParameterDefinition(
                    PARAM_B64,
                    "Base64url payload (b64)",
                    ParameterKind.BOOLEAN,
                    required = false,
                    defaultValue = ParameterValue.Bool(true)
                )
            )
        )

        private val ALGORITHMS = listOf(
            JwsAlgorithm("HS256", JwsFamily.HMAC, "RFC 7518", 256),
            JwsAlgorithm("HS384", JwsFamily.HMAC, "RFC 7518", 384),
            JwsAlgorithm("HS512", JwsFamily.HMAC, "RFC 7518", 512),
            JwsAlgorithm("RS256", JwsFamily.RSA, "RFC 7518"),
            JwsAlgorithm("RS384", JwsFamily.RSA, "RFC 7518"),
            JwsAlgorithm("RS512", JwsFamily.RSA, "RFC 7518"),
            JwsAlgorithm("PS256", JwsFamily.RSA, "RFC 7518"),
            JwsAlgorithm("PS384", JwsFamily.RSA, "RFC 7518"),
            JwsAlgorithm("PS512", JwsFamily.RSA, "RFC 7518"),
            JwsAlgorithm("ES256", JwsFamily.EC, "RFC 7518"),
            JwsAlgorithm("ES256K", JwsFamily.EC, "RFC 8812"),
            JwsAlgorithm("ES384", JwsFamily.EC, "RFC 7518"),
            JwsAlgorithm("ES512", JwsFamily.EC, "RFC 7518"),
            JwsAlgorithm("EdDSA", JwsFamily.EDWARDS, "RFC 8037")
        )
    }
}
