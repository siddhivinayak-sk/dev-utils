package com.sk.devutils.util.pdf

import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.cms.CMSAttributeTableGenerator
import org.bouncycastle.cms.DefaultSignedAttributeTableGenerator
import com.sk.devutils.util.http.HttpSafetyHook
import java.security.MessageDigest
import java.security.cert.X509Certificate

object PdfPades {
    const val CMS = "CMS detached"
    const val B_B = "PAdES B-B"
    const val B_T = "PAdES B-T"
    const val B_LT = "PAdES B-LT"
    const val B_LTA = "PAdES B-LTA"
    val PROFILES = listOf(CMS, B_B, B_T, B_LT, B_LTA)
    const val SUBFILTER_CADES = "ETSI.CAdES.detached"

    fun needsTimestamp(profile: String): Boolean = profile == B_T || profile == B_LT || profile == B_LTA

    fun needsValidationData(profile: String): Boolean = profile == B_LT || profile == B_LTA

    fun signedAttributes(leaf: X509Certificate): CMSAttributeTableGenerator {
        val hash = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
        val certId = ESSCertIDv2(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256), hash)
        val attribute = Attribute(PKCSObjectIdentifiers.id_aa_signingCertificateV2, DERSet(SigningCertificateV2(certId)))
        val defaults = DefaultSignedAttributeTableGenerator()
        return CMSAttributeTableGenerator { parameters ->
            val table: AttributeTable = defaults.getAttributes(parameters).remove(CMSAttributes.signingTime)
            table.add(attribute.attrType, attribute.attrValues.getObjectAt(0))
        }
    }

    class Collection(val data: ValidationData, val missing: List<String>, val revoked: List<String>)

    fun coverageGaps(chain: List<X509Certificate>, dss: ValidationData): List<String> {
        val have = dss.certificates.map { it.toList() }
        val absent = chain.filter { it.encoded.toList() !in have }
            .map { "certificate ${PdfSecurityTool.commonNameOf(it)} is missing from the DSS" }
        val revocation = PdfRevocationChecker(null, HttpSafetyHook.DENY, RevocationCache(), dss).check(chain)
            .filter { it.status != RevocationStatus.GOOD }
            .map { "revocation information missing for ${it.subject}" }
        return absent + revocation
    }

    fun collect(chains: List<List<X509Certificate>>, checker: PdfRevocationChecker): Collection {
        val certificates = LinkedHashMap<String, ByteArray>()
        val ocsps = LinkedHashMap<String, ByteArray>()
        val crls = LinkedHashMap<String, ByteArray>()
        val missing = mutableListOf<String>()
        val revoked = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        chains.forEach { chain ->
            chain.forEach { certificates.putIfAbsent(it.serialNumber.toString(RADIX) + it.issuerX500Principal.name, it.encoded) }
            checker.check(chain).forEach { result ->
                val key = result.certificate.serialNumber.toString(RADIX) + result.certificate.issuerX500Principal.name
                if (!seen.add(key)) return@forEach
                if (result.status == RevocationStatus.GOOD) {
                    result.ocsp?.let { ocsps[key] = it }
                    result.crl?.let { crls[key] = it }
                } else {
                    val line = "revocation information for ${result.subject}: ${describe(result)}"
                    missing += line
                    if (result.status == RevocationStatus.REVOKED) revoked += line
                }
            }
        }
        return Collection(
            ValidationData(certificates.values.toList(), ocsps.values.toList(), crls.values.toList()), missing, revoked
        )
    }

    fun describe(result: CertificateRevocation): String = when (result.status) {
        RevocationStatus.REVOKED -> "revoked at ${result.revokedAt?.toInstant() ?: "unknown time"}"
        else -> result.cause ?: result.status.label
    }

    class Assessment(val level: String, val findings: List<String>)

    fun assess(
        subFilter: String?,
        hasTimestamp: Boolean,
        chain: List<X509Certificate>,
        dss: ValidationData,
        dssPresent: Boolean,
        stamps: List<DocumentTimestamp>,
        signatureEnd: Int
    ): Assessment {
        if (subFilter != SUBFILTER_CADES) {
            return Assessment(CMS, listOf("Not a PAdES signature (sub-filter ${subFilter ?: "unknown"}); no PAdES level applies"))
        }
        if (!hasTimestamp) {
            return Assessment(B_B, listOf("B-T not reached: signature timestamp (TSA token) is missing"))
        }
        if (!dssPresent) {
            return Assessment(B_T, listOf("B-LT not reached: the DSS with validation data is missing"))
        }
        val gaps = coverageGaps(chain, dss)
        if (gaps.isNotEmpty()) return Assessment(B_T, gaps.map { "B-LT not reached: $it" })
        val later = stamps.filter { it.end > signatureEnd }
        if (later.none { it.valid }) {
            val note = later.firstOrNull()?.note
            return Assessment(
                B_LT,
                listOf("B-LTA not reached: document timestamp is missing" + if (note != null) " ($note)" else "")
            )
        }
        return Assessment(B_LTA, emptyList())
    }

    private const val RADIX = 16
}
