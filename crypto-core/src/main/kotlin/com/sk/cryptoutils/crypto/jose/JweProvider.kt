package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyKind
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
import com.nimbusds.jose.util.JSONObjectUtils
import java.nio.charset.StandardCharsets

class JweProvider(private val service: JweService = JweService()) : OperationProvider {

    override val category: OperationCategory = OperationCategory.JWE

    override fun algorithms(): List<AlgorithmDescriptor> = listOf(
        AlgorithmDescriptor(
            id = JWE,
            displayName = "JSON Web Encryption",
            category = OperationCategory.JWE,
            standardReference = "RFC 7516, RFC 7518",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement(KeyKind.NONE, keyRequired = true),
            parameterSchema = schema(),
            supportsDirection = true
        )
    )

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        if (request.algorithmId != JWE) {
            findings.add(ValidationFinding("algorithmId", "Unknown JWE operation '${request.algorithmId}'"))
            return findings
        }
        if (request.keyMaterial == null) {
            findings.add(ValidationFinding("keyMaterial", "A key is required for JWE operations"))
        }
        val alg = request.parameters.choiceValue(ALG)
        if (alg == null || alg !in JweService.KEY_MANAGEMENT) {
            findings.add(ValidationFinding(ALG, "A supported key management algorithm is required", JweService.KEY_MANAGEMENT))
        }
        val enc = request.parameters.choiceValue(ENC)
        if (enc == null || enc !in JweService.CONTENT_ENCRYPTION) {
            findings.add(ValidationFinding(ENC, "A supported content encryption algorithm is required", JweService.CONTENT_ENCRYPTION))
        }
        if (request.direction == OperationDirection.REVERSE && request.input.isEmpty()) {
            findings.add(ValidationFinding("input", "A serialized JWE is required to decrypt"))
        }
        parseCustomHeaders(request)?.let {
            findings.add(ValidationFinding(HEADERS, it))
        }
        return findings
    }

    override fun execute(request: OperationRequest): OperationResult {
        val findings = validate(request)
        if (findings.isNotEmpty()) {
            return OperationResult(ByteArray(0), Outcome.FAILED, findings.associate { it.field to it.reason })
        }
        return try {
            if (request.direction == OperationDirection.REVERSE) decrypt(request) else encrypt(request)
        } catch (error: JweAlgMismatch) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                mapOf(
                    "headerAlg" to error.headerAlg,
                    "headerEnc" to error.headerEnc,
                    "expectedAlg" to error.expectedAlg,
                    "expectedEnc" to error.expectedEnc,
                    "error" to (error.message ?: "JWE header mismatch")
                )
            )
        } catch (error: JwePbes2TooHigh) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                mapOf("pbes2Count" to error.count.toString(), "error" to (error.message ?: "PBES2 count too high"))
            )
        } catch (error: JweIntegrityFailure) {
            OperationResult(
                ByteArray(0),
                Outcome.INTEGRITY_FAILURE,
                mapOf("error" to (error.message ?: "Integrity check failed"))
            )
        } catch (error: Exception) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
    }

    private fun encrypt(request: OperationRequest): OperationResult {
        val encryptRequest = JweEncryptRequest(
            keyManagement = request.parameters.choiceValue(ALG)!!,
            contentEncryption = request.parameters.choiceValue(ENC)!!,
            serialization = serializationOf(request),
            header = headerOptions(request),
            pbes2SaltLength = request.parameters.integerValue(PBES2_SALT)?.toInt() ?: DEFAULT_SALT_LENGTH,
            pbes2Count = request.parameters.integerValue(PBES2_COUNT)?.toInt() ?: DEFAULT_PBES2_COUNT,
            payload = request.input
        )
        val serialized = service.encrypt(request.keyMaterial!!, encryptRequest)
        return OperationResult(
            serialized.toByteArray(StandardCharsets.UTF_8),
            Outcome.SUCCEEDED,
            mapOf(
                "alg" to encryptRequest.keyManagement,
                "enc" to encryptRequest.contentEncryption,
                "serialization" to encryptRequest.serialization.name
            )
        )
    }

    private fun decrypt(request: OperationRequest): OperationResult {
        val input = String(request.input, StandardCharsets.UTF_8)
        val (keyManagement, contentEncryption) = if (request.parameters.boolValue(DETECT_FROM_HEADER) == true) {
            service.headerAlgorithms(input)
        } else {
            request.parameters.choiceValue(ALG)!! to request.parameters.choiceValue(ENC)!!
        }
        val decryptRequest = JweDecryptRequest(
            keyManagement = keyManagement,
            contentEncryption = contentEncryption,
            maxPbes2Count = JweService.MAX_PBES2_COUNT,
            input = input
        )
        val result = service.decrypt(request.keyMaterial!!, decryptRequest)
        return OperationResult(
            result.payload,
            Outcome.SUCCEEDED,
            mapOf(
                "alg" to decryptRequest.keyManagement,
                "enc" to decryptRequest.contentEncryption,
                "protectedHeader" to result.protectedHeader
            )
        )
    }

    private fun headerOptions(request: OperationRequest): JweHeaderOptions = JweHeaderOptions(
        keyId = request.parameters.textValue(KID)?.takeIf { it.isNotBlank() },
        type = request.parameters.textValue(TYP)?.takeIf { it.isNotBlank() },
        contentType = request.parameters.textValue(CTY)?.takeIf { it.isNotBlank() },
        compression = request.parameters.choiceValue(ZIP)?.takeIf { it != ZIP_NONE },
        custom = customHeaders(request)
    )

    private fun customHeaders(request: OperationRequest): Map<String, Any?> {
        val text = request.parameters.textValue(HEADERS)?.takeIf { it.isNotBlank() } ?: return emptyMap()
        return JSONObjectUtils.parse(text)
    }

    private fun parseCustomHeaders(request: OperationRequest): String? {
        val text = request.parameters.textValue(HEADERS)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { JSONObjectUtils.parse(text) }.exceptionOrNull()?.let { "Custom headers must be valid JSON" }
    }

    private fun serializationOf(request: OperationRequest): JweSerialization {
        val value = request.parameters.choiceValue(SERIALIZATION) ?: return JweSerialization.COMPACT
        return runCatching { JweSerialization.valueOf(value) }.getOrDefault(JweSerialization.COMPACT)
    }

    private fun schema(): ParameterSchema = ParameterSchema(
        listOf(
            ParameterDefinition(
                ALG,
                "Key management (alg)",
                ParameterKind.CHOICE,
                required = true,
                defaultValue = ParameterValue.Choice("RSA-OAEP-256"),
                choices = JweService.KEY_MANAGEMENT
            ),
            ParameterDefinition(
                ENC,
                "Content encryption (enc)",
                ParameterKind.CHOICE,
                required = true,
                defaultValue = ParameterValue.Choice("A256GCM"),
                choices = JweService.CONTENT_ENCRYPTION
            ),
            ParameterDefinition(
                SERIALIZATION,
                "Serialization",
                ParameterKind.CHOICE,
                required = false,
                defaultValue = ParameterValue.Choice(JweSerialization.COMPACT.name),
                choices = JweSerialization.entries.map { it.name }
            ),
            ParameterDefinition(
                DETECT_FROM_HEADER,
                "Use alg and enc from the token header",
                ParameterKind.BOOLEAN,
                required = false,
                defaultValue = ParameterValue.Bool(false),
                direction = OperationDirection.REVERSE
            ),
            ParameterDefinition(KID, "Key id (kid)", ParameterKind.TEXT, required = false),
            ParameterDefinition(TYP, "Type (typ)", ParameterKind.TEXT, required = false),
            ParameterDefinition(CTY, "Content type (cty)", ParameterKind.TEXT, required = false),
            ParameterDefinition(
                ZIP,
                "Compression (zip)",
                ParameterKind.CHOICE,
                required = false,
                defaultValue = ParameterValue.Choice(ZIP_NONE),
                choices = listOf(ZIP_NONE, "DEF")
            ),
            ParameterDefinition(HEADERS, "Custom headers (JSON)", ParameterKind.TEXT, required = false),
            ParameterDefinition(
                PBES2_SALT,
                "PBES2 salt length",
                ParameterKind.INTEGER,
                required = false,
                defaultValue = ParameterValue.Integer(DEFAULT_SALT_LENGTH.toLong()),
                minimum = 8
            ),
            ParameterDefinition(
                PBES2_COUNT,
                "PBES2 iteration count",
                ParameterKind.INTEGER,
                required = false,
                defaultValue = ParameterValue.Integer(DEFAULT_PBES2_COUNT.toLong()),
                minimum = 1000,
                maximum = JweService.MAX_PBES2_COUNT.toLong()
            )
        )
    )

    companion object {
        const val JWE = "jwe"

        private const val ALG = "alg"
        private const val ENC = "enc"
        private const val SERIALIZATION = "serialization"
        private const val KID = "kid"
        private const val TYP = "typ"
        private const val CTY = "cty"
        private const val ZIP = "zip"
        private const val HEADERS = "headers"
        private const val PBES2_SALT = "pbes2SaltLength"
        private const val PBES2_COUNT = "pbes2Count"
        const val DETECT_FROM_HEADER = "detectFromHeader"
        private const val ZIP_NONE = "NONE"
        private const val DEFAULT_SALT_LENGTH = 16
        private const val DEFAULT_PBES2_COUNT = 10000
    }
}
