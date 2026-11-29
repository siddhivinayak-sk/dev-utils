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

private const val CERTIFICATE_VIEWER_ID = "certificate-viewer"
private const val FORMAT_PARAMETER = "format"
private const val PASSWORD_PARAMETER = "password"

class CertificateViewerProvider(
    private val viewer: CertificateViewer = CertificateViewer()
) : OperationProvider {

    override val category: OperationCategory = OperationCategory.CERTIFICATE

    override fun algorithms(): List<AlgorithmDescriptor> = descriptors

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        if (request.algorithmId != CERTIFICATE_VIEWER_ID) {
            findings += ValidationFinding(
                field = "algorithmId",
                reason = "Unknown viewer '${request.algorithmId}'",
                allowedValues = listOf(CERTIFICATE_VIEWER_ID)
            )
            return findings
        }
        if (request.input.isEmpty()) {
            findings += ValidationFinding(
                field = "input",
                reason = "Load a certificate or certificate chain to inspect"
            )
        }
        val format = request.parameters.choiceValue(FORMAT_PARAMETER)
        if (format != null && resolveFormat(format) == null) {
            findings += ValidationFinding(
                field = FORMAT_PARAMETER,
                reason = "Unsupported certificate format '$format'",
                allowedValues = CertificateSourceFormat.entries.map { it.name }
            )
        }
        return findings
    }

    override fun execute(request: OperationRequest): OperationResult {
        val findings = validate(request)
        if (findings.isNotEmpty()) {
            return failure(findings.first().reason)
        }
        val format = resolveFormat(request.parameters.choiceValue(FORMAT_PARAMETER))
            ?: CertificateSourceFormat.AUTO
        val password = request.parameters.textValue(PASSWORD_PARAMETER)
            ?.takeIf { it.isNotEmpty() }
            ?.toCharArray()
        return try {
            val report = viewer.parse(request.input, password, format)
            success(report)
        } catch (error: Exception) {
            failure(error.message ?: "Unable to parse the supplied certificate data")
        }
    }

    private fun success(report: CertificateReport): OperationResult {
        val output = render(report).toByteArray(Charsets.UTF_8)
        val expired = report.certificates.count { it.validity.state == ValidityState.EXPIRED }
        val brokenLinks = report.chainLinks.count { !it.verified }
        val details = mapOf(
            "sourceFormat" to report.sourceFormat.name,
            "certificates" to report.certificates.size.toString(),
            "chainLinks" to report.chainLinks.size.toString(),
            "expired" to expired.toString(),
            "brokenLinks" to brokenLinks.toString()
        )
        return OperationResult(output, Outcome.SUCCEEDED, details)
    }

    private fun render(report: CertificateReport): String {
        val sections = report.certificates.map { renderCertificate(it) }
        val chain = renderChain(report.chainLinks)
        return (sections + chain).filter { it.isNotEmpty() }.joinToString("\n\n")
    }

    private fun renderCertificate(details: CertificateDetails): String {
        val lines = mutableListOf(
            "Certificate #${details.index + 1}${if (details.selfSigned) " (self-signed)" else ""}",
            "  Subject: ${details.subject}",
            "  Issuer: ${details.issuer}",
            "  Serial: ${details.serialNumber}",
            "  Validity: ${details.notBefore} to ${details.notAfter}",
            "  Status: ${renderValidity(details.validity)}",
            "  Public key: ${details.publicKeyAlgorithm} ${details.publicKeySize}".trimEnd(),
            "  Signature algorithm: ${details.signatureAlgorithm}",
            "  SHA-1 fingerprint: ${details.fingerprintSha1}",
            "  SHA-256 fingerprint: ${details.fingerprintSha256}"
        )
        lines += renderExtensions(details.extensions)
        return lines.joinToString("\n")
    }

    private fun renderValidity(validity: ValidityStatus): String = when (validity.state) {
        ValidityState.VALID -> "Valid, ${validity.remainingDays} day(s) remaining"
        ValidityState.EXPIRED -> "Expired ${validity.elapsedDays} day(s) ago"
        ValidityState.NOT_YET_VALID -> "Not yet valid, ${validity.remainingDays} day(s) until it starts"
    }

    private fun renderExtensions(extensions: CertificateExtensions): List<String> {
        val lines = mutableListOf("  Extensions:")
        lines += "    Subject Alternative Name: ${renderList(extensions.subjectAlternativeNames)}"
        lines += "    Key Usage: ${renderList(extensions.keyUsage)}"
        lines += "    Extended Key Usage: ${renderList(extensions.extendedKeyUsage)}"
        lines += "    Basic Constraints: ${extensions.basicConstraints ?: "(none)"}"
        lines += "    Authority Key Identifier: ${extensions.authorityKeyIdentifier ?: "(none)"}"
        lines += "    Subject Key Identifier: ${extensions.subjectKeyIdentifier ?: "(none)"}"
        return lines
    }

    private fun renderChain(links: List<ChainLink>): String {
        if (links.isEmpty()) {
            return ""
        }
        val lines = mutableListOf("Chain verification:")
        links.forEach { link ->
            val marker = if (link.verified) "OK" else "FAILED"
            lines += "  [#${link.subjectIndex + 1} -> #${link.issuerIndex + 1}] $marker: ${link.detail}"
        }
        return lines.joinToString("\n")
    }

    private fun renderList(values: List<String>): String =
        if (values.isEmpty()) "(none)" else values.joinToString(", ")

    private fun resolveFormat(name: String?): CertificateSourceFormat? {
        if (name == null) {
            return null
        }
        return CertificateSourceFormat.entries.firstOrNull { it.name == name }
    }

    private fun failure(reason: String): OperationResult =
        OperationResult(ByteArray(0), Outcome.FAILED, mapOf("error" to reason))

    private val descriptors: List<AlgorithmDescriptor> = listOf(
        AlgorithmDescriptor(
            id = CERTIFICATE_VIEWER_ID,
            displayName = "X.509 certificate viewer",
            category = OperationCategory.CERTIFICATE,
            standardReference = "RFC 5280 (X.509), PKCS#12",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema(
                listOf(
                    ParameterDefinition(
                        name = FORMAT_PARAMETER,
                        displayName = "Source format",
                        kind = ParameterKind.CHOICE,
                        required = false,
                        defaultValue = ParameterValue.Choice(CertificateSourceFormat.AUTO.name),
                        choices = CertificateSourceFormat.entries.map { it.name },
                        description = "Format of the loaded certificate data"
                    ),
                    ParameterDefinition(
                        name = PASSWORD_PARAMETER,
                        displayName = "Keystore password",
                        kind = ParameterKind.TEXT,
                        required = false,
                        description = "Password used to open a PKCS#12 keystore"
                    )
                )
            ),
            supportsDirection = false
        )
    )
}
