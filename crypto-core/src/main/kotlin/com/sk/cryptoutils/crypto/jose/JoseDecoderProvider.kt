package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import java.nio.charset.StandardCharsets

class JoseDecoderProvider(private val decoder: JoseDecoder = JoseDecoder()) : OperationProvider {

    override val category: OperationCategory = OperationCategory.JOSE_DECODE

    override fun algorithms(): List<AlgorithmDescriptor> = listOf(
        AlgorithmDescriptor(
            id = ALGORITHM_ID,
            displayName = "JOSE Decoder",
            category = OperationCategory.JOSE_DECODE,
            standardReference = "RFC 7515, RFC 7516, RFC 7519",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema.EMPTY,
            supportsDirection = false
        )
    )

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        if (request.algorithmId != ALGORITHM_ID) {
            return listOf(ValidationFinding("algorithmId", "Unknown decoder '${request.algorithmId}'"))
        }
        if (request.input.isEmpty()) {
            return listOf(ValidationFinding("input", "Enter a JOSE object to decode"))
        }
        return emptyList()
    }

    override fun execute(request: OperationRequest): OperationResult {
        val findings = validate(request)
        if (findings.isNotEmpty()) {
            return OperationResult(ByteArray(0), Outcome.FAILED, findings.associate { it.field to it.reason })
        }
        val text = String(request.input, StandardCharsets.UTF_8)
        return when (val result = decoder.decode(text)) {
            is JoseDecodeResult.Success -> success(result.decoding)
            is JoseDecodeResult.Malformed -> OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                mapOf("segment" to result.segment, "reason" to result.reason)
            )
        }
    }

    private fun success(decoding: JoseDecoding): OperationResult {
        val report = buildReport(decoding)
        return OperationResult(
            report.toByteArray(StandardCharsets.UTF_8),
            Outcome.SUCCEEDED,
            details(decoding)
        )
    }

    private fun details(decoding: JoseDecoding): Map<String, String> = buildMap {
        put("type", decoding.kind.name)
        put("serialization", decoding.serialization.name)
        decoding.algorithm?.let { put("alg", it) }
        decoding.encryption?.let { put("enc", it) }
        decoding.keyId?.let { put("kid", it) }
    }

    private fun buildReport(decoding: JoseDecoding): String {
        val builder = StringBuilder()
        builder.append("Type: ").append(label(decoding.kind))
        builder.append(" (").append(serialization(decoding.serialization)).append(")\n")
        decoding.algorithm?.let { builder.append("Algorithm (alg): ").append(it).append('\n') }
        decoding.encryption?.let { builder.append("Encryption (enc): ").append(it).append('\n') }
        decoding.keyId?.let { builder.append("Key ID (kid): ").append(it).append('\n') }
        appendHeader(builder, decoding)
        appendPayload(builder, decoding)
        appendClaimTimes(builder, decoding)
        appendSegments(builder, decoding)
        appendSignature(builder, decoding)
        return builder.toString().trimEnd()
    }

    private fun appendHeader(builder: StringBuilder, decoding: JoseDecoding) {
        val title = if (decoding.kind == JoseKind.JWE) "Protected Header" else "Header"
        builder.append('\n').append(title).append(":\n").append(decoding.headerJson).append('\n')
    }

    private fun appendPayload(builder: StringBuilder, decoding: JoseDecoding) {
        val payload = decoding.payloadText ?: return
        builder.append("\nPayload:\n").append(payload).append('\n')
    }

    private fun appendClaimTimes(builder: StringBuilder, decoding: JoseDecoding) {
        if (decoding.claimTimes.isEmpty()) {
            return
        }
        builder.append("\nClaim timestamps:\n")
        for (claim in decoding.claimTimes) {
            builder.append("  ").append(claim.claim).append(": ")
                .append(claim.isoTimestamp).append(" (").append(claim.relative).append(")\n")
        }
    }

    private fun appendSegments(builder: StringBuilder, decoding: JoseDecoding) {
        if (decoding.segments.isEmpty()) {
            return
        }
        builder.append("\nSegments:\n")
        for (segment in decoding.segments) {
            builder.append("  ").append(segment.name).append(": ")
                .append(segment.byteLength).append(" bytes\n")
        }
    }

    private fun appendSignature(builder: StringBuilder, decoding: JoseDecoding) {
        val base64Url = decoding.signatureBase64Url ?: return
        builder.append("\nSignature (Base64URL):\n").append(base64Url).append('\n')
        decoding.signatureHex?.let { builder.append("Signature (Hex):\n").append(it).append('\n') }
    }

    private fun label(kind: JoseKind): String = when (kind) {
        JoseKind.JWS -> "JWS"
        JoseKind.JWE -> "JWE"
        JoseKind.UNSECURED_JWT -> "Unsecured JWT"
    }

    private fun serialization(kind: JoseSerializationKind): String = when (kind) {
        JoseSerializationKind.COMPACT -> "Compact"
        JoseSerializationKind.JSON -> "JSON"
    }

    companion object {
        const val ALGORITHM_ID = "jose-decode"
    }
}
