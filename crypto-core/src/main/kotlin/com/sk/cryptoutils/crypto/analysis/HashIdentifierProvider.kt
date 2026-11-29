package com.sk.cryptoutils.crypto.analysis

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding

private const val HASH_IDENTIFIER_ID = "hash-identifier"
private const val PLAINTEXT_PARAMETER = "plaintext"

class HashIdentifierProvider : OperationProvider {

    override val category: OperationCategory = OperationCategory.HASH_ID

    override fun algorithms(): List<AlgorithmDescriptor> = descriptors

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        if (request.algorithmId != HASH_IDENTIFIER_ID) {
            findings += ValidationFinding(
                field = "algorithmId",
                reason = "Unknown identifier '${request.algorithmId}'",
                allowedValues = listOf(HASH_IDENTIFIER_ID)
            )
            return findings
        }
        if (String(request.input, Charsets.UTF_8).trim().isEmpty()) {
            findings += ValidationFinding(
                field = "input",
                reason = "Enter a hash string to identify"
            )
        }
        return findings
    }

    override fun execute(request: OperationRequest): OperationResult {
        val findings = validate(request)
        if (findings.isNotEmpty()) {
            return failure(findings.first().reason)
        }
        val hash = String(request.input, Charsets.UTF_8).trim()
        val plaintext = request.parameters.textValue(PLAINTEXT_PARAMETER)?.takeIf { it.isNotEmpty() }
        val identification = HashIdentifier.identify(hash, plaintext)
        return success(identification)
    }

    private fun success(identification: HashIdentification): OperationResult {
        val output = render(identification).toByteArray(Charsets.UTF_8)
        val matched = identification.candidates.count { it.digestMatches == true }
        val details = mapOf(
            "charset" to identification.charset,
            "length" to identification.length.toString(),
            "candidates" to identification.candidates.size.toString(),
            "topCandidate" to (identification.candidates.firstOrNull()?.name ?: "none"),
            "plaintextMatches" to matched.toString()
        )
        return OperationResult(output, Outcome.SUCCEEDED, details)
    }

    private fun render(identification: HashIdentification): String {
        if (identification.candidates.isEmpty()) {
            return "No candidate algorithms recognised for the entered string."
        }
        val header = "${identification.candidates.size} candidate(s) for a " +
            "${identification.length}-character ${identification.charset} string:"
        val lines = identification.candidates.mapIndexed { index, candidate ->
            val match = when (candidate.digestMatches) {
                true -> " [matches plaintext digest]"
                false -> " [no digest match]"
                null -> ""
            }
            "${index + 1}. ${candidate.name} [${candidate.group}] - " +
                "${candidate.confidence}% - ${candidate.matchingRule}$match"
        }
        return (listOf(header, "") + lines).joinToString("\n")
    }

    private fun failure(reason: String): OperationResult =
        OperationResult(ByteArray(0), Outcome.FAILED, mapOf("error" to reason))

    private val descriptors: List<AlgorithmDescriptor> = listOf(
        AlgorithmDescriptor(
            id = HASH_IDENTIFIER_ID,
            displayName = "Hash identifier",
            category = OperationCategory.HASH_ID,
            standardReference = "Length, charset, and encoded-format heuristics",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema(
                listOf(
                    ParameterDefinition(
                        name = PLAINTEXT_PARAMETER,
                        displayName = "Known plaintext",
                        kind = ParameterKind.TEXT,
                        required = false,
                        description = "Optional plaintext to confirm candidates by digest match"
                    )
                )
            ),
            supportsDirection = false
        )
    )
}
