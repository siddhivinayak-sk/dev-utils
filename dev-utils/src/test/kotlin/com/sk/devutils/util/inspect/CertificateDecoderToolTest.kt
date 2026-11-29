package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.asn1.DERIA5String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AccessDescription
import org.bouncycastle.asn1.x509.AuthorityInformationAccess
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.CRLDistPoint
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.DistributionPoint
import org.bouncycastle.asn1.x509.DistributionPointName
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.PolicyInformation
import org.bouncycastle.asn1.x509.PolicyQualifierInfo
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

class CertificateDecoderToolTest {
    private val now: Instant = Instant.parse("2024-06-01T12:00:00Z")
    private val tool = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC))

    private fun request(
        input: ByteArray,
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(
        input = input,
        secondaryInput = null,
        options = emptyMap(),
        charset = Charsets.UTF_8,
        cancellation = cancellation,
        progress = ProgressSink.IGNORED
    )

    private fun request(text: String) = request(text.toByteArray(Charsets.UTF_8))

    private fun detail(details: Map<String, String>, number: Int, field: String): String =
        details.getValue(CertificateDecoderTool.certificateDetailKey(number, field))

    @Test
    fun descriptorDeclaresInspectionToolWithoutOptions() {
        val descriptor = tool.descriptor
        assertEquals("certificate-decoder", descriptor.id)
        assertEquals(UtilityCategory.INSPECTION, descriptor.category)
        assertEquals(InputKind.TEXT_OR_FILE, descriptor.inputKind)
        assertTrue(descriptor.options.isEmpty())
        assertTrue(descriptor.displayName.isNotBlank() && !descriptor.displayName.startsWith("utility."))
    }

    @Test
    fun rsaPemWithLeadingTextAndCrlfShowsFieldsExtensionsAndFingerprints() {
        val pem = "Leaf certificate exported for testing\r\n" + pem(rsaLeaf).replace("\n", "\r\n")
        assertTrue(tool.validate(request(pem)).isEmpty())
        val result = tool.run(request(pem))
        val details = result.details
        assertEquals("1", details[CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT])
        assertEquals(CertificateDecoderTool.FORMAT_PEM, details[CertificateDecoderTool.DETAIL_INPUT_FORMAT])
        assertEquals("CN=leaf.example.test", detail(details, 1, CertificateDecoderTool.FIELD_SUBJECT))
        assertEquals("CN=Example Root", detail(details, 1, CertificateDecoderTool.FIELD_ISSUER))
        assertEquals("1A2B3C", detail(details, 1, CertificateDecoderTool.FIELD_SERIAL_NUMBER))
        assertEquals("2024-01-01T00:00:00Z", detail(details, 1, CertificateDecoderTool.FIELD_NOT_BEFORE))
        assertEquals("2025-01-01T00:00:00Z", detail(details, 1, CertificateDecoderTool.FIELD_NOT_AFTER))
        assertEquals("RSA", detail(details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_ALGORITHM))
        assertEquals("2048 bits", detail(details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_SIZE))
        assertEquals("SHA256withRSA", detail(details, 1, CertificateDecoderTool.FIELD_SIGNATURE_ALGORITHM))
        assertEquals(fingerprint("SHA-1", rsaLeaf), detail(details, 1, CertificateDecoderTool.FIELD_SHA1_FINGERPRINT))
        assertEquals(fingerprint("SHA-256", rsaLeaf), detail(details, 1, CertificateDecoderTool.FIELD_SHA256_FINGERPRINT))
        assertEquals(CertificateDecoderTool.STATUS_VALID, detail(details, 1, CertificateDecoderTool.FIELD_STATUS))
        val oids = detail(details, 1, CertificateDecoderTool.FIELD_EXTENSIONS).split(", ")
        listOf("2.5.29.17", "2.5.29.15", "2.5.29.37", "2.5.29.19", "2.5.29.14", "2.5.29.35", "2.5.29.31", "1.3.6.1.5.5.7.1.1", "2.5.29.32")
            .forEach { assertContains(oids, it) }
        val output = result.output.toString(Charsets.UTF_8)
        listOf(
            "Subject Alternative Name (2.5.29.17)",
            "DNS:leaf.example.test",
            "IP:192.0.2.10",
            "Key Usage (2.5.29.15), critical",
            "digitalSignature",
            "serverAuth",
            "CA:false",
            "URI:http://crl.example.test/root.crl",
            "OCSP - URI:http://ocsp.example.test",
            "2.23.140.1.2.1 (CA/B Forum Domain Validated); CPS: https://example.test/cps",
            "SHA256withRSA (OID 1.2.840.113549.1.1.11)",
            "1.2.3.4.5 (1.2.3.4.5)"
        ).forEach { assertContains(output, it) }
        assertTrue(result.warnings.isEmpty())
        val preview = result.preview as PreviewModel.GroupedLists
        assertEquals(1, preview.groups.size)
        assertTrue(preview.groups.values.single().any { it.startsWith("Subject Alternative Name") })
    }

    @Test
    fun ecDerBinaryReportsCurveAndSize() {
        val result = tool.run(request(ecRoot.encoded))
        assertEquals(CertificateDecoderTool.FORMAT_DER, result.details[CertificateDecoderTool.DETAIL_INPUT_FORMAT])
        assertEquals("EC", detail(result.details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_ALGORITHM))
        assertEquals("P-256, 256 bits", detail(result.details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_SIZE))
        assertEquals("SHA256withECDSA", detail(result.details, 1, CertificateDecoderTool.FIELD_SIGNATURE_ALGORITHM))
        assertEquals("true", detail(result.details, 1, CertificateDecoderTool.FIELD_SELF_SIGNED))
    }

    @Test
    fun ed25519CertificateReportsEdwardsKey() {
        val keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val certificate = certificate("CN=Edwards", "CN=Edwards", keys, keys, "Ed25519", start, end, true)
        val result = tool.run(request(pem(certificate)))
        assertEquals("Ed25519", detail(result.details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_ALGORITHM))
        assertEquals("256 bits", detail(result.details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_SIZE))
    }

    @Test
    fun chainIsDecodedInOrderWithIssuerLinkage() {
        val result = tool.run(request(pem(rsaLeaf) + "\n" + pem(rsaRoot)))
        assertEquals("2", result.details[CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT])
        assertEquals("CN=leaf.example.test", detail(result.details, 1, CertificateDecoderTool.FIELD_SUBJECT))
        assertEquals("CN=Example Root", detail(result.details, 2, CertificateDecoderTool.FIELD_SUBJECT))
        assertEquals(CertificateDecoderTool.LINK_SIGNED, result.details[CertificateDecoderTool.chainDetailKey(1)])
        val output = result.output.toString(Charsets.UTF_8)
        assertContains(output, "Certificate 1 is signed by certificate 2.")
        assertContains(output, "Certificate 2 is self-signed.")
        assertTrue(output.indexOf("Certificate 1 of 2") < output.indexOf("Certificate 2 of 2"))
        assertEquals(3, (result.preview as PreviewModel.GroupedLists).groups.size)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun expiredAndNotYetValidCertificatesAreMarkedAndWarned() {
        val keys = rsaKeys
        val expired = certificate("CN=Expired", "CN=Expired", keys, keys, "SHA256withRSA", now.minus(Duration.ofDays(400)), now.minus(Duration.ofDays(10)), false)
        val future = certificate("CN=Future", "CN=Future", rootKeys, rootKeys, "SHA256withRSA", now.plus(Duration.ofDays(5)), now.plus(Duration.ofDays(400)), false)
        val result = tool.run(request(pem(expired) + pem(future)))
        assertEquals(CertificateDecoderTool.STATUS_EXPIRED, detail(result.details, 1, CertificateDecoderTool.FIELD_STATUS))
        assertEquals(CertificateDecoderTool.STATUS_NOT_YET_VALID, detail(result.details, 2, CertificateDecoderTool.FIELD_STATUS))
        assertEquals("0", result.details[CertificateDecoderTool.DETAIL_VALID_COUNT])
        assertEquals(CertificateDecoderTool.LINK_UNRELATED, result.details[CertificateDecoderTool.chainDetailKey(1)])
        assertTrue(result.warnings.any { it.contains("CN=Expired") && it.contains("not currently valid") })
        assertTrue(result.warnings.any { it.contains("CN=Future") && it.contains("not currently valid") })
        assertTrue(result.warnings.any { it.contains("is not issued by certificate 2") })
        assertContains(result.output.toString(Charsets.UTF_8), "Not currently valid: expired on")
    }

    @Test
    fun base64DerWithoutArmorIsDecoded() {
        val encoded = Base64.getMimeEncoder().encodeToString(rsaRoot.encoded)
        val result = tool.run(request(encoded))
        assertEquals(CertificateDecoderTool.FORMAT_BASE64, result.details[CertificateDecoderTool.DETAIL_INPUT_FORMAT])
        assertEquals("CN=Example Root", detail(result.details, 1, CertificateDecoderTool.FIELD_SUBJECT))
    }

    @Test
    fun undecodableTextReportsPositionAndSuggestsPemOrDer() {
        val input = request("hello, world")
        val finding = tool.validate(input).single()
        assertEquals(TextPosition(1, 6), finding.position)
        val notice = RemediationCatalog.noticeFor(CertificateDecoderTool.ID, finding)
        assertContains(notice.remediation, "PEM")
        assertContains(notice.remediation, "DER")
        val failure = assertFailsWith<CertificateDecoderParseException> { tool.run(input) }
        assertEquals(finding.reason, failure.reason)
        val runNotice = RemediationCatalog.noticeFor(CertificateDecoderTool.ID, failure, null)
        assertContains(runNotice.remediation, "DER")
    }

    @Test
    fun malformedPemArmorIsLocated() {
        val unterminated = "header\n-----BEGIN CERTIFICATE-----\nMIIB\n"
        assertEquals(TextPosition(2, 1), tool.validate(request(unterminated)).single().position)
        val badCharacter = "-----BEGIN CERTIFICATE-----\nMII*\n-----END CERTIFICATE-----\n"
        val finding = tool.validate(request(badCharacter)).single()
        assertEquals(TextPosition(2, 4), finding.position)
        assertContains(finding.reason, "U+002A")
        val keyOnly = "-----BEGIN PRIVATE KEY-----\nMIIB\n-----END PRIVATE KEY-----\n"
        assertContains(tool.validate(request(keyOnly)).single().reason, "PRIVATE KEY")
    }

    @Test
    fun corruptCertificateInChainIsIdentified() {
        val corrupt = "-----BEGIN CERTIFICATE-----\nMIIBAAAAAAAA\n-----END CERTIFICATE-----\n"
        val text = pem(rsaRoot) + corrupt
        val finding = tool.validate(request(text)).single()
        assertContains(finding.reason, "Certificate 2")
        assertEquals(TextPosition(pem(rsaRoot).count { it == '\n' } + 1, 1), finding.position)
    }

    @Test
    fun corruptBinaryDerHasNoPosition() {
        val bytes = byteArrayOf(0x30, 0x82.toByte(), 0x01, 0x00) + ByteArray(16)
        val finding = tool.validate(request(bytes)).single()
        assertNull(finding.position)
        assertFailsWith<CertificateDecoderParseException> { tool.run(request(bytes)) }
        assertNull(tool.validate(request(ByteArray(0))).single().position)
    }

    @Test
    fun cancelledRequestStops() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request(rsaRoot.encoded, cancelled)) }
    }

    private fun pem(certificate: X509Certificate): String =
        "-----BEGIN CERTIFICATE-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(certificate.encoded) +
            "\n-----END CERTIFICATE-----\n"

    private fun fingerprint(algorithm: String, certificate: X509Certificate): String =
        MessageDigest.getInstance(algorithm).digest(certificate.encoded).joinToString(":") { "%02X".format(it) }

    private companion object {
        val start: Instant = Instant.parse("2024-01-01T00:00:00Z")
        val end: Instant = Instant.parse("2025-01-01T00:00:00Z")
        val rsaKeys: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val rootKeys: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val ecKeys: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val rsaRoot: X509Certificate =
            certificate("CN=Example Root", "CN=Example Root", rootKeys, rootKeys, "SHA256withRSA", start, end, true)
        val rsaLeaf: X509Certificate = certificate(
            "CN=leaf.example.test",
            "CN=Example Root",
            rsaKeys,
            rootKeys,
            "SHA256withRSA",
            start,
            end,
            false,
            BigInteger("1A2B3C", 16)
        )
        val ecRoot: X509Certificate = certificate("CN=EC Root", "CN=EC Root", ecKeys, ecKeys, "SHA256withECDSA", start, end, true)

        fun certificate(
            subject: String,
            issuer: String,
            subjectKeys: KeyPair,
            issuerKeys: KeyPair,
            signatureAlgorithm: String,
            notBefore: Instant,
            notAfter: Instant,
            authority: Boolean,
            serial: BigInteger = BigInteger.valueOf(notBefore.epochSecond)
        ): X509Certificate {
            val utils = JcaX509ExtensionUtils()
            val builder = JcaX509v3CertificateBuilder(
                X500Name(issuer),
                serial,
                Date.from(notBefore),
                Date.from(notAfter),
                X500Name(subject),
                subjectKeys.public
            )
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(authority))
            builder.addExtension(Extension.subjectKeyIdentifier, false, utils.createSubjectKeyIdentifier(subjectKeys.public))
            if (!authority) {
                val names = GeneralNames(
                    arrayOf(GeneralName(GeneralName.dNSName, "leaf.example.test"), GeneralName(GeneralName.iPAddress, "192.0.2.10"))
                )
                val crl = DistributionPoint(
                    DistributionPointName(GeneralNames(GeneralName(GeneralName.uniformResourceIdentifier, "http://crl.example.test/root.crl"))),
                    null,
                    null
                )
                val ocsp = AccessDescription(
                    AccessDescription.id_ad_ocsp,
                    GeneralName(GeneralName.uniformResourceIdentifier, "http://ocsp.example.test")
                )
                val policy = PolicyInformation(
                    ASN1ObjectIdentifier("2.23.140.1.2.1"),
                    DERSequence(PolicyQualifierInfo("https://example.test/cps"))
                )
                builder.addExtension(Extension.authorityKeyIdentifier, false, utils.createAuthorityKeyIdentifier(issuerKeys.public))
                builder.addExtension(Extension.subjectAlternativeName, false, names)
                builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment))
                builder.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
                builder.addExtension(Extension.cRLDistributionPoints, false, CRLDistPoint(arrayOf(crl)))
                builder.addExtension(Extension.authorityInfoAccess, false, AuthorityInformationAccess(ocsp))
                builder.addExtension(Extension.certificatePolicies, false, CertificatePolicies(policy))
                builder.addExtension(Extension.create(ASN1ObjectIdentifier("1.2.3.4.5"), false, DERIA5String("custom")))
            }
            val signer = JcaContentSignerBuilder(signatureAlgorithm).build(issuerKeys.private)
            return JcaX509CertificateConverter().getCertificate(builder.build(signer))
        }
    }
}
