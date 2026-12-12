package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.x9.ECNamedCurveTable

internal object EcParameterInspector {
    fun validate(request: UtilityRequest): List<UtilityFinding> = try {
        oid(request)
        emptyList()
    } catch (failure: IllegalArgumentException) {
        listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), null))
    }

    fun run(request: UtilityRequest): UtilityResult {
        val oid = oid(request)
        val name = ECNamedCurveTable.getName(oid)
        val parameters = ECNamedCurveTable.getByOID(oid)
        val rows = mutableListOf(text("oid") to oid.id, text("name") to (name ?: text("unknown")))
        val details = mutableMapOf("oid" to oid.id, "recognized" to (parameters != null).toString())
        if (parameters != null) {
            val curve = parameters.curve
            val field = curve.field
            rows += text("bits") to curve.fieldSize.toString()
            rows += text("fieldCharacteristic") to field.characteristic.toString(16)
            rows += text("fieldDegree") to field.dimension.toString()
            rows += text("a") to curve.a.toBigInteger().toString(16)
            rows += text("b") to curve.b.toBigInteger().toString(16)
            rows += text("base") to parameters.g.normalize().getEncoded(false).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            rows += text("order") to parameters.n.toString(16)
            rows += text("cofactor") to parameters.h.toString()
            details["bits"] = curve.fieldSize.toString()
            if (name != null) details["name"] = name
        }
        cancelled(request)
        return UtilityResult(
            rows.joinToString("\n") { "${it.first}: ${it.second}" }.toByteArray(request.charset),
            SyntaxStyle.NONE, details, listOf(text("warning")), PreviewModel.KeyValueTable(rows)
        )
    }

    private fun oid(request: UtilityRequest): ASN1ObjectIdentifier {
        cancelled(request)
        val value = ParameterInput.read(request, 0x06, "EC PARAMETERS", text("input"), maxDer = 256)
        return value as? ASN1ObjectIdentifier ?: throw IllegalArgumentException(text("input"))
    }

    private fun cancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
    }

    private fun text(key: String) = Messages.text("utility.certificate-decoder.ec.$key")
}
