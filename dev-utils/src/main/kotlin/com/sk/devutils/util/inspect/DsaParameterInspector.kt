package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.key.DsaDomainConsistency
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import java.math.BigInteger
import java.io.StringWriter
import java.util.concurrent.CancellationException
import java.util.concurrent.Semaphore
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.pkcs.DHParameter
import org.bouncycastle.asn1.x9.DomainParameters
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter

internal object DsaParameterInspector {
    private const val MAX_BITS = 8192
    private val checking = Semaphore(1)
    private data class Parameters(val p: BigInteger, val q: BigInteger, val g: BigInteger)

    fun validate(request: UtilityRequest): List<UtilityFinding> {
        val output = request.options[CertificateDecoderTool.DSA_OUTPUT] ?: CertificateDecoderTool.REPORT
        if (output !in outputs) {
            return listOf(UtilityFinding(CertificateDecoderTool.DSA_OUTPUT, Messages.text("option.invalid.choice"), outputs, null))
        }
        return try {
            val parameters = parse(request)
            require(output == CertificateDecoderTool.REPORT ||
                parameters.g > BigInteger.ONE && parameters.g < parameters.p.subtract(BigInteger.ONE)) { text("generator") }
            emptyList()
        } catch (failure: IllegalArgumentException) {
            listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), null))
        }
    }

    fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val parameters = parse(request)
        val output = request.options[CertificateDecoderTool.DSA_OUTPUT] ?: CertificateDecoderTool.REPORT
        val rows = mutableListOf(
            text("field.modulusBits") to parameters.p.bitLength().toString(),
            text("field.subgroupBits") to parameters.q.bitLength().toString(),
            text("field.p") to parameters.p.toString(16),
            text("field.q") to parameters.q.toString(16),
            text("field.g") to parameters.g.toString(16)
        )
        val details = mutableMapOf("bits" to parameters.p.bitLength().toString(), "subgroupBits" to parameters.q.bitLength().toString())
        var verdict: Verdict? = null
        if (request.options[CertificateDecoderTool.DSA_DOMAIN_CHECK] == "true") {
            verdict = checkDomain(parameters.p, parameters.q, parameters.g, request)
            details["domainCheck"] = if (verdict.valid) "pass" else "fail"
            rows += text("field.check") to if (verdict.valid) text("pass") else text("fail")
            verdict.reason?.let { rows += text("field.reason") to it }
        }

        cancelled(request)
        if (output != CertificateDecoderTool.REPORT) {
            require(verdict?.valid != false) { verdict?.reason ?: text("input") }
            require(parameters.g > BigInteger.ONE && parameters.g < parameters.p.subtract(BigInteger.ONE)) { text("generator") }
            val x942 = output == CertificateDecoderTool.DSA_DHX_PEM || output == CertificateDecoderTool.DSA_DHX_DER
            val pem = output == CertificateDecoderTool.DSA_DH_PEM || output == CertificateDecoderTool.DSA_DHX_PEM
            val der = if (x942) DomainParameters(parameters.p, parameters.g, parameters.q, null, null).encoded
                else DHParameter(parameters.p, parameters.g, 0).encoded
            val bytes = if (pem) {
                val writer = StringWriter()
                PemWriter(writer).use { it.writeObject(PemObject(if (x942) "X9.42 DH PARAMETERS" else "DH PARAMETERS", der)) }
                writer.toString().toByteArray(Charsets.US_ASCII)
            } else der
            cancelled(request)
            return UtilityResult(
                bytes, SyntaxStyle.NONE, details,
                listOf(text(if (verdict == null) "warning.unchecked" else "warning.checked"), text(if (x942) "warning.dhx" else "warning.dh")),
                PreviewModel.KeyValueTable(rows),
                if (pem) OutputKind.TEXT else OutputKind.BINARY,
                if (pem) "pem" else "der",
                if (pem) "application/x-pem-file" else "application/octet-stream",
                verdict
            )
        }
        return UtilityResult(
            rows.joinToString("\n") { "${it.first}: ${it.second}" }.toByteArray(request.charset),
            SyntaxStyle.NONE, details, listOf(text(if (verdict == null) "warning.unchecked" else "warning.checked")),
            PreviewModel.KeyValueTable(rows), verdict = verdict
        )
    }

    fun checkDomain(p: BigInteger, q: BigInteger, g: BigInteger, request: UtilityRequest): Verdict {
        require(checking.tryAcquire()) { text("busy") }
        return try {
            try {
                DsaDomainConsistency.check(p, q, g, request.cancellation)
                Verdict.VALID
            } catch (failure: IllegalArgumentException) {
                Verdict.invalid(failure.message)
            }
        } finally {
            checking.release()
        }
    }

    private fun parse(request: UtilityRequest): Parameters {
        cancelled(request)
        val toggle = request.options[CertificateDecoderTool.DSA_DOMAIN_CHECK] ?: "false"
        require(toggle == "true" || toggle == "false") { Messages.text("option.invalid.toggle") }
        val sequence = try {
            ASN1Sequence.getInstance(ParameterInput.read(request, 0x30, "DSA PARAMETERS", text("input"), integerSequence = true))
        } catch (failure: IllegalArgumentException) {
            throw IllegalArgumentException(text("input"), failure)
        }
        require(sequence.size() == 3) { text("input") }
        val values = (0..2).map { ASN1Integer.getInstance(sequence.getObjectAt(it)).value }
        require(values.all { it.signum() > 0 && it.bitLength() <= MAX_BITS }) { text("input") }
        val (p, q, g) = values
        require(toggle != "true" || DsaDomainConsistency.supports(p, q)) { text("checkSize") }
        return Parameters(p, q, g)
    }

    private fun cancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
    }

    private fun text(key: String) = Messages.text("utility.certificate-decoder.dsa.$key")
    private val outputs = listOf(CertificateDecoderTool.REPORT, CertificateDecoderTool.DSA_DH_PEM, CertificateDecoderTool.DSA_DH_DER,
        CertificateDecoderTool.DSA_DHX_PEM, CertificateDecoderTool.DSA_DHX_DER)
}
