package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.StringWriter
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.cert.jcajce.JcaCRLStore
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cms.CMSAbsentContent
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter

internal object CrlExporter {
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val MAX_CERTIFICATES = 64
    private const val MAX_PEM_CHARS = 8 * 1024 * 1024
    private val outputs = listOf(CertificateDecoderTool.REPORT, CertificateDecoderTool.PKCS7_PEM, CertificateDecoderTool.PKCS7_DER, CertificateDecoderTool.HASH_DIRECTORY_ZIP)
    private const val BEGIN = "-----BEGIN CERTIFICATE-----"
    private const val END = "-----END CERTIFICATE-----"

    fun validate(request: UtilityRequest): List<UtilityFinding> = try {
        create(request)
        emptyList()
    } catch (failure: InputException) {
        listOf(UtilityFinding(failure.option, failure.message.orEmpty(), emptyList(), null))
    }

    fun run(request: UtilityRequest): UtilityResult = try {
        create(request)
    } catch (failure: InputException) {
        throw IllegalArgumentException(failure.message, failure)
    }

    private fun create(request: UtilityRequest): UtilityResult {
        checkCancelled(request)
        val mode = request.options[CertificateDecoderTool.CRL_OUTPUT] ?: CertificateDecoderTool.REPORT
        if (mode !in outputs) throw InputException(CertificateDecoderTool.CRL_OUTPUT, Messages.text("option.invalid.choice"))
        val findings = PkiDocumentInspector.validate(request, CertificateDecoderTool.CRL)
        if (findings.isNotEmpty()) throw InputException(findings.first().optionKey, findings.first().reason)
        val report = PkiDocumentInspector.run(request, CertificateDecoderTool.CRL)
        if (mode == CertificateDecoderTool.REPORT) return report
        checkCancelled(request)
        val crl = PkiDocumentInspector.crlForExport(request)
        val certificates = certificates(request)
        if (crl.encoded.size.toLong() + certificates.sumOf { it.encoded.size.toLong() } > MAX_BYTES) fail("limit")
        if (mode == CertificateDecoderTool.HASH_DIRECTORY_ZIP) {
            val output = try {
                HashDirectoryExporter.export(certificates, request.cancellation, crl)
            } catch (failure: IllegalArgumentException) {
                throw InputException(CertificateDecoderTool.CRL_OUTPUT, failure.message.orEmpty(), failure)
            }
            return report.copy(
                output = output,
                details = report.details + mapOf("certificateCount" to certificates.size.toString()),
                warnings = report.warnings + Messages.text("utility.certificate-decoder.warning.hashDirectoryCrl"),
                outputKind = OutputKind.BINARY,
                fileExtension = "zip",
                mediaType = "application/zip"
            )
        }
        val generator = CMSSignedDataGenerator()
        generator.addCRLs(JcaCRLStore(listOf(crl)))
        generator.addCertificates(JcaCertStore(certificates))
        val der = generator.generate(CMSAbsentContent()).toASN1Structure().getEncoded(ASN1Encoding.DER)
        if (der.size > MAX_BYTES) fail("limit")
        checkCancelled(request)
        val output = if (mode == CertificateDecoderTool.PKCS7_DER) der else {
            val writer = StringWriter()
            PemWriter(writer).use { it.writeObject(PemObject("PKCS7", der)) }
            writer.toString().toByteArray(request.charset)
        }
        return report.copy(
            output = output,
            details = report.details + mapOf("certificateCount" to certificates.size.toString()),
            warnings = report.warnings + text("warning"),
            outputKind = if (mode == CertificateDecoderTool.PKCS7_DER) OutputKind.BINARY else OutputKind.TEXT,
            fileExtension = if (mode == CertificateDecoderTool.PKCS7_DER) "p7b" else "pem",
            mediaType = if (mode == CertificateDecoderTool.PKCS7_DER) "application/pkcs7-mime" else "application/x-pem-file"
        )
    }

    private fun certificates(request: UtilityRequest): List<X509Certificate> {
        val input = request.options[CertificateDecoderTool.CRL_CERTIFICATES].orEmpty()
        if (input.length > MAX_PEM_CHARS) fail("limit")
        if (input.isBlank()) return emptyList()
        if (!onlyCertificateBlocks(input)) fail("certificates")
        val parsed = CertificateDecoderInputReader.read(input.toByteArray(Charsets.UTF_8), Charsets.UTF_8)
        if (parsed !is CertificateDecoderInput.Blocks || parsed.blocks.size > MAX_CERTIFICATES) fail("certificates")
        val factory = CertificateFactory.getInstance("X.509")
        return parsed.blocks.map { block ->
            checkCancelled(request)
            try {
                if (!ASN1Primitive.fromByteArray(block.der).getEncoded(ASN1Encoding.DER).contentEquals(block.der)) fail("certificates")
                factory.generateCertificate(ByteArrayInputStream(block.der)) as? X509Certificate ?: fail("certificates")
            } catch (failure: IOException) {
                throw InputException(CertificateDecoderTool.CRL_CERTIFICATES, text("certificates"), failure)
            } catch (failure: IllegalArgumentException) {
                throw InputException(CertificateDecoderTool.CRL_CERTIFICATES, text("certificates"), failure)
            } catch (failure: CertificateException) {
                throw InputException(CertificateDecoderTool.CRL_CERTIFICATES, text("certificates"), failure)
            }
        }
    }

    private fun onlyCertificateBlocks(input: String): Boolean {
        var index = 0
        while (index < input.length) {
            while (index < input.length && input[index].isWhitespace()) index++
            if (index == input.length) return true
            if (!input.startsWith(BEGIN, index)) return false
            val start = index + BEGIN.length
            val end = input.indexOf(END, start)
            if (end < 0 || start == end) return false
            for (position in start until end) {
                val char = input[position]
                if (!char.isWhitespace() && char !in 'A'..'Z' && char !in 'a'..'z' && char !in '0'..'9' &&
                    char != '+' && char != '/' && char != '='
                ) return false
            }
            index = end + END.length
        }
        return true
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
    }

    private fun fail(key: String): Nothing = throw InputException(CertificateDecoderTool.CRL_CERTIFICATES, text(key))

    private fun text(key: String) = Messages.text("utility.certificate-decoder.crlBundle.$key")

    private class InputException(val option: String?, message: String, cause: Throwable? = null) : Exception(message, cause)
}
