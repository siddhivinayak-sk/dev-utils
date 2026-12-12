package com.sk.devutils.util.inspect

import com.sk.devutils.persist.CaIssuanceLedger
import com.sk.devutils.persist.CaIssuanceRecord
import com.sk.devutils.util.spi.UtilityRequest
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.UUID

internal class StatefulCertificateIssuer(
    private val signer: CertificateRequestSigner,
    private val ledger: CaIssuanceLedger
) {
    fun issue(request: UtilityRequest, operationId: UUID): CaIssuanceRecord {
        val snapshot = request.copy(input = request.input.copyOf(), options = request.options.toMap())
        val findings = signer.validate(snapshot)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val ca = signer.issuer(snapshot)
        return ledger.issue(ca, operationId, fingerprint(snapshot), snapshot.cancellation) { serial ->
            val pem = signer.runWithSerial(snapshot, serial).output.toString(snapshot.charset).toByteArray(StandardCharsets.US_ASCII)
            val certificate = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(pem)) as X509Certificate
            certificate.encoded
        }
    }

    private fun fingerprint(request: UtilityRequest): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(bytes: ByteArray) {
            digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
            digest.update(bytes)
        }
        fun add(value: String) = add(value.toByteArray(StandardCharsets.UTF_8))
        add("dev-utils-ca-issuance-v1")
        add(request.input)
        add(request.charset.name())
        add(request.options[CertificateDecoderTool.SIGN_VALIDITY_DAYS] ?: "365")
        add(request.options[CertificateDecoderTool.SIGN_PROFILE] ?: CertificateDecoderTool.PROFILE_DEFAULT)
        add(request.options[CertificateDecoderTool.COPY_SAN] ?: "false")
        add(request.options[CertificateDecoderTool.REQUIRE_COMMON_NAME] ?: "false")
        add(request.options[CertificateDecoderTool.MATCH_ORGANIZATION] ?: "false")
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
