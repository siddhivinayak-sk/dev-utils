package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.Locale
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.cert.ocsp.BasicOCSPResp
import org.bouncycastle.cert.ocsp.OCSPException
import org.bouncycastle.cert.ocsp.OCSPResp
import org.bouncycastle.cert.ocsp.RevokedStatus
import org.bouncycastle.cert.ocsp.UnknownStatus

internal object OcspResponseInspector {
    private const val MAX_INPUT = 4 * 1024 * 1024
    private const val MAX_DISPLAY = 100
    private const val MAX_ID_BYTES = 128

    fun validate(request: UtilityRequest): List<UtilityFinding> = try {
        run(request)
        emptyList()
    } catch (failure: IllegalArgumentException) {
        listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), null))
    }

    fun run(request: UtilityRequest, additionalWarnings: List<String> = emptyList(), verified: OcspIssuerVerifier.Result? = null): UtilityResult {
        checkCancelled(request)
        require(request.input.isNotEmpty() && request.input.size <= MAX_INPUT) { text("error.input") }
        val (der, format) = readInput(request)
        val response = try {
            require(ASN1Primitive.fromByteArray(der).getEncoded(ASN1Encoding.DER).contentEquals(der)) { text("error.input") }
            OCSPResp(der)
        } catch (failure: IOException) {
            throw IllegalArgumentException(text("error.input"), failure)
        }
        val objectValue = try {
            response.responseObject
        } catch (failure: OCSPException) {
            throw IllegalArgumentException(text("error.input"), failure)
        }
        val rows = mutableListOf(
            text("field.format") to format,
            text("field.status") to status(response.status)
        )
        val warning = when {
            verified == null -> "warning.unverified"
            verified.delegated -> "warning.delegatedChecked"
            else -> "warning.issuerChecked"
        }
        val warnings = (additionalWarnings + text(warning)).toMutableList()
        var count = 0
        var displayed = 0
        val entries = mutableListOf<String>()
        if (response.status == OCSPResp.SUCCESSFUL) {
            val basic = objectValue as? BasicOCSPResp ?: throw IllegalArgumentException(text("error.unsupported"))
            val responder = basic.responderId.toASN1Primitive()
            val responderName = responder.name?.toString() ?: responder.keyHash?.let {
                require(it.size <= MAX_ID_BYTES) { text("error.limit") }
                hex(it)
            }
                ?: throw IllegalArgumentException(text("error.input"))
            require(responderName.length <= 4096) { text("error.limit") }
            rows += text("field.responder") to responderName
            rows += text("field.producedAt") to basic.producedAt.toInstant().toString()
            rows += text("field.signatureAlgorithm") to basic.signatureAlgOID.id
            val responses = basic.responses
            count = responses.size
            displayed = minOf(count, MAX_DISPLAY)
            for (single in responses.take(MAX_DISPLAY)) {
                checkCancelled(request)
                val id = single.certID
                require(id.serialNumber.toByteArray().size <= MAX_ID_BYTES &&
                    id.issuerNameHash.size <= MAX_ID_BYTES && id.issuerKeyHash.size <= MAX_ID_BYTES) { text("error.limit") }
                val assertion = when (val certificateStatus = single.certStatus) {
                    null -> text("assertion.good")
                    is UnknownStatus -> text("assertion.unknown")
                    is RevokedStatus -> {
                        val reason = if (certificateStatus.hasRevocationReason()) certificateStatus.revocationReason.toString() else text("value.none")
                        text("assertion.revoked", certificateStatus.revocationTime.toInstant().toString(), reason)
                    }
                    else -> throw IllegalArgumentException(text("error.unsupported"))
                }
                entries += text("entry", id.serialNumber.toString(16).uppercase(Locale.ROOT), id.hashAlgOID.id,
                    hex(id.issuerNameHash), hex(id.issuerKeyHash), assertion, single.thisUpdate.toInstant().toString(),
                    single.nextUpdate?.toInstant()?.toString() ?: text("value.none")) +
                    if (verified != null && id == verified.id) text(if (verified.delegated) "delegatedMark" else "verifiedMark") else ""
            }
            rows += text("field.count") to count.toString()
            if (count > displayed) warnings += text("warning.truncated", displayed.toString(), count.toString())
        } else {
            require(objectValue == null) { text("error.input") }
        }
        checkCancelled(request)
        val groups = linkedMapOf(text("group.response") to rows.map { "${it.first}: ${it.second}" })
        if (entries.isNotEmpty()) groups[text(if (verified == null) "group.assertions" else "group.checkedAssertions")] = entries
        groups[text("group.warnings")] = warnings
        val output = groups.entries.joinToString("\n\n") { (heading, values) -> heading + "\n" + values.joinToString("\n") }
        val buffer = try {
            request.charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(output))
        } catch (failure: CharacterCodingException) {
            throw IllegalArgumentException(text("error.encoding"), failure)
        }
        return UtilityResult(ByteArray(buffer.remaining()).also { buffer.get(it) }, SyntaxStyle.NONE,
            mapOf("documentType" to "OCSP_RESPONSE", "inputFormat" to format, "responseStatus" to response.status.toString(),
                "assertionCount" to count.toString(), "displayedCount" to displayed.toString()) +
                if (verified != null) mapOf((if (verified.delegated) "delegatedSignatureChecked" else "issuerSignatureChecked") to "true") else emptyMap(),
            warnings, PreviewModel.GroupedLists(groups))
    }

    private fun readInput(request: UtilityRequest): Pair<ByteArray, String> {
        if (request.input[0] == 0x30.toByte()) return request.input to "DER"
        val input = try {
            request.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(request.input)).toString().trim()
        } catch (failure: CharacterCodingException) {
            throw IllegalArgumentException(text("error.input"), failure)
        }
        val begin = "-----BEGIN OCSP RESPONSE-----"
        val end = "-----END OCSP RESPONSE-----"
        require(input.startsWith(begin) && input.endsWith(end)) { text("error.input") }
        val body = input.substring(begin.length, input.length - end.length)
        require(body.isNotBlank() && body.all {
            it.isWhitespace() || it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' || it == '='
        }) { text("error.input") }
        return try {
            Base64.getDecoder().decode(body.filterNot { it.isWhitespace() }) to "PEM"
        } catch (failure: IllegalArgumentException) {
            throw IllegalArgumentException(text("error.input"), failure)
        }
    }

    private fun status(value: Int): String = when (value) {
        OCSPResp.SUCCESSFUL -> text("status.successful")
        OCSPResp.MALFORMED_REQUEST -> text("status.malformed")
        OCSPResp.INTERNAL_ERROR -> text("status.internal")
        OCSPResp.TRY_LATER -> text("status.later")
        OCSPResp.SIG_REQUIRED -> text("status.signatureRequired")
        OCSPResp.UNAUTHORIZED -> text("status.unauthorized")
        else -> text("status.other", value.toString())
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02X".format(it.toInt() and 0xff) }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
    }

    private fun text(key: String, vararg args: String) = Messages.text("utility.certificate-decoder.ocsp.$key", *args)
}
