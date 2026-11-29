package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.analysis.CertificateExtensions
import com.sk.devutils.i18n.Messages
import java.net.InetAddress
import java.security.cert.X509Certificate
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AccessDescription
import org.bouncycastle.asn1.x509.AuthorityInformationAccess
import org.bouncycastle.asn1.x509.AuthorityKeyIdentifier
import org.bouncycastle.asn1.x509.CRLDistPoint
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.DistributionPointName
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.PolicyInformation
import org.bouncycastle.asn1.x509.PolicyQualifierId
import org.bouncycastle.asn1.x509.PolicyQualifierInfo
import org.bouncycastle.asn1.x509.UserNotice
import org.bouncycastle.cert.X509CertificateHolder

internal class CertificateDecoderExtension(
    val oid: String,
    val name: String,
    val critical: Boolean,
    val values: List<String>
)

internal object CertificateDecoderExtensions {
    private const val NAME_KEY_PREFIX = "utility.certificate-decoder.extension."
    private const val TRUNCATED_KEY = "utility.certificate-decoder.value.truncated"
    private const val MAX_HEX_BYTES = 64
    private const val BYTE_MASK = 0xFF
    private const val IPV4_LENGTH = 4
    private const val IPV6_LENGTH = 16
    private val SUBJECT_ALT_NAME = Extension.subjectAlternativeName.id
    private val ISSUER_ALT_NAME = Extension.issuerAlternativeName.id
    private val KEY_USAGE = Extension.keyUsage.id
    private val EXTENDED_KEY_USAGE = Extension.extendedKeyUsage.id
    private val BASIC_CONSTRAINTS = Extension.basicConstraints.id
    private val AUTHORITY_KEY_ID = Extension.authorityKeyIdentifier.id
    private val SUBJECT_KEY_ID = Extension.subjectKeyIdentifier.id
    private val CRL_DISTRIBUTION_POINTS = Extension.cRLDistributionPoints.id
    private val AUTHORITY_INFO_ACCESS = Extension.authorityInfoAccess.id
    private val SUBJECT_INFO_ACCESS = Extension.subjectInfoAccess.id
    private val CERTIFICATE_POLICIES = Extension.certificatePolicies.id
    private val ACCESS_METHODS = mapOf(
        "1.3.6.1.5.5.7.48.1" to "OCSP",
        "1.3.6.1.5.5.7.48.2" to "CA Issuers",
        "1.3.6.1.5.5.7.48.3" to "Time Stamping",
        "1.3.6.1.5.5.7.48.5" to "CA Repository"
    )
    private val POLICY_NAMES = mapOf(
        "2.5.29.32.0" to "anyPolicy",
        "2.23.140.1.1" to "CA/B Forum Extended Validation",
        "2.23.140.1.2.1" to "CA/B Forum Domain Validated",
        "2.23.140.1.2.2" to "CA/B Forum Organization Validated",
        "2.23.140.1.2.3" to "CA/B Forum Individual Validated"
    )

    fun describe(certificate: X509Certificate, known: CertificateExtensions): List<CertificateDecoderExtension> {
        val extensions = X509CertificateHolder(certificate.encoded).extensions ?: return emptyList()
        return extensions.extensionOIDs.map { identifier ->
            val extension = extensions.getExtension(identifier)
            val oid = identifier.id
            val octets = extension.extnValue.octets
            CertificateDecoderExtension(oid, nameOf(oid), extension.isCritical, valuesOf(oid, octets, known))
        }
    }

    fun nameOf(oid: String): String = Messages.textOrNull(NAME_KEY_PREFIX + oid) ?: oid

    fun hex(bytes: ByteArray): String {
        val shown = bytes.take(MAX_HEX_BYTES).joinToString(":") { "%02X".format(it.toInt() and BYTE_MASK) }
        return if (bytes.size > MAX_HEX_BYTES) Messages.text(TRUNCATED_KEY, shown, bytes.size.toString()) else shown
    }

    private fun valuesOf(oid: String, octets: ByteArray, known: CertificateExtensions): List<String> {
        val decoded = try {
            decode(oid, octets, known)
        } catch (malformed: Exception) {
            emptyList()
        }
        return decoded.ifEmpty { listOf(hex(octets)) }
    }

    private fun decode(oid: String, octets: ByteArray, known: CertificateExtensions): List<String> = when (oid) {
        SUBJECT_ALT_NAME -> known.subjectAlternativeNames
        KEY_USAGE -> known.keyUsage
        EXTENDED_KEY_USAGE -> known.extendedKeyUsage
        BASIC_CONSTRAINTS -> listOfNotNull(known.basicConstraints)
        SUBJECT_KEY_ID -> listOfNotNull(known.subjectKeyIdentifier)
        AUTHORITY_KEY_ID -> authorityKeyIdentifier(octets, known.authorityKeyIdentifier)
        ISSUER_ALT_NAME -> GeneralNames.getInstance(primitive(octets)).names.map(::generalName)
        CRL_DISTRIBUTION_POINTS -> distributionPoints(octets)
        AUTHORITY_INFO_ACCESS, SUBJECT_INFO_ACCESS ->
            AuthorityInformationAccess.getInstance(primitive(octets)).accessDescriptions.map(::accessDescription)
        CERTIFICATE_POLICIES -> CertificatePolicies.getInstance(primitive(octets)).policyInformation.map(::policy)
        else -> emptyList()
    }

    private fun authorityKeyIdentifier(octets: ByteArray, keyIdentifier: String?): List<String> {
        val identifier = AuthorityKeyIdentifier.getInstance(primitive(octets))
        val values = ArrayList<String>()
        if (keyIdentifier != null) values += "keyid:$keyIdentifier"
        identifier.authorityCertIssuer?.names?.forEach { values += "issuer:" + generalName(it) }
        identifier.authorityCertSerialNumber?.let { values += "serial:" + it.toString(16).uppercase() }
        return values
    }

    private fun distributionPoints(octets: ByteArray): List<String> =
        CRLDistPoint.getInstance(primitive(octets)).distributionPoints.flatMap { point ->
            val name = point.distributionPoint
            val names = when {
                name == null -> emptyList()
                name.type == DistributionPointName.FULL_NAME ->
                    GeneralNames.getInstance(name.name).names.map(::generalName)
                else -> listOf("relativeName:" + name.name.toASN1Primitive())
            }
            names + point.crlIssuer?.names.orEmpty().map { "crlIssuer:" + generalName(it) }
        }

    private fun accessDescription(description: AccessDescription): String {
        val method = description.accessMethod.id
        val label = ACCESS_METHODS[method] ?: method
        return "$label - " + generalName(description.accessLocation)
    }

    private fun policy(information: PolicyInformation): String {
        val oid = information.policyIdentifier.id
        val name = POLICY_NAMES[oid]?.let { "$oid ($it)" } ?: oid
        val qualifiers = information.policyQualifiers?.map { qualifier(PolicyQualifierInfo.getInstance(it)) }.orEmpty()
        return if (qualifiers.isEmpty()) name else name + "; " + qualifiers.joinToString("; ")
    }

    private fun qualifier(info: PolicyQualifierInfo): String = when (info.policyQualifierId) {
        PolicyQualifierId.id_qt_cps -> "CPS: " + text(info.qualifier)
        PolicyQualifierId.id_qt_unotice ->
            "User Notice: " + (UserNotice.getInstance(info.qualifier).explicitText?.string ?: "")
        else -> info.policyQualifierId.id + ": " + hex(info.qualifier.toASN1Primitive().encoded)
    }

    private fun generalName(name: GeneralName): String = when (name.tagNo) {
        GeneralName.rfc822Name -> "email:" + text(name.name)
        GeneralName.dNSName -> "DNS:" + text(name.name)
        GeneralName.uniformResourceIdentifier -> "URI:" + text(name.name)
        GeneralName.iPAddress -> "IP:" + ipAddress(ASN1OctetString.getInstance(name.name).octets)
        GeneralName.directoryName -> "dirName:" + X500Name.getInstance(name.name)
        GeneralName.registeredID -> "registeredID:" + ASN1ObjectIdentifier.getInstance(name.name).id
        GeneralName.otherName ->
            "otherName:" + ASN1ObjectIdentifier.getInstance(ASN1Sequence.getInstance(name.name).getObjectAt(0)).id
        else -> "type${name.tagNo}:" + hex(name.name.toASN1Primitive().encoded)
    }

    private fun ipAddress(octets: ByteArray): String = when (octets.size) {
        IPV4_LENGTH, IPV6_LENGTH -> InetAddress.getByAddress(octets).hostAddress
        IPV4_LENGTH * 2, IPV6_LENGTH * 2 -> {
            val half = octets.size / 2
            ipAddress(octets.copyOfRange(0, half)) + "/" + ipAddress(octets.copyOfRange(half, octets.size))
        }
        else -> hex(octets)
    }

    private fun text(value: ASN1Encodable): String = (value as? ASN1String)?.string ?: value.toString()

    private fun primitive(octets: ByteArray): ASN1Primitive = ASN1Primitive.fromByteArray(octets)
}
