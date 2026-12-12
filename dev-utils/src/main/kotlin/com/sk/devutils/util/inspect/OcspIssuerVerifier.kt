package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.time.Duration
import java.time.Instant
import java.util.Date
import javax.security.auth.x500.X500Principal
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.edec.EdECObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.ocsp.BasicOCSPResp
import org.bouncycastle.cert.ocsp.CertificateID
import org.bouncycastle.cert.ocsp.OCSPException
import org.bouncycastle.cert.ocsp.OCSPResp
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.operator.OperatorCreationException
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder

internal object OcspIssuerVerifier {
    private val skew = Duration.ofMinutes(5)
    private val maxAge = Duration.ofHours(24)
    private val rsaAlgorithms = setOf(
        PKCSObjectIdentifiers.sha256WithRSAEncryption,
        PKCSObjectIdentifiers.sha384WithRSAEncryption,
        PKCSObjectIdentifiers.sha512WithRSAEncryption
    )
    private val ecAlgorithms = setOf(
        X9ObjectIdentifiers.ecdsa_with_SHA256,
        X9ObjectIdentifiers.ecdsa_with_SHA384,
        X9ObjectIdentifiers.ecdsa_with_SHA512
    )
    private val edAlgorithms = setOf(EdECObjectIdentifiers.id_Ed25519, EdECObjectIdentifiers.id_Ed448)
    private const val NO_CHECK = "1.3.6.1.5.5.7.48.1.5"
    private val allowedCritical = setOf(Extension.basicConstraints.id, Extension.keyUsage.id, Extension.extendedKeyUsage.id)

    data class Result(val id: CertificateID, val delegated: Boolean)

    fun verify(
        bytes: ByteArray, issuer: X509Certificate, expected: CertificateID,
        now: Instant = Instant.now(), allowDelegated: Boolean = false
    ): Result {
        try {
            val usage = issuer.keyUsage
            require(issuer.basicConstraints >= 0 && (usage == null || usage.size > 5 && usage[5])) { text("issuerUsage") }
            require(ASN1Primitive.fromByteArray(bytes).getEncoded(ASN1Encoding.DER).contentEquals(bytes)) { text("response") }
            val response = OCSPResp(bytes)
            require(response.status == OCSPResp.SUCCESSFUL) { text("response") }
            val basic = response.responseObject as? BasicOCSPResp ?: throw IllegalArgumentException(text("response"))
            val inner = response.toASN1Structure().responseBytes.response.octets
            require(basic.version == 1 && ASN1Primitive.fromByteArray(inner).getEncoded(ASN1Encoding.DER).contentEquals(inner)) {
                text("response")
            }
            require(basic.criticalExtensionOIDs.isEmpty()) { text("extensions") }
            val issuerMatches = matchesResponder(basic, issuer)
            val embedded = basic.certs
            require(embedded.size <= 16) { text("certLimit") }
            val delegated = if (allowDelegated) {
                val candidates = embedded.filterNot { it.encoded.contentEquals(issuer.encoded) }
                    .map { it to JcaX509CertificateConverter().getCertificate(it) }
                    .filter { matchesResponder(basic, it.second) }
                require(candidates.size + (if (issuerMatches) 1 else 0) == 1) { text("responder") }
                candidates.singleOrNull()
            } else {
                require(issuerMatches) { text("responder") }
                null
            }
            val signer = delegated?.second ?: issuer
            if (delegated == null) {
                require(usage == null || usage.isNotEmpty() && usage[0]) { text("issuerUsage") }
            } else {
                val (holder, certificate) = delegated
                require(certificate.issuerX500Principal == issuer.subjectX500Principal) { text("delegated") }
                require(certificate.criticalExtensionOIDs.orEmpty().all { it in allowedCritical }) { text("delegated") }
                require(certificate.extendedKeyUsage?.contains(KeyPurposeId.id_kp_OCSPSigning.id) == true) { text("delegated") }
                val delegatedUsage = certificate.keyUsage
                require(delegatedUsage == null || delegatedUsage.isNotEmpty() && delegatedUsage[0]) { text("delegated") }
                val noCheck = holder.getExtension(ASN1ObjectIdentifier(NO_CHECK)) ?: throw IllegalArgumentException(text("delegated"))
                require(!noCheck.isCritical && noCheck.extnValue.octets.contentEquals(DERNull.INSTANCE.encoded)) { text("delegated") }
                certificate.checkValidity(Date.from(now))
                certificate.checkValidity(basic.producedAt)
                require(supportedSignature(holder.signatureAlgorithm, issuer.publicKey)) { text("algorithm") }
                certificate.verify(issuer.publicKey)
            }
            require(supportedSignature(basic.signatureAlgorithmID, signer.publicKey)) { text("algorithm") }
            val verifier = JcaContentVerifierProviderBuilder().build(signer.publicKey)
            require(basic.isSignatureValid(verifier)) { text("signature") }
            val entries = basic.responses
            require(entries.size <= 100) { text("limit") }
            val matching = entries.filter { it.certID == expected }
            require(matching.size == 1) { text("match") }
            val single = matching.single()
            require(single.criticalExtensionOIDs.isEmpty()) { text("extensions") }
            val thisUpdate = single.thisUpdate.toInstant()
            val nextUpdate = single.nextUpdate?.toInstant() ?: throw IllegalArgumentException(text("freshness"))
            val produced = basic.producedAt.toInstant()
            require(!thisUpdate.isAfter(now.plus(skew)) && !thisUpdate.isBefore(now.minus(maxAge).minus(skew)) &&
                !produced.isAfter(now.plus(skew)) && !produced.isBefore(thisUpdate.minus(skew)) &&
                !nextUpdate.isBefore(thisUpdate) && !nextUpdate.isBefore(now.minus(skew))) { text("freshness") }
            return Result(single.certID, delegated != null)
        } catch (failure: IOException) {
            throw IllegalArgumentException(text("response"), failure)
        } catch (failure: OCSPException) {
            throw IllegalArgumentException(text("response"), failure)
        } catch (failure: OperatorCreationException) {
            throw IllegalArgumentException(text("signature"), failure)
        } catch (failure: GeneralSecurityException) {
            throw IllegalArgumentException(text("signature"), failure)
        }
    }

    private fun matchesResponder(response: BasicOCSPResp, certificate: X509Certificate): Boolean {
        val id = response.responderId.toASN1Primitive()
        return id.name?.let { X500Principal(it.encoded) == certificate.subjectX500Principal }
            ?: id.keyHash?.let {
                val spki = SubjectPublicKeyInfo.getInstance(certificate.publicKey.encoded)
                MessageDigest.isEqual(it, MessageDigest.getInstance("SHA-1").digest(spki.publicKeyData.bytes))
            } ?: false
    }

    private fun supportedSignature(algorithm: AlgorithmIdentifier, key: PublicKey): Boolean {
        val parameters = algorithm.parameters
        return when (algorithm.algorithm) {
            in rsaAlgorithms -> key is RSAPublicKey && key.modulus.bitLength() >= 2048 &&
                (parameters == null || parameters == DERNull.INSTANCE)
            in ecAlgorithms -> key is ECPublicKey && key.params.curve.field.fieldSize >= 256 && parameters == null
            in edAlgorithms -> parameters == null
            else -> false
        }
    }

    private fun text(key: String) = Messages.text("utility.certificate-decoder.ocsp.verify.error.$key")
}
