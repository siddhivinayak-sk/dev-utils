package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.key.JwkParameters
import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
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

class JwkProvider(private val converter: JwkConverter = JwkConverter()) : OperationProvider {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    override val category: OperationCategory = OperationCategory.JWK

    override fun algorithms(): List<AlgorithmDescriptor> = listOf(
        descriptor(CONVERT, "JWK Key Format Conversion", requiresKey = true, convertSchema()),
        descriptor(THUMBPRINT, "JWK Thumbprint (RFC 7638)", requiresKey = true, hashSchema()),
        descriptor(LIST, "JWK Set Listing", requiresKey = false, hashSchema()),
        descriptor(OPENSSH, "OpenSSH Public Key Fingerprint", requiresKey = false, ParameterSchema.EMPTY)
    )

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        when (request.algorithmId) {
            CONVERT, THUMBPRINT -> {
                if (request.keyMaterial == null) {
                    findings.add(ValidationFinding("keyMaterial", "A key is required for this operation"))
                }
            }
            LIST, OPENSSH -> {
                if (request.input.isEmpty()) {
                    findings.add(ValidationFinding("input", "Input text is required for this operation"))
                }
            }
            else -> findings.add(ValidationFinding("algorithmId", "Unknown JWK operation '${request.algorithmId}'"))
        }
        if (request.algorithmId == CONVERT) {
            val target = request.parameters.choiceValue(TARGET_FORMAT)
            if (target != null && runCatching { KeyFormat.valueOf(target) }.isFailure) {
                findings.add(ValidationFinding(TARGET_FORMAT, "Unsupported target format '$target'", TARGET_CHOICES))
            }
        }
        return findings
    }

    override fun execute(request: OperationRequest): OperationResult {
        val findings = validate(request)
        if (findings.isNotEmpty()) {
            return OperationResult(ByteArray(0), Outcome.FAILED, findings.associate { it.field to it.reason })
        }
        return try {
            when (request.algorithmId) {
                CONVERT -> convert(request)
                THUMBPRINT -> thumbprint(request)
                LIST -> list(request)
                OPENSSH -> openssh(request)
                else -> OperationResult(ByteArray(0), Outcome.FAILED, mapOf("algorithmId" to "Unknown operation"))
            }
        } catch (error: Exception) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
    }

    private fun convert(request: OperationRequest): OperationResult {
        val target = request.parameters.choiceValue(TARGET_FORMAT)?.let { KeyFormat.valueOf(it) } ?: KeyFormat.JWK
        val publicOnly = request.parameters.boolValue(PUBLIC_ONLY) ?: false
        val params = jwkParameters(request)
        val result = converter.export(request.keyMaterial!!, target, params, publicOnly)
        return OperationResult(
            result.bytes,
            Outcome.SUCCEEDED,
            mapOf("format" to result.format.name, "textual" to result.textual.toString())
        )
    }

    private fun thumbprint(request: OperationRequest): OperationResult {
        val hash = hashOf(request)
        val value = converter.thumbprint(request.keyMaterial!!, hash)
        return OperationResult(
            value.toByteArray(StandardCharsets.UTF_8),
            Outcome.SUCCEEDED,
            mapOf("hash" to hash.jcaName, "thumbprint" to value)
        )
    }

    private fun list(request: OperationRequest): OperationResult {
        val hash = hashOf(request)
        val text = String(request.input, StandardCharsets.UTF_8)
        val summaries = converter.listJwkSet(converter.parseJwkSet(text), hash)
        val rendered = summaries.joinToString(System.lineSeparator()) { line(it) }
        val details = summaries.withIndex().associate { (index, summary) ->
            "key.$index" to line(summary)
        }
        return OperationResult(rendered.toByteArray(StandardCharsets.UTF_8), Outcome.SUCCEEDED, details)
    }

    private fun openssh(request: OperationRequest): OperationResult {
        val text = String(request.input, StandardCharsets.UTF_8)
        val fingerprint = converter.opensshFingerprint(text)
        return OperationResult(
            fingerprint.toByteArray(StandardCharsets.UTF_8),
            Outcome.SUCCEEDED,
            mapOf("fingerprint" to fingerprint)
        )
    }

    private fun jwkParameters(request: OperationRequest): JwkParameters = JwkParameters(
        kid = request.parameters.textValue(KID)?.takeIf { it.isNotBlank() },
        use = request.parameters.textValue(USE)?.takeIf { it.isNotBlank() },
        alg = request.parameters.textValue(ALG)?.takeIf { it.isNotBlank() },
        keyOps = request.parameters.textValue(KEY_OPS)
            ?.split(Regex("[,\\s]+"))
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()
    )

    private fun hashOf(request: OperationRequest): JwkThumbprintHash =
        request.parameters.choiceValue(HASH)?.let { JwkThumbprintHash.fromId(it) } ?: JwkThumbprintHash.SHA_256

    private fun line(summary: JwkSummary): String = buildString {
        append("kid=").append(summary.keyId ?: "-")
        append(" kty=").append(summary.keyType)
        append(" alg=").append(summary.algorithm ?: "-")
        append(" ").append(summary.sizeOrCurve)
        append(" thumbprint=").append(summary.thumbprint)
    }

    private fun descriptor(
        id: String,
        displayName: String,
        requiresKey: Boolean,
        schema: ParameterSchema
    ): AlgorithmDescriptor = AlgorithmDescriptor(
        id = id,
        displayName = displayName,
        category = OperationCategory.JWK,
        standardReference = "RFC 7517, RFC 7638",
        securityStatus = SecurityStatus.SECURE,
        keyRequirement = KeyRequirement(KeyKind.NONE, requiresKey),
        parameterSchema = schema,
        supportsDirection = false
    )

    private fun convertSchema(): ParameterSchema = ParameterSchema(
        listOf(
            ParameterDefinition(
                TARGET_FORMAT,
                "Target format",
                ParameterKind.CHOICE,
                required = true,
                defaultValue = ParameterValue.Choice(KeyFormat.JWK.name),
                choices = TARGET_CHOICES
            ),
            ParameterDefinition(PUBLIC_ONLY, "Public only", ParameterKind.BOOLEAN, required = false),
            ParameterDefinition(KID, "Key id (kid)", ParameterKind.TEXT, required = false),
            ParameterDefinition(USE, "Public key use (use)", ParameterKind.TEXT, required = false),
            ParameterDefinition(ALG, "Algorithm (alg)", ParameterKind.TEXT, required = false),
            ParameterDefinition(KEY_OPS, "Key operations (key_ops)", ParameterKind.TEXT, required = false)
        )
    )

    private fun hashSchema(): ParameterSchema = ParameterSchema(
        listOf(
            ParameterDefinition(
                HASH,
                "Thumbprint hash",
                ParameterKind.CHOICE,
                required = false,
                defaultValue = ParameterValue.Choice(JwkThumbprintHash.SHA_256.jcaName),
                choices = JwkThumbprintHash.entries.map { it.jcaName }
            )
        )
    )

    companion object {
        const val CONVERT = "jwk-convert"
        const val THUMBPRINT = "jwk-thumbprint"
        const val LIST = "jwk-set-list"
        const val OPENSSH = "openssh-fingerprint"

        private const val TARGET_FORMAT = "targetFormat"
        private const val PUBLIC_ONLY = "publicOnly"
        private const val KID = "kid"
        private const val USE = "use"
        private const val ALG = "alg"
        private const val KEY_OPS = "keyOps"
        private const val HASH = "hash"

        private val TARGET_CHOICES = listOf(
            KeyFormat.PEM.name,
            KeyFormat.DER.name,
            KeyFormat.JWK.name,
            KeyFormat.JWK_SET.name
        )
    }
}
