package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.CaCrlRecord
import com.sk.devutils.persist.CaIssuanceLedger
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.StringWriter
import java.math.BigInteger
import java.util.Date
import java.util.UUID
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.cert.X509v2CRLBuilder
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter

internal class RecordedCrlIssuer(private val signer: CertificateRequestSigner, private val ledger: CaIssuanceLedger) {
    fun create(request: UtilityRequest, id: UUID): UtilityResult {
        val ca = signer.issuer(request)
        val key = signer.readKey(
            request.options.getValue(CertificateDecoderTool.CA_PRIVATE_KEY),
            request.options[CertificateDecoderTool.CA_KEY_PASSWORD].orEmpty()
        )
        val algorithm = signer.signatureAlgorithm(key)
        val days = (request.options[CertificateDecoderTool.CA_CRL_DAYS] ?: "7").toInt()
        val record = ledger.createCrl(ca, id, days, request.cancellation) { number, now, next, revoked ->
            val builder = X509v2CRLBuilder(X500Name.getInstance(ca.subjectX500Principal.encoded), Date.from(now))
            builder.setNextUpdate(Date.from(next))
            builder.addExtension(Extension.cRLNumber, false, ASN1Integer(number))
            builder.addExtension(Extension.authorityKeyIdentifier, false, JcaX509ExtensionUtils().createAuthorityKeyIdentifier(ca))
            revoked.forEach {
                if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
                val marker = checkNotNull(it.revocation)
                builder.addCRLEntry(BigInteger.valueOf(it.serial), Date.from(marker.time), marker.reason.code)
            }
            builder.build(JcaContentSignerBuilder(algorithm).setProvider(CryptoProviderRegistry.providerName).build(key)).encoded
        }
        return result(record, request)
    }

    fun recover(request: UtilityRequest, id: UUID): UtilityResult =
        result(requireNotNull(ledger.findCrl(id)) { Messages.text("utility.certificate-decoder.recorded.crlNotFound") }, request)

    private fun result(record: CaCrlRecord, request: UtilityRequest): UtilityResult {
        val output = StringWriter()
        PemWriter(output).use { it.writeObject(PemObject("X509 CRL", record.encoded)) }
        return UtilityResult(
            output.toString().toByteArray(request.charset), SyntaxStyle.NONE,
            mapOf("operationId" to record.operationId.toString(), "crlNumber" to record.number.toString()),
            listOf(Messages.text("utility.certificate-decoder.recorded.crlWarning")), null,
            fileExtension = "pem", mediaType = "application/pkix-crl"
        )
    }
}
