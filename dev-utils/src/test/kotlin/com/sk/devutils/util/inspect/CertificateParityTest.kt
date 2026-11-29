package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.analysis.CertificateSourceFormat
import com.sk.cryptoutils.crypto.analysis.CertificateViewer
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

class CertificateParityTest {
    private val now: Instant = Instant.parse("2024-06-01T12:00:00Z")
    private val viewer = CertificateViewer(Clock.fixed(now, ZoneOffset.UTC))
    private val tool = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC))

    private fun decode(vararg certificates: X509Certificate) = tool.run(
        UtilityRequest(
            input = certificates.joinToString("") { pem(it) }.toByteArray(Charsets.UTF_8),
            secondaryInput = null,
            options = emptyMap(),
            charset = Charsets.UTF_8,
            cancellation = CancellationToken.NEVER,
            progress = ProgressSink.IGNORED
        )
    )

    private fun legacy(vararg certificates: X509Certificate) = viewer.parse(
        ByteArrayOutputStream().also { out -> certificates.forEach { out.write(it.encoded) } }.toByteArray(),
        null,
        CertificateSourceFormat.DER
    )

    @Test
    fun `chain validation verdicts match the viewer for ordered and unordered chains`() {
        listOf(arrayOf(leaf, root), arrayOf(root, leaf), arrayOf(leaf, other)).forEach { chain ->
            val expected = legacy(*chain).chainLinks
            val result = decode(*chain)
            assertEquals(expected.size, result.details.keys.count { it.startsWith("chain.") })
            expected.forEach { link ->
                val state = result.details.getValue(CertificateDecoderTool.chainDetailKey(link.subjectIndex + 1))
                assertEquals(link.verified, state == CertificateDecoderTool.LINK_SIGNED, link.detail)
            }
        }
    }

    @Test
    fun `key usage extended key usage and basic constraints appear for every certificate`() {
        val expected = legacy(leaf, root)
        val result = decode(leaf, root)
        val output = String(result.output, Charsets.UTF_8)
        assertTrue(expected.certificates.any { it.extensions.keyUsage.isNotEmpty() })
        expected.certificates.forEach { certificate ->
            val extensions = certificate.extensions
            (extensions.keyUsage + extensions.extendedKeyUsage + listOfNotNull(extensions.basicConstraints)).forEach {
                assertTrue(output.contains(it), "missing '$it' in $output")
            }
            val number = certificate.index + 1
            assertEquals(
                certificate.selfSigned.toString(),
                result.details[CertificateDecoderTool.certificateDetailKey(number, CertificateDecoderTool.FIELD_SELF_SIGNED)]
            )
            assertEquals(
                certificate.validity.state.name,
                result.details[CertificateDecoderTool.certificateDetailKey(number, CertificateDecoderTool.FIELD_STATUS)]
            )
            assertEquals(
                certificate.fingerprintSha256,
                result.details[CertificateDecoderTool.certificateDetailKey(number, CertificateDecoderTool.FIELD_SHA256_FINGERPRINT)]
            )
        }
    }

    private fun pem(certificate: X509Certificate): String =
        "-----BEGIN CERTIFICATE-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(certificate.encoded) +
            "\n-----END CERTIFICATE-----\n"

    private companion object {
        val start: Instant = Instant.parse("2024-01-01T00:00:00Z")
        val end: Instant = Instant.parse("2025-01-01T00:00:00Z")
        val rootKeys: KeyPair = keys()
        val leafKeys: KeyPair = keys()
        val otherKeys: KeyPair = keys()
        val root: X509Certificate = certificate("CN=Parity Root", "CN=Parity Root", rootKeys, rootKeys, true)
        val leaf: X509Certificate = certificate("CN=parity.example.test", "CN=Parity Root", leafKeys, rootKeys, false)
        val other: X509Certificate = certificate("CN=Other Root", "CN=Other Root", otherKeys, otherKeys, true)

        fun keys(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

        fun certificate(
            subject: String,
            issuer: String,
            subjectKeys: KeyPair,
            issuerKeys: KeyPair,
            authority: Boolean
        ): X509Certificate {
            val builder = JcaX509v3CertificateBuilder(
                X500Name(issuer),
                BigInteger.valueOf(subject.hashCode().toLong() and 0xFFFFFF),
                Date.from(start),
                Date.from(end),
                X500Name(subject),
                subjectKeys.public
            )
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(authority))
            val usage = if (authority) KeyUsage.keyCertSign or KeyUsage.cRLSign else KeyUsage.digitalSignature
            builder.addExtension(Extension.keyUsage, true, KeyUsage(usage))
            if (!authority) {
                builder.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
            }
            val signer = JcaContentSignerBuilder("SHA256withECDSA").build(issuerKeys.private)
            return JcaX509CertificateConverter().getCertificate(builder.build(signer))
        }
    }
}
