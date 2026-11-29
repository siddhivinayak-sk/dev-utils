package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import javax.security.auth.x500.X500Principal
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AccessDescription
import org.bouncycastle.asn1.x509.AuthorityInformationAccess
import org.bouncycastle.asn1.x509.AuthorityKeyIdentifier
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.CRLDistPoint
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.DisplayText
import org.bouncycastle.asn1.x509.DistributionPoint
import org.bouncycastle.asn1.x509.DistributionPointName
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.PolicyInformation
import org.bouncycastle.asn1.x509.PolicyQualifierId
import org.bouncycastle.asn1.x509.PolicyQualifierInfo
import org.bouncycastle.asn1.x509.SubjectKeyIdentifier
import org.bouncycastle.asn1.x509.UserNotice
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class CertificateDecoderCasesTest {

    private val tool = CertificateDecoderTool(Clock.fixed(NOW, ZoneOffset.UTC))

    @ParameterizedTest(name = "{0}")
    @MethodSource("fieldCases")
    fun fieldsAreDecodedForEveryKeyAndSignatureAlgorithm(case: FieldCase) {
        val certificate = certificate(
            case.subject,
            case.keys,
            issuer = FIELD_ISSUER,
            algorithm = case.algorithm,
            serial = case.serial,
            notBefore = case.notBefore,
            notAfter = case.notAfter
        )
        val result = tool.run(request(pem(certificate)))
        val expected = linkedMapOf(
            CertificateDecoderTool.FIELD_SUBJECT to case.expectedSubject,
            CertificateDecoderTool.FIELD_ISSUER to FIELD_ISSUER,
            CertificateDecoderTool.FIELD_SERIAL_NUMBER to case.serialHex,
            CertificateDecoderTool.FIELD_NOT_BEFORE to case.notBeforeText,
            CertificateDecoderTool.FIELD_NOT_AFTER to case.notAfterText,
            CertificateDecoderTool.FIELD_PUBLIC_KEY_ALGORITHM to case.keyAlgorithm,
            CertificateDecoderTool.FIELD_PUBLIC_KEY_SIZE to case.keySize,
            CertificateDecoderTool.FIELD_SIGNATURE_ALGORITHM to case.signature,
            CertificateDecoderTool.FIELD_SHA1_FINGERPRINT to fingerprint("SHA-1", certificate),
            CertificateDecoderTool.FIELD_SHA256_FINGERPRINT to fingerprint("SHA-256", certificate),
            CertificateDecoderTool.FIELD_SELF_SIGNED to "false",
            CertificateDecoderTool.FIELD_EXTENSION_COUNT to "0",
            CertificateDecoderTool.FIELD_EXTENSIONS to ""
        )
        expected.forEach { (field, value) -> assertEquals(value, detail(result, 1, field), field) }
        val lines = outputLines(result)
        listOf(
            "  Subject: ${case.expectedSubject}",
            "  Issuer: $FIELD_ISSUER",
            "  Serial number: ${case.serialHex}",
            "  Valid from: ${case.notBeforeText}",
            "  Valid until: ${case.notAfterText}",
            "  Public key: ${case.keyAlgorithm}, ${case.keySize}",
            "  Signature algorithm: ${case.signature} (OID ${case.signatureOid})",
            "  Self-signed: No",
            "  SHA-1 fingerprint: ${fingerprint("SHA-1", certificate)}",
            "  SHA-256 fingerprint: ${fingerprint("SHA-256", certificate)}",
            "  Extensions: None"
        ).forEach { assertTrue(it in lines, "\"$it\" missing from $lines") }
        val preview = result.preview as PreviewModel.GroupedLists
        assertEquals(listOf("Certificate 1 of 1: ${case.expectedSubject}"), preview.groups.keys.toList())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("formatCases")
    fun everyInputFormYieldsTheSameCertificateAndFingerprints(case: FormatCase) {
        val result = tool.run(request(case.encode(FORMAT_PROBE)))
        assertEquals(case.format, result.details[CertificateDecoderTool.DETAIL_INPUT_FORMAT])
        assertEquals("1", result.details[CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT])
        assertEquals("CN=Format Probe", detail(result, 1, CertificateDecoderTool.FIELD_SUBJECT))
        val sha1 = fingerprint("SHA-1", FORMAT_PROBE)
        val sha256 = fingerprint("SHA-256", FORMAT_PROBE)
        assertEquals(59, sha1.length)
        assertEquals(95, sha256.length)
        assertEquals(sha1, detail(result, 1, CertificateDecoderTool.FIELD_SHA1_FINGERPRINT))
        assertEquals(sha256, detail(result, 1, CertificateDecoderTool.FIELD_SHA256_FINGERPRINT))
        assertEquals(case.formatText, outputLines(result)[1].removePrefix("Input format: "))
        assertEquals(emptyList(), result.warnings)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("extensionCases")
    fun extensionIsRenderedExactlyWithItsCriticalFlag(case: ExtensionCase) {
        val certificate = certificate("CN=Extension Probe", EC_256, extensions = listOf(case.extension))
        val result = tool.run(request(pem(certificate)))
        val oid = case.extension.extnId.id
        assertEquals(oid, detail(result, 1, CertificateDecoderTool.FIELD_EXTENSIONS))
        assertEquals("1", detail(result, 1, CertificateDecoderTool.FIELD_EXTENSION_COUNT))
        assertEquals(listOf(case.heading to case.values), extensionBlocks(result).toList())
        val rows = (result.preview as PreviewModel.GroupedLists).groups.values.single()
        assertTrue("${case.heading}: ${case.values.joinToString(", ")}" in rows, rows.toString())
        assertTrue("  Extensions: 1" in outputLines(result))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("chainCases")
    fun chainIsDecodedInOrderWithLinkStatesAndTerminal(case: ChainCase) {
        val result = tool.run(request(case.certificates.joinToString("") { pem(it) }))
        val count = case.certificates.size
        assertEquals(count.toString(), result.details[CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT])
        case.certificates.forEachIndexed { index, certificate ->
            val number = index + 1
            assertEquals(certificate.subjectX500Principal.name, detail(result, number, CertificateDecoderTool.FIELD_SUBJECT))
            assertEquals(fingerprint("SHA-1", certificate), detail(result, number, CertificateDecoderTool.FIELD_SHA1_FINGERPRINT))
            assertEquals(fingerprint("SHA-256", certificate), detail(result, number, CertificateDecoderTool.FIELD_SHA256_FINGERPRINT))
            assertEquals(case.selfSigned[index].toString(), detail(result, number, CertificateDecoderTool.FIELD_SELF_SIGNED))
        }
        assertEquals(case.states, (1 until count).map { result.details[CertificateDecoderTool.chainDetailKey(it)] })
        assertNull(result.details[CertificateDecoderTool.chainDetailKey(count)])
        val lines = outputLines(result)
        val headings = (1..count).map { lines.indexOf("Certificate $it of $count") }
        assertTrue(headings.all { it >= 0 } && headings == headings.sorted(), headings.toString())
        val chainIndex = lines.indexOf("Chain")
        val chain = if (chainIndex < 0) emptyList() else lines.drop(chainIndex + 1).map { it.removePrefix("  ") }
        assertEquals(case.lines, chain)
        val groups = (result.preview as PreviewModel.GroupedLists).groups
        assertEquals(case.lines.ifEmpty { null }, groups["Chain"])
        assertEquals(count + if (case.lines.isEmpty()) 0 else 1, groups.size)
        val broken = case.states.indices.filter { case.states[it] != CertificateDecoderTool.LINK_SIGNED }
        assertEquals(broken.map { case.lines[it] }, result.warnings)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("validityCases")
    fun validityIsInclusiveOfNotBeforeAndNotAfter(case: ValidityCase) {
        val clocked = CertificateDecoderTool(Clock.fixed(case.now, ZoneOffset.UTC))
        val result = clocked.run(request(pem(VALIDITY_WINDOW)))
        assertEquals(case.state, detail(result, 1, CertificateDecoderTool.FIELD_STATUS))
        val valid = if (case.state == CertificateDecoderTool.STATUS_VALID) "1" else "0"
        assertEquals(valid, result.details[CertificateDecoderTool.DETAIL_VALID_COUNT])
        assertEquals("2024-01-01T00:00:00Z", detail(result, 1, CertificateDecoderTool.FIELD_NOT_BEFORE))
        assertEquals("2025-01-01T00:00:00Z", detail(result, 1, CertificateDecoderTool.FIELD_NOT_AFTER))
        assertTrue("  Status: ${case.status}" in outputLines(result), outputLines(result).toString())
        assertEquals(listOfNotNull(case.warning), result.warnings)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("textFailureCases")
    fun undecodableInputReportsReasonPositionAndRemedy(case: FailureCase) = assertFailure(case)

    @ParameterizedTest(name = "{0}")
    @MethodSource("pemFailureCases")
    fun malformedPemReportsReasonPositionAndRemedy(case: FailureCase) = assertFailure(case)

    @ParameterizedTest(name = "{0}")
    @MethodSource("skipCases")
    fun nonCertificateBlocksAreSkippedWithAWarning(case: SkipCase) {
        assertEquals(emptyList(), tool.validate(request(case.text)))
        val result = tool.run(request(case.text))
        assertEquals(CertificateDecoderTool.FORMAT_PEM, result.details[CertificateDecoderTool.DETAIL_INPUT_FORMAT])
        assertEquals(case.subjects.size.toString(), result.details[CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT])
        case.subjects.forEachIndexed { index, subject ->
            assertEquals(subject, detail(result, index + 1, CertificateDecoderTool.FIELD_SUBJECT))
        }
        assertEquals(case.skipped, result.details[CertificateDecoderTool.DETAIL_SKIPPED_BLOCKS])
        assertEquals(case.warnings, result.warnings)
    }

    private fun assertFailure(case: FailureCase) {
        val input = request(case.input)
        val finding = tool.validate(input).single()
        if (case.exact) assertEquals(case.reason, finding.reason) else assertTrue(finding.reason.startsWith(case.reason), finding.reason)
        assertEquals(case.position, finding.position)
        val remediation = case.position?.let { "Correct the input at line ${it.line}, column ${it.column}. $POSITION_HINT" } ?: INPUT_HINT
        val notice = RemediationCatalog.noticeFor(CertificateDecoderTool.ID, finding)
        assertEquals(remediation, notice.remediation)
        assertEquals(case.position, notice.position)
        val failure = assertFailsWith<CertificateDecoderParseException> { tool.run(input) }
        assertEquals(finding.reason, failure.reason)
        assertEquals(finding.reason, failure.message)
        assertEquals(case.position, failure.position)
        assertEquals(case.offset, failure.offset)
        assertEquals(case.offset, failure.errorOffset)
        assertEquals(case.caused, failure.cause != null)
        assertEquals(INPUT_HINT, RemediationCatalog.noticeFor(CertificateDecoderTool.ID, failure, null).remediation)
    }

    private fun request(input: ByteArray) = UtilityRequest(
        input = input,
        secondaryInput = null,
        options = emptyMap(),
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    private fun request(text: String) = request(text.toByteArray(Charsets.UTF_8))

    private fun detail(result: UtilityResult, number: Int, field: String): String? =
        result.details[CertificateDecoderTool.certificateDetailKey(number, field)]

    private fun outputLines(result: UtilityResult): List<String> = result.output.toString(Charsets.UTF_8).lines()

    private fun extensionBlocks(result: UtilityResult): Map<String, List<String>> {
        val blocks = LinkedHashMap<String, MutableList<String>>()
        var current: MutableList<String>? = null
        for (line in outputLines(result)) {
            current = when {
                line.startsWith(" ".repeat(6)) -> current?.also { it += line.substring(6) }
                line.startsWith(" ".repeat(4)) -> ArrayList<String>().also { blocks[line.substring(4)] = it }
                else -> null
            }
        }
        return blocks
    }

    data class FieldCase(
        val label: String,
        val subject: String,
        val keys: KeyPair,
        val algorithm: String,
        val keyAlgorithm: String,
        val keySize: String,
        val signature: String,
        val signatureOid: String,
        val serial: BigInteger = BigInteger.ONE,
        val serialHex: String = "1",
        val notBefore: Instant = START,
        val notAfter: Instant = END,
        val notBeforeText: String = "2024-01-01T00:00:00Z",
        val notAfterText: String = "2025-01-01T00:00:00Z",
        val expectedSubject: String = subject
    ) {
        override fun toString(): String = label
    }

    data class FormatCase(
        val label: String,
        val format: String,
        val formatText: String,
        val encode: (X509Certificate) -> ByteArray
    ) {
        override fun toString(): String = label
    }

    data class ExtensionCase(val label: String, val extension: Extension, val heading: String, val values: List<String>) {
        override fun toString(): String = label
    }

    data class ChainCase(
        val label: String,
        val certificates: List<X509Certificate>,
        val selfSigned: List<Boolean>,
        val states: List<String>,
        val lines: List<String>
    ) {
        override fun toString(): String = label
    }

    data class ValidityCase(val label: String, val now: Instant, val state: String, val status: String, val warning: String?) {
        override fun toString(): String = label
    }

    data class FailureCase(
        val label: String,
        val input: ByteArray,
        val reason: String,
        val exact: Boolean,
        val position: TextPosition?,
        val offset: Int,
        val caused: Boolean
    ) {
        override fun toString(): String = label
    }

    data class SkipCase(
        val label: String,
        val text: String,
        val subjects: List<String>,
        val skipped: String,
        val warnings: List<String>
    ) {
        override fun toString(): String = label
    }

    companion object {
        private val NOW: Instant = Instant.parse("2024-06-01T12:00:00Z")
        private val START: Instant = Instant.parse("2024-01-01T00:00:00Z")
        private val END: Instant = Instant.parse("2025-01-01T00:00:00Z")
        private const val FIELD_ISSUER = "CN=Field Issuer,O=Example"
        private const val BEGIN = "-----BEGIN CERTIFICATE-----"
        private const val END_LINE = "-----END CERTIFICATE-----"
        private const val PEM_DER_TAIL = "in PEM form (-----BEGIN CERTIFICATE----- followed by Base64 data and " +
            "-----END CERTIFICATE-----) or load a binary DER file such as .cer, .crt, or .der."
        private const val POSITION_HINT = "Provide the certificate $PEM_DER_TAIL"
        private const val INPUT_HINT = "Provide an X.509 certificate $PEM_DER_TAIL"
        private const val EMPTY = "The input is empty. Paste a PEM certificate or load a DER certificate file."
        private const val BINARY = "The input is neither PEM text nor a binary DER X.509 certificate."
        private const val BASE64_PREFIX = "The input is not a PEM or DER certificate. The Base64 data could not be decoded: "
        private const val DER_PREFIX = "The input could not be decoded as an X.509 certificate: "
        private const val PEM_BASE64_PREFIX =
            "The Base64 data in the PEM block BEGIN CERTIFICATE is truncated or incorrectly padded: "
        private const val UNTERMINATED =
            "The PEM block BEGIN CERTIFICATE has no matching -----END CERTIFICATE----- line."
        private const val CHAIN_ROOT = "CN=Chain Root,O=Example"
        private const val VALIDITY_SUBJECT = "CN=Validity Window"
        private val BC_PROVIDER = BouncyCastleProvider()

        private val RSA_2048: KeyPair = rsa(2048)
        private val RSA_3072: KeyPair = rsa(3072)
        private val EC_256: KeyPair = ec("secp256r1")
        private val EC_384: KeyPair = ec("secp384r1")
        private val EC_521: KeyPair = ec("secp521r1")
        private val ED25519: KeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        private val ED448: KeyPair = KeyPairGenerator.getInstance("Ed448").generateKeyPair()

        private val FORMAT_PROBE: X509Certificate = certificate("CN=Format Probe", EC_256)
        private val VALIDITY_WINDOW: X509Certificate = certificate(VALIDITY_SUBJECT, EC_256)
        private val ROOT: X509Certificate = certificate(CHAIN_ROOT, RSA_2048, algorithm = "SHA256withRSA")
        private val INTERMEDIATE: X509Certificate = certificate(
            "CN=Chain Intermediate,O=Example",
            EC_256,
            issuer = CHAIN_ROOT,
            signer = RSA_2048,
            algorithm = "SHA256withRSA"
        )
        private val LEAF: X509Certificate =
            certificate("CN=chain.example.test", EC_384, issuer = "CN=Chain Intermediate,O=Example", signer = EC_256)
        private val DIRECT: X509Certificate =
            certificate("CN=direct.example.test", EC_384, issuer = CHAIN_ROOT, signer = RSA_2048, algorithm = "SHA256withRSA")
        private val IMPOSTOR: X509Certificate = certificate(CHAIN_ROOT, EC_521, algorithm = "SHA512withECDSA")
        private val UNRELATED: X509Certificate = certificate("CN=Unrelated Root", ED25519, algorithm = "Ed25519")
        private val PSEUDO_SELF: X509Certificate = certificate("CN=Not Really Self", EC_256, signer = EC_384)

        private fun rsa(bits: Int): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(bits) }.generateKeyPair()

        private fun ec(curve: String): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(curve)) }.generateKeyPair()

        fun certificate(
            subject: String,
            keys: KeyPair,
            issuer: String = subject,
            signer: KeyPair = keys,
            algorithm: String = "SHA256withECDSA",
            serial: BigInteger = BigInteger.TEN,
            notBefore: Instant = START,
            notAfter: Instant = END,
            extensions: List<Extension> = emptyList()
        ): X509Certificate {
            val builder = JcaX509v3CertificateBuilder(
                X500Principal(issuer),
                serial,
                Date.from(notBefore),
                Date.from(notAfter),
                X500Principal(subject),
                keys.public
            )
            extensions.forEach { builder.addExtension(it) }
            val content = JcaContentSignerBuilder(algorithm)
            if (algorithm.endsWith("MGF1")) content.setProvider(BC_PROVIDER)
            return JcaX509CertificateConverter().getCertificate(builder.build(content.build(signer.private)))
        }

        fun pem(certificate: X509Certificate): String =
            "$BEGIN\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(certificate.encoded) + "\n$END_LINE\n"

        fun fingerprint(algorithm: String, certificate: X509Certificate): String =
            hex(MessageDigest.getInstance(algorithm).digest(certificate.encoded))

        private fun hex(bytes: ByteArray): String = bytes.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }

        private fun ascending(size: Int): ByteArray = ByteArray(size) { it.toByte() }

        private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

        private fun unknown(oid: String, critical: Boolean, inner: Int): Extension =
            Extension.create(ASN1ObjectIdentifier(oid), critical, DEROctetString(ascending(inner)))

        private fun names(vararg names: GeneralName): GeneralNames = GeneralNames(arrayOf(*names))

        private fun uri(value: String): GeneralName = GeneralName(GeneralName.uniformResourceIdentifier, value)

        private fun directory(value: String): GeneralName = GeneralName(X500Name(value))

        private fun body(certificate: X509Certificate): List<String> = pem(certificate).lines().drop(1).takeWhile { it != END_LINE }

        private fun position(line: Int, column: Int) = TextPosition(line, column)

        private fun text(label: String, text: String, reason: String, position: TextPosition?, offset: Int) =
            FailureCase(label, text.toByteArray(Charsets.UTF_8), reason, true, position, offset, false)

        private fun prefix(label: String, text: String, reason: String, position: TextPosition?, offset: Int, caused: Boolean) =
            FailureCase(label, text.toByteArray(Charsets.UTF_8), reason, false, position, offset, caused)

        private fun character(shown: String) =
            "The input is not a PEM or DER certificate. The character $shown is not valid in PEM or Base64 DER data."

        private fun pemCharacter(shown: String) =
            "The PEM block BEGIN CERTIFICATE contains the character $shown, which is not valid Base64."

        private fun status(days: Int) = "Valid until 2025-01-01T00:00:00Z ($days days remaining)"

        private fun expired(days: Int) = "Not currently valid: expired on 2025-01-01T00:00:00Z ($days days ago)"

        private fun pending(days: Int) = "Not currently valid: not valid before 2024-01-01T00:00:00Z (starts in $days days)"

        private fun signed(from: Int) = "Certificate $from is signed by certificate ${from + 1}."

        private fun root(number: Int) = "Certificate $number is self-signed."

        private fun open(number: Int, issuer: String) =
            "Certificate $number was issued by $issuer, which is not included in the input."

        private fun nameMatch(from: Int) = "Certificate $from names certificate ${from + 1} as its issuer, " +
            "but its signature does not verify with the key of certificate ${from + 1}."

        private fun unrelated(from: Int, issuer: String, next: String) =
            "Certificate $from is not issued by certificate ${from + 1}: its issuer is $issuer, " +
                "but the subject of certificate ${from + 1} is $next."

        @JvmStatic
        fun fieldCases(): List<FieldCase> = listOf(
            FieldCase(
                "RSA 2048 SHA256withRSA serial 1", "CN=leaf.example.test,O=Example Corp,C=US", RSA_2048,
                "SHA256withRSA", "RSA", "2048 bits", "SHA256withRSA", "1.2.840.113549.1.1.11"
            ),
            FieldCase(
                "RSA 3072 SHA512withRSA leading zero serial", "CN=Ann+OU=Engineering,O=Example,C=DE", RSA_3072,
                "SHA512withRSA", "RSA", "3072 bits", "SHA512withRSA", "1.2.840.113549.1.1.13",
                serial = BigInteger("0ABC", 16), serialHex = "ABC"
            ),
            FieldCase(
                "RSA 2048 RSASSA-PSS 20 byte serial", "CN=PSS Signer", RSA_2048,
                "SHA256withRSAandMGF1", "RSA", "2048 bits", "RSASSA-PSS", "1.2.840.113549.1.1.10",
                serial = BigInteger("7F" + "FF".repeat(19), 16), serialHex = "7F" + "FF".repeat(19)
            ),
            FieldCase(
                "EC P-256 SHA256withECDSA Unicode subject", "CN=Zoë Ünïcödé,O=Grüße GmbH,C=DE", EC_256,
                "SHA256withECDSA", "EC", "P-256, 256 bits", "SHA256withECDSA", "1.2.840.10045.4.3.2"
            ),
            FieldCase(
                "EC P-384 SHA384withECDSA high bit serial", "CN=P-384 Service,O=Example", EC_384,
                "SHA384withECDSA", "EC", "P-384, 384 bits", "SHA384withECDSA", "1.2.840.10045.4.3.3",
                serial = BigInteger("80" + "00".repeat(15), 16), serialHex = "80" + "00".repeat(15)
            ),
            FieldCase(
                "EC P-521 SHA512withECDSA CJK subject", "CN=日本語の証明書,O=例", EC_521,
                "SHA512withECDSA", "EC", "P-521, 521 bits", "SHA512withECDSA", "1.2.840.10045.4.3.4",
                serial = BigInteger("000000FF", 16), serialHex = "FF"
            ),
            FieldCase(
                "Ed25519 escaped subject", "CN=Smith\\, John,O=Acme \\+ Co", ED25519,
                "Ed25519", "Ed25519", "256 bits", "Ed25519", "1.3.101.112"
            ),
            FieldCase(
                "Ed448 domain components", "CN=Ed448 Device,DC=example,DC=test", ED448,
                "Ed448", "Ed448", "448 bits", "Ed448", "1.3.101.113"
            ),
            FieldCase(
                "multi-valued RDN in DER set order", "OU=Eng+CN=Ann,O=Example", RSA_2048,
                "SHA256withRSA", "RSA", "2048 bits", "SHA256withRSA", "1.2.840.113549.1.1.11",
                expectedSubject = "CN=Ann+OU=Eng,O=Example"
            ),
            FieldCase(
                "UTCTime lower and upper bounds", "CN=UTCTime Range", EC_256,
                "SHA256withECDSA", "EC", "P-256, 256 bits", "SHA256withECDSA", "1.2.840.10045.4.3.2",
                notBefore = Instant.parse("1950-01-01T00:00:00Z"), notAfter = Instant.parse("2049-12-31T23:59:59Z"),
                notBeforeText = "1950-01-01T00:00:00Z", notAfterText = "2049-12-31T23:59:59Z"
            ),
            FieldCase(
                "GeneralizedTime drops milliseconds", "CN=GeneralizedTime Range", EC_256,
                "SHA256withECDSA", "EC", "P-256, 256 bits", "SHA256withECDSA", "1.2.840.10045.4.3.2",
                notBefore = Instant.parse("1949-12-31T23:59:59.750Z"), notAfter = Instant.parse("2050-01-01T00:00:00.999Z"),
                notBeforeText = "1949-12-31T23:59:59Z", notAfterText = "2050-01-01T00:00:00Z"
            ),
            FieldCase(
                "no well-defined expiration date", "CN=Forever", EC_256,
                "SHA256withECDSA", "EC", "P-256, 256 bits", "SHA256withECDSA", "1.2.840.10045.4.3.2",
                notAfter = Instant.parse("9999-12-31T23:59:59Z"), notAfterText = "9999-12-31T23:59:59Z"
            )
        )

        @JvmStatic
        fun formatCases(): List<FormatCase> {
            val pemText = "PEM"
            val base64Text = "Base64-encoded DER without PEM armor"
            val armored = CertificateDecoderTool.FORMAT_PEM
            val base64 = CertificateDecoderTool.FORMAT_BASE64
            return listOf(
                FormatCase("PEM with LF line endings", armored, pemText) { pem(it).toByteArray() },
                FormatCase("PEM with CRLF and surrounding text", armored, pemText) {
                    ("Subject: probe\r\n" + pem(it).replace("\n", "\r\n") + "trailing note\r\n").toByteArray()
                },
                FormatCase("PEM with byte order mark", armored, pemText) { ("\uFEFF" + pem(it)).toByteArray(Charsets.UTF_8) },
                FormatCase("PEM with X509 CERTIFICATE label", armored, pemText) {
                    pem(it).replace("BEGIN CERTIFICATE", "BEGIN X509 CERTIFICATE").replace("END CERTIFICATE", "END X509 CERTIFICATE")
                        .toByteArray()
                },
                FormatCase("PEM with indented body lines", armored, pemText) { certificate ->
                    "$BEGIN\n${body(certificate).joinToString("") { "    $it\n" }}$END_LINE\n".toByteArray()
                },
                FormatCase("binary DER", CertificateDecoderTool.FORMAT_DER, "DER") { it.encoded },
                FormatCase("MIME Base64 DER", base64, base64Text) { Base64.getMimeEncoder().encode(it.encoded) },
                FormatCase("single-line padded Base64 DER", base64, base64Text) { Base64.getEncoder().encode(it.encoded) },
                FormatCase("URL-safe unpadded Base64 DER", base64, base64Text) {
                    Base64.getUrlEncoder().withoutPadding().encode(it.encoded)
                },
                FormatCase("Base64 DER between blank lines", base64, base64Text) {
                    ("\n\n  " + Base64.getEncoder().encodeToString(it.encoded) + "  \n\n").toByteArray()
                }
            )
        }

        @JvmStatic
        fun extensionCases(): List<ExtensionCase> {
            val san = "Subject Alternative Name (2.5.29.17)"
            val keyUsage = "Key Usage (2.5.29.15), critical"
            val constraints = "Basic Constraints (2.5.29.19), critical"
            val aki = "Authority Key Identifier (2.5.29.35)"
            val all = KeyUsage.digitalSignature or KeyUsage.nonRepudiation or KeyUsage.keyEncipherment or
                KeyUsage.dataEncipherment or KeyUsage.keyAgreement or KeyUsage.keyCertSign or KeyUsage.cRLSign or
                KeyUsage.encipherOnly or KeyUsage.decipherOnly
            val notice = PolicyQualifierInfo(PolicyQualifierId.id_qt_unotice, UserNotice(null, DisplayText("Testing only")))
            val validated = PolicyInformation(
                ASN1ObjectIdentifier("2.23.140.1.2.2"),
                DERSequence(arrayOf<ASN1Encodable>(PolicyQualifierInfo("https://example.test/cps"), notice))
            )
            val purposes = arrayOf(
                KeyPurposeId.id_kp_serverAuth,
                KeyPurposeId.id_kp_clientAuth,
                KeyPurposeId.id_kp_codeSigning,
                KeyPurposeId.id_kp_emailProtection,
                KeyPurposeId.id_kp_timeStamping,
                KeyPurposeId.id_kp_OCSPSigning,
                KeyPurposeId.getInstance(ASN1ObjectIdentifier("1.3.6.1.4.1.55555.3.1"))
            )
            val crls = arrayOf(
                DistributionPoint(DistributionPointName(names(uri("http://crl.example.test/a.crl"))), null, null),
                DistributionPoint(
                    DistributionPointName(names(uri("http://crl2.example.test/b.crl"))),
                    null,
                    names(directory("CN=CRL Issuer"))
                )
            )
            val access = AuthorityInformationAccess(
                arrayOf(
                    AccessDescription(AccessDescription.id_ad_ocsp, uri("http://ocsp.example.test")),
                    AccessDescription(AccessDescription.id_ad_caIssuers, uri("http://ca.example.test/root.cer"))
                )
            )
            val head65 = hex(bytes(0x04, 0x3F) + ascending(62))
            val head300 = hex(bytes(0x04, 0x82, 0x01, 0x28) + ascending(60))
            return listOf(
                ExtensionCase(
                    "SAN with DNS IP email and URI",
                    Extension(
                        Extension.subjectAlternativeName,
                        false,
                        DEROctetString(
                            names(
                                GeneralName(GeneralName.dNSName, "leaf.example.test"),
                                GeneralName(GeneralName.dNSName, "*.example.test"),
                                GeneralName(GeneralName.iPAddress, "192.0.2.10"),
                                GeneralName(GeneralName.iPAddress, "2001:db8::1"),
                                GeneralName(GeneralName.rfc822Name, "ops@example.test"),
                                uri("https://example.test/path")
                            )
                        )
                    ),
                    san,
                    listOf(
                        "DNS:leaf.example.test",
                        "DNS:*.example.test",
                        "IP:192.0.2.10",
                        "IP:2001:db8:0:0:0:0:0:1",
                        "email:ops@example.test",
                        "URI:https://example.test/path"
                    )
                ),
                ExtensionCase(
                    "critical SAN with one email",
                    Extension.create(Extension.subjectAlternativeName, true, names(GeneralName(GeneralName.rfc822Name, "a@b.test"))),
                    "$san, critical",
                    listOf("email:a@b.test")
                ),
                ExtensionCase(
                    "CA key usage",
                    Extension.create(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign or KeyUsage.digitalSignature)),
                    keyUsage,
                    listOf("digitalSignature", "keyCertSign", "cRLSign")
                ),
                ExtensionCase(
                    "every key usage bit",
                    Extension.create(Extension.keyUsage, true, KeyUsage(all)),
                    keyUsage,
                    listOf(
                        "digitalSignature", "nonRepudiation", "keyEncipherment", "dataEncipherment", "keyAgreement",
                        "keyCertSign", "cRLSign", "encipherOnly", "decipherOnly"
                    )
                ),
                ExtensionCase(
                    "extended key usage with a private purpose",
                    Extension.create(Extension.extendedKeyUsage, false, ExtendedKeyUsage(purposes)),
                    "Extended Key Usage (2.5.29.37)",
                    listOf(
                        "serverAuth", "clientAuth", "codeSigning", "emailProtection", "timeStamping", "ocspSigning",
                        "1.3.6.1.4.1.55555.3.1"
                    )
                ),
                ExtensionCase(
                    "CA basic constraints pathLen 0",
                    Extension.create(Extension.basicConstraints, true, BasicConstraints(0)),
                    constraints,
                    listOf("CA:true, pathLen:0")
                ),
                ExtensionCase(
                    "CA basic constraints pathLen 3",
                    Extension.create(Extension.basicConstraints, true, BasicConstraints(3)),
                    constraints,
                    listOf("CA:true, pathLen:3")
                ),
                ExtensionCase(
                    "CA basic constraints without pathLen",
                    Extension.create(Extension.basicConstraints, false, BasicConstraints(true)),
                    "Basic Constraints (2.5.29.19)",
                    listOf("CA:true")
                ),
                ExtensionCase(
                    "end-entity basic constraints",
                    Extension.create(Extension.basicConstraints, true, BasicConstraints(false)),
                    constraints,
                    listOf("CA:false")
                ),
                ExtensionCase(
                    "subject key identifier",
                    Extension.create(Extension.subjectKeyIdentifier, false, SubjectKeyIdentifier(bytes(0x00, 0x1F, 0xA0, 0xFF, 0x7E))),
                    "Subject Key Identifier (2.5.29.14)",
                    listOf("00:1F:A0:FF:7E")
                ),
                ExtensionCase(
                    "authority key identifier key id only",
                    Extension.create(Extension.authorityKeyIdentifier, false, AuthorityKeyIdentifier(bytes(0x0A, 0x0B, 0x0C))),
                    aki,
                    listOf("keyid:0A:0B:0C")
                ),
                ExtensionCase(
                    "authority key identifier with issuer and serial",
                    Extension.create(
                        Extension.authorityKeyIdentifier,
                        false,
                        AuthorityKeyIdentifier(bytes(1, 2, 3, 4), names(directory("CN=Example Root,O=Example")), BigInteger.valueOf(12345))
                    ),
                    aki,
                    listOf("keyid:01:02:03:04", "issuer:dirName:CN=Example Root,O=Example", "serial:3039")
                ),
                ExtensionCase(
                    "authority key identifier issuer and serial only",
                    Extension.create(
                        Extension.authorityKeyIdentifier,
                        false,
                        AuthorityKeyIdentifier(names(directory("CN=Old Root")), BigInteger.valueOf(255))
                    ),
                    aki,
                    listOf("issuer:dirName:CN=Old Root", "serial:FF")
                ),
                ExtensionCase(
                    "CRL distribution points with CRL issuer",
                    Extension.create(Extension.cRLDistributionPoints, false, CRLDistPoint(crls)),
                    "CRL Distribution Points (2.5.29.31)",
                    listOf("URI:http://crl.example.test/a.crl", "URI:http://crl2.example.test/b.crl", "crlIssuer:dirName:CN=CRL Issuer")
                ),
                ExtensionCase(
                    "authority information access OCSP and CA issuers",
                    Extension.create(Extension.authorityInfoAccess, false, access),
                    "Authority Information Access (1.3.6.1.5.5.7.1.1)",
                    listOf("OCSP - URI:http://ocsp.example.test", "CA Issuers - URI:http://ca.example.test/root.cer")
                ),
                ExtensionCase(
                    "certificate policies with CPS and user notice",
                    Extension.create(
                        Extension.certificatePolicies,
                        false,
                        CertificatePolicies(
                            arrayOf(
                                validated,
                                PolicyInformation(ASN1ObjectIdentifier("2.5.29.32.0")),
                                PolicyInformation(ASN1ObjectIdentifier("1.3.6.1.4.1.55555.1.2"))
                            )
                        )
                    ),
                    "Certificate Policies (2.5.29.32)",
                    listOf(
                        "2.23.140.1.2.2 (CA/B Forum Organization Validated); CPS: https://example.test/cps; User Notice: Testing only",
                        "2.5.29.32.0 (anyPolicy)",
                        "1.3.6.1.4.1.55555.1.2"
                    )
                ),
                ExtensionCase(
                    "private OID shown as hex",
                    Extension.create(ASN1ObjectIdentifier("1.3.6.1.4.1.55555.7"), false, DEROctetString(bytes(0xCA, 0xFE))),
                    "1.3.6.1.4.1.55555.7 (1.3.6.1.4.1.55555.7)",
                    listOf("04:02:CA:FE")
                ),
                ExtensionCase(
                    "critical private OID of exactly 64 bytes",
                    unknown("1.3.6.1.4.1.55555.8", true, 62),
                    "1.3.6.1.4.1.55555.8 (1.3.6.1.4.1.55555.8), critical",
                    listOf(hex(bytes(0x04, 0x3E) + ascending(62)))
                ),
                ExtensionCase(
                    "private OID of 65 bytes is truncated",
                    unknown("1.3.6.1.4.1.55555.9", false, 63),
                    "1.3.6.1.4.1.55555.9 (1.3.6.1.4.1.55555.9)",
                    listOf("$head65... (65 bytes)")
                ),
                ExtensionCase(
                    "private OID of 300 bytes is truncated",
                    unknown("1.3.6.1.4.1.55555.10", false, 296),
                    "1.3.6.1.4.1.55555.10 (1.3.6.1.4.1.55555.10)",
                    listOf("$head300... (300 bytes)")
                )
            )
        }

        @JvmStatic
        fun chainCases(): List<ChainCase> {
            val signedLink = CertificateDecoderTool.LINK_SIGNED
            return listOf(
                ChainCase("single self-signed root", listOf(ROOT), listOf(true), emptyList(), emptyList()),
                ChainCase("single leaf without issuer", listOf(DIRECT), listOf(false), emptyList(), emptyList()),
                ChainCase(
                    "leaf and root",
                    listOf(DIRECT, ROOT),
                    listOf(false, true),
                    listOf(signedLink),
                    listOf(signed(1), root(2))
                ),
                ChainCase(
                    "leaf intermediate and root",
                    listOf(LEAF, INTERMEDIATE, ROOT),
                    listOf(false, false, true),
                    listOf(signedLink, signedLink),
                    listOf(signed(1), signed(2), root(3))
                ),
                ChainCase(
                    "leaf and intermediate without root",
                    listOf(LEAF, INTERMEDIATE),
                    listOf(false, false),
                    listOf(signedLink),
                    listOf(signed(1), open(2, CHAIN_ROOT))
                ),
                ChainCase(
                    "issuer name matches but key differs",
                    listOf(DIRECT, IMPOSTOR),
                    listOf(false, true),
                    listOf(CertificateDecoderTool.LINK_NAME_MATCH),
                    listOf(nameMatch(1), root(2))
                ),
                ChainCase(
                    "unrelated next certificate",
                    listOf(DIRECT, UNRELATED),
                    listOf(false, true),
                    listOf(CertificateDecoderTool.LINK_UNRELATED),
                    listOf(unrelated(1, CHAIN_ROOT, "CN=Unrelated Root"), root(2))
                ),
                ChainCase(
                    "root before leaf",
                    listOf(ROOT, DIRECT),
                    listOf(true, false),
                    listOf(CertificateDecoderTool.LINK_UNRELATED),
                    listOf(unrelated(1, CHAIN_ROOT, "CN=direct.example.test"), open(2, CHAIN_ROOT))
                ),
                ChainCase(
                    "signed link then name match",
                    listOf(LEAF, INTERMEDIATE, IMPOSTOR),
                    listOf(false, false, true),
                    listOf(signedLink, CertificateDecoderTool.LINK_NAME_MATCH),
                    listOf(signed(1), nameMatch(2), root(3))
                ),
                ChainCase(
                    "self-issued last certificate with foreign signature",
                    listOf(UNRELATED, PSEUDO_SELF),
                    listOf(true, false),
                    listOf(CertificateDecoderTool.LINK_UNRELATED),
                    listOf(unrelated(1, "CN=Unrelated Root", "CN=Not Really Self"), open(2, "CN=Not Really Self"))
                )
            )
        }

        @JvmStatic
        fun validityCases(): List<ValidityCase> {
            val valid = CertificateDecoderTool.STATUS_VALID
            val expiredState = CertificateDecoderTool.STATUS_EXPIRED
            val pendingState = CertificateDecoderTool.STATUS_NOT_YET_VALID
            val expiredWarning = "Certificate 1 ($VALIDITY_SUBJECT) expired on 2025-01-01T00:00:00Z and is not currently valid."
            val pendingWarning =
                "Certificate 1 ($VALIDITY_SUBJECT) is not valid before 2024-01-01T00:00:00Z and is not currently valid."
            return listOf(
                ValidityCase("one day before notBefore", Instant.parse("2023-12-31T00:00:00Z"), pendingState, pending(1), pendingWarning),
                ValidityCase("1 ms before notBefore", Instant.parse("2023-12-31T23:59:59.999Z"), pendingState, pending(0), pendingWarning),
                ValidityCase("exactly notBefore is inclusive", START, valid, status(366), null),
                ValidityCase("1 ms after notBefore", START.plusMillis(1), valid, status(365), null),
                ValidityCase("midpoint of the window", Instant.parse("2024-07-02T00:00:00Z"), valid, status(183), null),
                ValidityCase("1 ms before notAfter", END.minusMillis(1), valid, status(0), null),
                ValidityCase("exactly notAfter is inclusive", END, valid, status(0), null),
                ValidityCase("1 ms after notAfter", END.plusMillis(1), expiredState, expired(0), expiredWarning),
                ValidityCase("one day after notAfter", Instant.parse("2025-01-02T00:00:00Z"), expiredState, expired(1), expiredWarning)
            )
        }

        @JvmStatic
        fun textFailureCases(): List<FailureCase> = listOf(
            FailureCase("empty input", ByteArray(0), EMPTY, true, null, 0, false),
            text("whitespace only", "  \r\n\t ", EMPTY, null, 0),
            text("byte order mark only", "\uFEFF", EMPTY, null, 0),
            text("random text", "hello, world", character("\",\" (U+002C)"), position(1, 6), 5),
            text("random text on second line", "line one\nline two!", character("\"!\" (U+0021)"), position(2, 9), 17),
            text("non-ASCII symbol shown by code point", "abc\u00B7def", character("U+00B7"), position(1, 4), 3),
            FailureCase("control bytes", bytes(0x41, 0x00, 0x42), BINARY, true, null, 0, false),
            FailureCase("invalid UTF-8 bytes", bytes(0x41, 0x42, 0xFF, 0xFE), BINARY, true, null, 0, false),
            prefix("Base64 with misplaced padding", "\n  QUJD=RA", BASE64_PREFIX, position(2, 3), 3, false),
            prefix("single Base64 character", "Q", BASE64_PREFIX, position(1, 1), 0, false),
            prefix("Base64 of non-certificate bytes", "QUJDRA==", DER_PREFIX, position(1, 1), 0, true),
            FailureCase("corrupt binary DER", bytes(0x30, 0x82, 0x01, 0x00) + ByteArray(16), DER_PREFIX, false, null, 0, true)
        )

        @JvmStatic
        fun pemFailureCases(): List<FailureCase> {
            val lines = body(FORMAT_PROBE)
            return listOf(
                text("missing END line after intro", "intro\n\n$BEGIN\nMIIB\n", UNTERMINATED, position(3, 1), 7),
                text("END line with another label", "$BEGIN\nMIIB\n-----END PUBLIC KEY-----\n", UNTERMINATED, position(1, 1), 0),
                text("second BEGIN before END", "$BEGIN\nAAAA\n" + pem(FORMAT_PROBE), UNTERMINATED, position(1, 1), 0),
                text(
                    "asterisk on line three",
                    "$BEGIN\nMIIBIjAN\nBgkq*kiG\n$END_LINE\n",
                    pemCharacter("\"*\" (U+002A)"),
                    position(3, 5),
                    41
                ),
                text("underscore with CRLF", "$BEGIN\r\nAB_D\r\n$END_LINE\r\n", pemCharacter("\"_\" (U+005F)"), position(2, 3), 31),
                prefix("body cut mid-quantum", "$BEGIN\n${lines[0]}\nA\n$END_LINE\n", PEM_BASE64_PREFIX, position(2, 1), 28, false),
                prefix(
                    "body cut at a quantum boundary",
                    "Exported\n$BEGIN\n${lines[0]}\n${lines[1]}\n$END_LINE\n",
                    DER_PREFIX,
                    position(2, 1),
                    9,
                    true
                ),
                prefix("padding inside the body", "$BEGIN\nMI==IIBA\n$END_LINE\n", PEM_BASE64_PREFIX, position(2, 1), 28, false),
                text(
                    "armor with a blank body",
                    "$BEGIN\n \n$END_LINE\n",
                    "The PEM block BEGIN CERTIFICATE contains no Base64 data.",
                    position(1, 1),
                    0
                ),
                text(
                    "lowercase armor label",
                    "x\n-----BEGIN certificate-----\nMIIB\n-----END certificate-----\n",
                    "The PEM armor line is malformed. Expected a line such as -----BEGIN CERTIFICATE-----.",
                    position(2, 1),
                    2
                ),
                text(
                    "only non-certificate blocks",
                    "key material\n-----BEGIN PUBLIC KEY-----\nMIIB\n-----END PUBLIC KEY-----\n" +
                        "-----BEGIN PRIVATE KEY-----\nMIIE\n-----END PRIVATE KEY-----\n",
                    "The input contains PEM blocks (PUBLIC KEY, PRIVATE KEY) but no CERTIFICATE block.",
                    position(2, 1),
                    13
                )
            )
        }

        @JvmStatic
        fun skipCases(): List<SkipCase> {
            val key = "-----BEGIN PRIVATE KEY-----\nMIIE\n-----END PRIVATE KEY-----\n"
            val parameters = "-----BEGIN EC PARAMETERS-----\nBggq\n-----END EC PARAMETERS-----\n"
            val encrypted = "-----BEGIN ENCRYPTED PRIVATE KEY-----\nMIIF\n-----END ENCRYPTED PRIVATE KEY-----\n"
            val x509 = pem(ROOT).replace("BEGIN CERTIFICATE", "BEGIN X509 CERTIFICATE").replace("END CERTIFICATE", "END X509 CERTIFICATE")
            return listOf(
                SkipCase(
                    "PRIVATE KEY block before the certificate",
                    key + pem(FORMAT_PROBE),
                    listOf("CN=Format Probe"),
                    "1",
                    listOf("Ignored 1 PEM blocks that do not contain a certificate: PRIVATE KEY.")
                ),
                SkipCase(
                    "parameters and encrypted key after the certificate",
                    pem(FORMAT_PROBE) + parameters + encrypted,
                    listOf("CN=Format Probe"),
                    "2",
                    listOf("Ignored 2 PEM blocks that do not contain a certificate: EC PARAMETERS, ENCRYPTED PRIVATE KEY.")
                ),
                SkipCase(
                    "certificate and X509 CERTIFICATE blocks only",
                    pem(DIRECT) + x509,
                    listOf("CN=direct.example.test", CHAIN_ROOT),
                    "0",
                    emptyList()
                )
            )
        }
    }
}
