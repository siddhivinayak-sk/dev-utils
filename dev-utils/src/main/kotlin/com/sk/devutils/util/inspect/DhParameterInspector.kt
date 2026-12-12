package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.generate.ParameterExportTool
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.math.BigInteger
import java.util.concurrent.CancellationException
import java.util.concurrent.Semaphore
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence

internal object DhParameterInspector {
    private const val MAX_BITS = 8192
    private val checking = Semaphore(1)

    private data class Parameters(val p: BigInteger, val g: BigInteger, val length: BigInteger?)

    fun validate(request: UtilityRequest): List<UtilityFinding> = try {
        parse(request)
        emptyList()
    } catch (failure: IllegalArgumentException) {
        listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), null))
    }

    fun run(request: UtilityRequest): UtilityResult {
        cancelled(request)
        val parameters = parse(request)
        val check = request.options[CertificateDecoderTool.DH_SAFE_PRIME_CHECK] == "true"
        val group = ParameterExportTool.groups.entries.firstOrNull {
            it.value.p == parameters.p && it.value.g == parameters.g
        }?.key ?: text("unknown")
        val rows = mutableListOf(
            text("field.bits") to parameters.p.bitLength().toString(),
            text("field.prime") to parameters.p.toString(16),
            text("field.generator") to parameters.g.toString(16),
            text("field.group") to group
        )
        parameters.length?.let { rows += text("field.length") to it.toString() }
        val details = mutableMapOf("bits" to parameters.p.bitLength().toString(), "group" to group)
        if (check) {
            require(checking.tryAcquire()) { text("busy") }
            val passed = try {
                cancelled(request)
                val q = parameters.p.subtract(BigInteger.ONE).shiftRight(1)
                val pPrime = parameters.p.isProbablePrime(80)
                cancelled(request)
                val qPrime = q.isProbablePrime(80)
                cancelled(request)
                pPrime && qPrime && parameters.g >= BigInteger.TWO &&
                    parameters.g <= parameters.p.subtract(BigInteger.TWO)
            } finally {
                checking.release()
            }
            details["safePrimeCheck"] = if (passed) "pass" else "fail"
            rows += text("field.check") to text(if (passed) "pass" else "fail")
        }
        cancelled(request)
        return UtilityResult(
            rows.joinToString("\n") { "${it.first}: ${it.second}" }.toByteArray(request.charset),
            SyntaxStyle.NONE, details,
            listOf(text(if (check) "warning.checked" else "warning.unchecked")),
            PreviewModel.KeyValueTable(rows)
        )
    }

    private fun parse(request: UtilityRequest): Parameters {
        cancelled(request)
        val toggle = request.options[CertificateDecoderTool.DH_SAFE_PRIME_CHECK] ?: "false"
        require(toggle == "true" || toggle == "false") { Messages.text("option.invalid.toggle") }
        val sequence = try {
            ASN1Sequence.getInstance(ParameterInput.read(request, 0x30, "DH PARAMETERS", text("input"), integerSequence = true))
        } catch (failure: IllegalArgumentException) {
            throw IllegalArgumentException(text("input"), failure)
        }
        require(sequence.size() in 2..3) { text("input") }
        val values = try {
            (0 until sequence.size()).map { ASN1Integer.getInstance(sequence.getObjectAt(it)).value }
        } catch (failure: IllegalArgumentException) {
            throw IllegalArgumentException(text("input"), failure)
        }
        val p = values[0]
        val g = values[1]
        val length = values.getOrNull(2)
        require(p.signum() > 0 && g.signum() > 0 && p.bitLength() <= MAX_BITS && g.bitLength() <= MAX_BITS &&
            (length == null || (length.signum() > 0 && length <= BigInteger.valueOf(p.bitLength().toLong())))) { text("input") }
        require(toggle != "true" || p.bitLength() in 2048..4096) { text("checkSize") }
        return Parameters(p, g, length)
    }

    private fun cancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
    }

    private fun text(key: String) = Messages.text("utility.certificate-decoder.dh.$key")
}
