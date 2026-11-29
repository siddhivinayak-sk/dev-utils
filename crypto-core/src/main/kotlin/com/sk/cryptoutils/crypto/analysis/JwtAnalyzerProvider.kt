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
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding

private const val JWT_ANALYZER_ID = "jwt-analyzer"
private const val WORDLIST_PARAMETER = "wordlist"
private const val VARIANTS_PARAMETER = "generateVariants"
private const val PUBLIC_KEY_PARAMETER = "signerPublicKeyPem"

class JwtAnalyzerProvider(private val analyzer: JwtAnalyzer = JwtAnalyzer()) : OperationProvider {

    override val category: OperationCategory = OperationCategory.JWT_ANALYSIS

    override fun algorithms(): List<AlgorithmDescriptor> = descriptors

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        if (request.algorithmId != JWT_ANALYZER_ID) {
            findings += ValidationFinding(
                field = "algorithmId",
                reason = "Unknown analyzer '${request.algorithmId}'",
                allowedValues = listOf(JWT_ANALYZER_ID)
            )
            return findings
        }
        if (String(request.input, Charsets.UTF_8).trim().isEmpty()) {
            findings += ValidationFinding(
                field = "input",
                reason = "Enter a JWT to analyse"
            )
        }
        return findings
    }

    override fun execute(request: OperationRequest): OperationResult {
        val findings = validate(request)
        if (findings.isNotEmpty()) {
            return failure(findings.first().reason)
        }
        val analysisRequest = JwtAnalysisRequest(
            token = String(request.input, Charsets.UTF_8).trim(),
            wordlist = wordlistOf(request),
            generateVariants = request.parameters.boolValue(VARIANTS_PARAMETER) ?: false,
            signerPublicKeyPem = request.parameters.textValue(PUBLIC_KEY_PARAMETER)
        )
        val analysis = analyzer.analyze(analysisRequest, request.progress, request.cancellation)
        if (analysis.error != null) {
            return failure(analysis.error)
        }
        return result(analysis, request.cancellation.cancelled)
    }

    private fun wordlistOf(request: OperationRequest): List<String> =
        request.parameters.textValue(WORDLIST_PARAMETER)
            ?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toList()
            .orEmpty()

    private fun result(analysis: JwtAnalysis, cancelled: Boolean): OperationResult {
        val output = render(analysis).toByteArray(Charsets.UTF_8)
        val highCount = analysis.findings.count { it.severity == JwtSeverity.HIGH }
        val details = mapOf(
            "algorithm" to (analysis.algorithm ?: "none"),
            "findings" to analysis.findings.size.toString(),
            "high" to highCount.toString(),
            "wordlistTested" to (analysis.wordlist?.tested?.toString() ?: "0"),
            "secretFound" to (analysis.wordlist?.secret ?: "none"),
            "variants" to analysis.variants.count { it.token.isNotEmpty() }.toString()
        )
        val outcome = if (cancelled) Outcome.CANCELLED else Outcome.SUCCEEDED
        return OperationResult(output, outcome, details, listOf(AUTHORISED_TESTING_NOTICE))
    }

    private fun render(analysis: JwtAnalysis): String {
        val lines = mutableListOf(AUTHORISED_TESTING_NOTICE, "")
        lines += "Algorithm: ${analysis.algorithm ?: "none"}"
        lines += ""
        lines += renderFindings(analysis.findings)
        analysis.wordlist?.let {
            lines += ""
            lines += renderWordlist(it)
        }
        if (analysis.variants.isNotEmpty()) {
            lines += ""
            lines += renderVariants(analysis.variants)
        }
        return lines.joinToString("\n")
    }

    private fun renderFindings(findings: List<JwtFinding>): List<String> {
        if (findings.isEmpty()) {
            return listOf("Findings: none")
        }
        val lines = mutableListOf("Findings (${findings.size}):")
        findings.forEach { finding ->
            lines += "  [${finding.severity}] ${finding.title}"
            lines += "    ${finding.description}"
            lines += "    Remediation: ${finding.remediation}"
        }
        return lines
    }

    private fun renderWordlist(result: JwtWordlistResult): String {
        val header = "Wordlist test: ${result.tested} entries tested" +
            if (result.cancelled) " (cancelled)" else ""
        val outcome = result.secret?.let { "  Secret found: $it" }
            ?: "  No secret in the wordlist matched the signature"
        return "$header\n$outcome"
    }

    private fun renderVariants(variants: List<JwtVariant>): List<String> {
        val lines = mutableListOf("Test variants:")
        variants.forEach { variant ->
            lines += "  ${variant.label}: ${variant.note}"
            if (variant.token.isNotEmpty()) {
                lines += "    ${variant.token}"
            }
        }
        return lines
    }

    private fun failure(reason: String): OperationResult =
        OperationResult(ByteArray(0), Outcome.FAILED, mapOf("error" to reason))

    private val descriptors: List<AlgorithmDescriptor> = listOf(
        AlgorithmDescriptor(
            id = JWT_ANALYZER_ID,
            displayName = "JWT analyzer",
            category = OperationCategory.JWT_ANALYSIS,
            standardReference = "RFC 7519 (JWT), RFC 8725 (JWT best practices)",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema(
                listOf(
                    ParameterDefinition(
                        name = WORDLIST_PARAMETER,
                        displayName = "HMAC secret wordlist",
                        kind = ParameterKind.TEXT,
                        required = false,
                        description = "Newline-separated candidate secrets tested against HS256/384/512 tokens"
                    ),
                    ParameterDefinition(
                        name = VARIANTS_PARAMETER,
                        displayName = "Generate test variants",
                        kind = ParameterKind.BOOLEAN,
                        required = false,
                        defaultValue = ParameterValue.Bool(false),
                        description = "Generate authorised-testing alg=none and key-confusion variants"
                    ),
                    ParameterDefinition(
                        name = PUBLIC_KEY_PARAMETER,
                        displayName = "Signer public key (PEM)",
                        kind = ParameterKind.TEXT,
                        required = false,
                        description = "Public key used as the HMAC secret for the RS256-to-HS256 variant"
                    )
                )
            ),
            supportsDirection = false
        )
    )

    private companion object {
        const val AUTHORISED_TESTING_NOTICE =
            "Analyse only tokens you are authorised to test."
    }
}
