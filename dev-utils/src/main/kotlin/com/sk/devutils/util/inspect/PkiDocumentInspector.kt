package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.cert.CRLException
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509CRL
import java.util.Base64
import java.util.Locale
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.DefaultAlgorithmNameFinder
import org.bouncycastle.operator.DefaultSignatureNameFinder
import org.bouncycastle.operator.OperatorCreationException
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder
import org.bouncycastle.pkcs.PKCS10CertificationRequest
import org.bouncycastle.pkcs.PKCSException

internal object PkiDocumentInspector {
    private const val MAX_INPUT_BYTES = 4 * 1024 * 1024
    internal const val MAX_ENTRIES = 1000
    private val armor = Regex("""\A[ \t\r\n]*-----BEGIN ([A-Z0-9 ]+)-----[ \t\r\n]*([A-Za-z0-9+/=\r\n\t ]+?)[ \t\r\n]*-----END \1-----[ \t\r\n]*\z""")
    private val provider = BouncyCastleProvider()

    fun validate(request: UtilityRequest, type: String): List<UtilityFinding> =
        try {
            inspect(request, type)
            emptyList()
        } catch (failure: InspectionException) {
            listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), null))
        }

    fun run(request: UtilityRequest, type: String): UtilityResult =
        try {
            inspect(request, type)
        } catch (failure: InspectionException) {
            throw IllegalArgumentException(failure.message, failure)
        }

    private fun inspect(request: UtilityRequest, type: String): UtilityResult {
        checkCancelled(request)
        if (request.input.isEmpty()) fail("pki.error.empty")
        if (request.input.size > MAX_INPUT_BYTES) fail("pki.error.size")
        val (der, format) = readInput(request, type)
        return try {
            val parsed = ASN1Primitive.fromByteArray(der)
            if (!parsed.getEncoded(ASN1Encoding.DER).contentEquals(der)) fail("pki.error.der")
            when (type) {
                CertificateDecoderTool.CSR -> csr(PKCS10CertificationRequest(der), format, request)
                CertificateDecoderTool.CRL -> inspectCrl(parseCrl(der), format, request)
                else -> fail("pki.error.document")
            }
        } catch (failure: IOException) {
            fail("pki.error.document", failure)
        } catch (failure: IllegalArgumentException) {
            fail("pki.error.document", failure)
        } catch (failure: CertificateException) {
            fail("pki.error.document", failure)
        } catch (failure: CRLException) {
            fail("pki.error.document", failure)
        }
    }

    internal fun crlForExport(request: UtilityRequest): X509CRL = parseCrl(readInput(request, CertificateDecoderTool.CRL).first)

    internal fun csrForSigning(request: UtilityRequest): PKCS10CertificationRequest =
        PKCS10CertificationRequest(readInput(request, CertificateDecoderTool.CSR).first)

    private fun parseCrl(der: ByteArray): X509CRL =
        CertificateFactory.getInstance("X.509").generateCRL(ByteArrayInputStream(der)) as? X509CRL
            ?: fail("pki.error.document")

    private fun readInput(request: UtilityRequest, type: String): Pair<ByteArray, String> {
        if (request.input[0] == 0x30.toByte()) return request.input to "DER"
        val input = try {
            request.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(request.input)).toString()
        } catch (failure: CharacterCodingException) {
            fail("pki.error.pem", failure)
        }
        val match = armor.matchEntire(input) ?: fail("pki.error.pem")
        val labels = if (type == CertificateDecoderTool.CSR) {
            setOf("CERTIFICATE REQUEST", "NEW CERTIFICATE REQUEST")
        } else {
            setOf("X509 CRL")
        }
        if (match.groupValues[1] !in labels) fail("pki.error.label")
        val body = match.groupValues[2].filterNot { it == ' ' || it == '\t' || it == '\r' || it == '\n' }
        val der = try {
            Base64.getDecoder().decode(body)
        } catch (failure: IllegalArgumentException) {
            fail("pki.error.pem", failure)
        }
        return der to "PEM"
    }

    private fun csr(csr: PKCS10CertificationRequest, format: String, request: UtilityRequest): UtilityResult {
        checkCancelled(request)
        var verificationError: String? = null
        val valid = try {
            val verifier = JcaContentVerifierProviderBuilder().setProvider(provider).build(csr.subjectPublicKeyInfo)
            csr.isSignatureValid(verifier)
        } catch (failure: OperatorCreationException) {
            verificationError = failure.message ?: failure.javaClass.simpleName
            null
        } catch (failure: PKCSException) {
            verificationError = failure.message ?: failure.javaClass.simpleName
            null
        }
        val extensions = try {
            val requested = csr.requestedExtensions
            requested?.extensionOIDs?.map { oid ->
                oid.id + if (requested.getExtension(oid).isCritical) " (${text("pki.value.critical")})" else ""
            }.orEmpty()
        } catch (failure: IllegalStateException) {
            fail("pki.error.document", failure)
        }
        val signature = when (valid) {
            true -> text("pki.signature.valid")
            false -> text("pki.signature.invalid")
            null -> text("pki.signature.unavailable")
        }
        val rows = listOf(
            text("pki.field.format") to format,
            text("pki.field.subject") to csr.subject.toString(),
            text("pki.field.publicKeyAlgorithm") to
                "${DefaultAlgorithmNameFinder().getAlgorithmName(csr.subjectPublicKeyInfo.algorithm)} " +
                "(${csr.subjectPublicKeyInfo.algorithm.algorithm.id})",
            text("pki.field.signatureAlgorithm") to signatureAlgorithm(csr.signatureAlgorithm),
            text("pki.field.signature") to signature,
            text("pki.field.fingerprint") to fingerprint(csr.encoded),
            text("pki.field.extensions") to extensions.ifEmpty { listOf(text("pki.value.none")) }.joinToString(", ")
        )
        val warnings = mutableListOf(text("pki.warning.csrTrust"))
        if (valid == false) warnings += text("pki.warning.invalidSignature")
        if (verificationError != null) warnings += text("pki.warning.verificationUnavailable", verificationError)
        return result(rows, emptyList(), warnings, mapOf("documentType" to "CSR", "inputFormat" to format,
            "signatureValid" to (valid?.toString() ?: "unavailable")), request)
    }

    internal fun inspectCrl(crl: X509CRL, format: String, request: UtilityRequest, maxEntries: Int = MAX_ENTRIES): UtilityResult {
        val entries = crl.revokedCertificates.orEmpty().sortedBy { it.serialNumber }
        val rows = listOf(
            text("pki.field.format") to format,
            text("pki.field.issuer") to crl.issuerX500Principal.name,
            text("pki.field.thisUpdate") to crl.thisUpdate.toInstant().toString(),
            text("pki.field.nextUpdate") to (crl.nextUpdate?.toInstant()?.toString() ?: text("pki.value.none")),
            text("pki.field.signatureAlgorithm") to "${crl.sigAlgName} (${crl.sigAlgOID})",
            text("pki.field.fingerprint") to fingerprint(crl.encoded),
            text("pki.field.revokedCount") to entries.size.toString()
        )
        val displayed = entries.take(maxEntries).map { entry ->
            checkCancelled(request)
            val issuer = entry.certificateIssuer?.name ?: crl.issuerX500Principal.name
            text("pki.entry", entry.serialNumber.toString(16).uppercase(Locale.ROOT),
                entry.revocationDate.toInstant().toString(), entry.revocationReason?.name ?: text("pki.value.none"), issuer)
        }
        val warnings = mutableListOf(text("pki.warning.crlTrust"))
        if (entries.size > displayed.size) warnings += text("pki.warning.truncated", displayed.size.toString(), entries.size.toString())
        return result(rows, displayed, warnings, mapOf("documentType" to "CRL", "inputFormat" to format,
            "revokedCount" to entries.size.toString(), "displayedCount" to displayed.size.toString()), request)
    }

    private fun result(
        rows: List<Pair<String, String>>,
        entries: List<String>,
        warnings: List<String>,
        details: Map<String, String>,
        request: UtilityRequest
    ): UtilityResult {
        checkCancelled(request)
        val lines = rows.map { (name, value) -> "$name: $value" }.toMutableList()
        val groups = linkedMapOf(text("pki.group.document") to lines.toList())
        if (entries.isNotEmpty()) {
            lines += ""
            lines += text("pki.group.revoked")
            lines += entries
            groups[text("pki.group.revoked")] = entries
        }
        lines += ""
        lines += text("pki.group.warnings")
        lines += warnings
        groups[text("pki.group.warnings")] = warnings
        return UtilityResult(lines.joinToString("\n").toByteArray(request.charset), SyntaxStyle.NONE, details,
            warnings, PreviewModel.GroupedLists(groups))
    }

    private fun signatureAlgorithm(algorithm: org.bouncycastle.asn1.x509.AlgorithmIdentifier): String =
        "${DefaultSignatureNameFinder().getAlgorithmName(algorithm)} (${algorithm.algorithm.id})"

    private fun fingerprint(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(":") { "%02X".format(it.toInt() and 0xff) }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
    }

    private fun fail(key: String, cause: Throwable? = null): Nothing = throw InspectionException(text(key), cause)

    private fun text(key: String, vararg args: String): String =
        Messages.text("utility.certificate-decoder.$key", *args)

    private class InspectionException(message: String, cause: Throwable?) : Exception(message, cause)
}
