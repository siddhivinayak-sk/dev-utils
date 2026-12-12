package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.StringWriter
import java.security.cert.CRLException
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509CRL
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter

internal object Pkcs7CrlInspector {
    private const val MAX_INPUT_BYTES = 4 * 1024 * 1024
    private const val MAX_TEXT_BYTES = 8 * 1024 * 1024
    private const val MAX_CERTIFICATES = 64
    private const val MAX_CRLS = 32
    private const val MAX_NAME_BYTES = 4096
    private const val MAX_OUTPUT_BYTES = 8 * 1024 * 1024
    private val outputs = listOf(CertificateDecoderTool.REPORT, CertificateDecoderTool.EXPORT_PEM, CertificateDecoderTool.EXPORT_DER)

    fun validate(request: UtilityRequest): List<UtilityFinding> = try {
        inspect(request)
        emptyList()
    } catch (failure: InputException) {
        listOf(UtilityFinding(failure.option, failure.message.orEmpty(), emptyList(), null))
    }

    fun run(request: UtilityRequest): UtilityResult = try {
        inspect(request)
    } catch (failure: InputException) {
        throw IllegalArgumentException(failure.message, failure)
    }

    private fun inspect(request: UtilityRequest): UtilityResult {
        checkCancelled(request)
        val mode = request.options[CertificateDecoderTool.PKCS7_CRL_OUTPUT] ?: CertificateDecoderTool.REPORT
        if (mode !in outputs) fail("option.invalid.choice", CertificateDecoderTool.PKCS7_CRL_OUTPUT, absolute = true)
        if (request.input.size > MAX_TEXT_BYTES) fail("pkcs7Crl.error.size")
        val input = when (val parsed = CertificateDecoderInputReader.read(request.input, request.charset)) {
            is CertificateDecoderInput.Invalid -> throw InputException(null, parsed.reason)
            is CertificateDecoderInput.Blocks -> parsed
        }
        if (input.blocks.size != 1 || input.skippedLabels.isNotEmpty()) fail("pkcs7Crl.error.single")
        val bytes = input.blocks.single().der
        if (bytes.size > MAX_INPUT_BYTES) fail("pkcs7Crl.error.size")
        if (!CertificateDecoderInputReader.hasPkcs7Header(bytes)) fail("pkcs7Crl.error.container")
        val certificateCount = CertificateDecoderInputReader.pkcs7CertificateCount(bytes)
            ?: fail("pkcs7Crl.error.container")
        if (certificateCount > MAX_CERTIFICATES) fail("pkcs7Crl.error.certificates")
        val crls = readCrls(bytes, request)
        if (crls.isEmpty()) fail("pkcs7Crl.error.empty")
        if (mode == CertificateDecoderTool.EXPORT_DER && crls.size != 1) {
            fail("pkcs7Crl.error.der", CertificateDecoderTool.PKCS7_CRL_OUTPUT)
        }
        var remainingEntries = PkiDocumentInspector.MAX_ENTRIES
        val reports = crls.map { crl ->
            checkCancelled(request)
            checkNames(crl, request)
            val report = PkiDocumentInspector.inspectCrl(crl, input.format.name, request, remainingEntries)
            remainingEntries -= report.details.getValue("displayedCount").toInt()
            report
        }
        val warnings = listOf(text("pkcs7Crl.warning")) + reports.flatMap { it.warnings }.distinct()
        val groups = linkedMapOf<String, List<String>>()
        reports.forEachIndexed { index, report ->
            val preview = report.preview as PreviewModel.GroupedLists
            preview.groups.forEach { (heading, rows) -> groups[text("pkcs7Crl.group", (index + 1).toString(), heading)] = rows }
        }
        val output = when (mode) {
            CertificateDecoderTool.EXPORT_DER -> crls.single().encoded
            CertificateDecoderTool.EXPORT_PEM -> {
                val writer = StringWriter()
                PemWriter(writer).use { pem ->
                    crls.forEach {
                        checkCancelled(request)
                        pem.writeObject(PemObject("X509 CRL", it.encoded))
                    }
                }
                writer.toString().toByteArray(request.charset)
            }
            else -> reports.mapIndexed { index, result ->
                text("pkcs7Crl.heading", (index + 1).toString()) + "\n" + result.output.toString(request.charset)
            }.joinToString("\n\n").toByteArray(request.charset)
        }
        if (output.size > MAX_OUTPUT_BYTES) fail("pkcs7Crl.error.output")
        checkCancelled(request)
        return UtilityResult(
            output, SyntaxStyle.NONE, mapOf("documentType" to CertificateDecoderTool.PKCS7_CRLS, "crlCount" to crls.size.toString()),
            warnings, PreviewModel.GroupedLists(groups),
            outputKind = if (mode == CertificateDecoderTool.EXPORT_DER) OutputKind.BINARY else OutputKind.TEXT,
            fileExtension = when (mode) { CertificateDecoderTool.EXPORT_DER -> "crl"; CertificateDecoderTool.EXPORT_PEM -> "pem"; else -> null },
            mediaType = when (mode) { CertificateDecoderTool.EXPORT_DER -> "application/pkix-crl"; CertificateDecoderTool.EXPORT_PEM -> "application/x-pem-file"; else -> null }
        )
    }

    private fun readCrls(bytes: ByteArray, request: UtilityRequest): List<X509CRL> {
        return try {
            val content = ContentInfo.getInstance(ASN1Primitive.fromByteArray(bytes))
            val entries = SignedData.getInstance(content.content).crLs ?: return emptyList()
            if (entries.size() > MAX_CRLS) fail("pkcs7Crl.error.count")
            val factory = CertificateFactory.getInstance("X.509")
            (0 until entries.size()).map { index ->
                checkCancelled(request)
                val entry = entries.getObjectAt(index).toASN1Primitive()
                if (entry !is ASN1Sequence) fail("pkcs7Crl.error.unsupported")
                factory.generateCRL(ByteArrayInputStream(entry.getEncoded(ASN1Encoding.DER))) as? X509CRL
                    ?: fail("pkcs7Crl.error.container")
            }
        } catch (failure: IOException) {
            throw InputException(null, text("pkcs7Crl.error.container"), failure)
        } catch (failure: IllegalArgumentException) {
            throw InputException(null, text("pkcs7Crl.error.container"), failure)
        } catch (failure: CertificateException) {
            throw InputException(null, text("pkcs7Crl.error.container"), failure)
        } catch (failure: CRLException) {
            throw InputException(null, text("pkcs7Crl.error.container"), failure)
        }
    }

    private fun checkNames(crl: X509CRL, request: UtilityRequest) {
        if (crl.issuerX500Principal.encoded.size > MAX_NAME_BYTES) fail("pkcs7Crl.error.name")
        crl.revokedCertificates.orEmpty().forEach { entry ->
            checkCancelled(request)
            if ((entry.certificateIssuer?.encoded?.size ?: 0) > MAX_NAME_BYTES) fail("pkcs7Crl.error.name")
        }
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
    }

    private fun text(key: String, vararg args: String) = Messages.text("utility.certificate-decoder.$key", *args)

    private fun fail(key: String, option: String? = null, absolute: Boolean = false): Nothing =
        throw InputException(option, if (absolute) Messages.text(key) else text(key))

    private class InputException(val option: String?, message: String, cause: Throwable? = null) : Exception(message, cause)
}
