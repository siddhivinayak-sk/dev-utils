package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.key.DsaDomainConsistency
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import java.math.BigInteger
import java.util.HexFormat
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1BitString
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence

internal object X942DhParameterInspector {
    private const val MAX_BITS = 8192
    private data class Parameters(
        val p: BigInteger, val g: BigInteger, val q: BigInteger, val j: BigInteger?,
        val seed: ByteArray?, val seedBits: Int?, val counter: BigInteger?
    )

    fun validate(request: UtilityRequest): List<UtilityFinding> = try {
        parse(request)
        emptyList()
    } catch (failure: IllegalArgumentException) {
        listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), null))
    }

    fun run(request: UtilityRequest): UtilityResult {
        val params = parse(request)
        val rows = mutableListOf(
            text("field.modulusBits") to params.p.bitLength().toString(),
            text("field.subgroupBits") to params.q.bitLength().toString(),
            text("field.p") to params.p.toString(16),
            text("field.g") to params.g.toString(16),
            text("field.q") to params.q.toString(16)
        )
        val details = mutableMapOf("bits" to params.p.bitLength().toString(), "subgroupBits" to params.q.bitLength().toString())
        params.j?.let { rows += text("field.j") to it.toString(16) }
        params.seed?.let { seed ->
            rows += text("field.seedBits") to params.seedBits.toString()
            rows += text("field.seed") to HexFormat.of().formatHex(seed)
            rows += text("field.counter") to params.counter.toString()
            details["validationSeedBits"] = params.seedBits.toString()
        }
        var verdict: Verdict? = null
        if (request.options[CertificateDecoderTool.DHX_DOMAIN_CHECK] == "true") {
            val division = params.p.subtract(BigInteger.ONE).divideAndRemainder(params.q)
            verdict = if (params.j != null && (division[1] != BigInteger.ZERO || division[0] != params.j)) {
                Verdict.invalid(text("cofactorMismatch"))
            } else {
                val checked = DsaParameterInspector.checkDomain(params.p, params.q, params.g, request)
                if (checked.valid) checked else Verdict.invalid(text("checkFailure"))
            }
            details["domainCheck"] = if (verdict.valid) "pass" else "fail"
            rows += text("field.check") to text(if (verdict.valid) "pass" else "fail")
            verdict.reason?.let { rows += text("field.reason") to it }
        }
        cancelled(request)
        return UtilityResult(
            rows.joinToString("\n") { "${it.first}: ${it.second}" }.toByteArray(request.charset),
            SyntaxStyle.NONE, details, listOf(text(if (verdict == null) "warning" else "warning.checked")),
            PreviewModel.KeyValueTable(rows), verdict = verdict
        )
    }

    private fun parse(request: UtilityRequest): Parameters {
        cancelled(request)
        val toggle = request.options[CertificateDecoderTool.DHX_DOMAIN_CHECK] ?: "false"
        require(toggle == "true" || toggle == "false") { Messages.text("option.invalid.toggle") }
        val sequence = try {
            ASN1Sequence.getInstance(ParameterInput.read(request, 0x30, "X9.42 DH PARAMETERS", text("input"), x942Sequence = true))
        } catch (failure: IllegalArgumentException) {
            throw IllegalArgumentException(text("input"), failure)
        }
        val values = (0..2).map { ASN1Integer.getInstance(sequence.getObjectAt(it)).value }
        require(values.all { it.signum() > 0 && it.bitLength() <= MAX_BITS }) { text("input") }
        require(toggle != "true" || DsaDomainConsistency.supports(values[0], values[2])) { text("checkSize") }
        var index = 3
        val j = if (index < sequence.size() && sequence.getObjectAt(index) is ASN1Integer) {
            ASN1Integer.getInstance(sequence.getObjectAt(index++)).value.also {
                require(it.signum() > 0 && it.bitLength() <= MAX_BITS) { text("input") }
            }
        } else null
        var seed: ByteArray? = null
        var bits: Int? = null
        var counter: BigInteger? = null
        if (index < sequence.size()) {
            val validation = ASN1Sequence.getInstance(sequence.getObjectAt(index))
            val bitString = ASN1BitString.getInstance(validation.getObjectAt(0))
            seed = bitString.bytes
            bits = seed.size * 8 - bitString.padBits
            counter = ASN1Integer.getInstance(validation.getObjectAt(1)).value
            require(bits in 1..MAX_BITS && counter.signum() >= 0 && counter.bitLength() <= MAX_BITS) { text("input") }
        }
        cancelled(request)
        return Parameters(values[0], values[1], values[2], j, seed, bits, counter)
    }

    private fun cancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
    }

    private fun text(key: String) = Messages.text("utility.certificate-decoder.dhx.$key")
}
