package com.sk.cryptoutils.crypto.analysis

import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.key.ValidityPeriod
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AnalysisBranchTest {

    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val uuidPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    @Test
    fun hashIdentifierRanksHexDigestsByLength() {
        val cases = mapOf(
            "da39a3ee5e6b4b0d3255bfef95601890afd80709" to "SHA-1",
            "cf83e1357eefb8bdf1542850d66d8007d620e4050b5715dc83f4a921d36ce9ce" +
                "47d0d13c5d85f2b0ff8318d2877eec2f63b931bd47417a81a538327af927da3e" to "SHA-512",
            "a9993e364706816aba3e25717850c26c9cd0d89d" to "SHA-1"
        )
        for ((hash, expected) in cases) {
            val result = HashIdentifier.identify(hash)
            assertEquals("hexadecimal", result.charset, hash)
            assertEquals(expected, result.candidates.first().name, hash)
        }
    }

    @Test
    fun hashIdentifierDetectsChecksumAndBase64() {
        val crc = HashIdentifier.identify("1234abcd")
        assertTrue(crc.candidates.any { it.name == "CRC-32" })

        val base64Digest = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        val result = HashIdentifier.identify(base64Digest)
        assertEquals("base64", result.charset)
        assertTrue(result.candidates.any { it.name == "SHA-256" })
    }

    @Test
    fun hashIdentifierRecognisesEncodedPrefixes() {
        val cases = mapOf(
            "{SSHA}abcd" to "LDAP salted SHA-1",
            "{SHA}abcd" to "LDAP SHA-1",
            "{MD5}abcd" to "LDAP MD5",
            "\$1\$salt\$hash" to "MD5-crypt",
            "\$5\$salt\$hash" to "SHA-256-crypt",
            "\$6\$salt\$hash" to "SHA-512-crypt"
        )
        for ((input, expected) in cases) {
            val result = HashIdentifier.identify(input)
            assertEquals(expected, result.candidates.first().name, input)
        }
    }

    @Test
    fun hashIdentifierReturnsNoCandidatesForUnknown() {
        val result = HashIdentifier.identify("xyz")
        assertTrue(result.candidates.isEmpty())
    }

    @Test
    fun hashIdentifierProviderRendersAndMatchesPlaintext() {
        val provider = HashIdentifierProvider()
        val parameters = ParameterValues(mapOf("plaintext" to ParameterValue.Text("abc")))
        val request = OperationRequest(
            algorithmId = "hash-identifier",
            direction = OperationDirection.FORWARD,
            parameters = parameters,
            keyMaterial = null,
            input = "900150983cd24fb0d6963f7d28e17f72".toByteArray(StandardCharsets.UTF_8)
        )
        val result = provider.execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertEquals("MD5", result.details["topCandidate"])
        assertEquals("1", result.details["plaintextMatches"])
    }

    @Test
    fun hashIdentifierProviderReportsEmptyRender() {
        val provider = HashIdentifierProvider()
        val request = OperationRequest(
            algorithmId = "hash-identifier",
            direction = OperationDirection.FORWARD,
            parameters = ParameterValues.EMPTY,
            keyMaterial = null,
            input = "zzz".toByteArray(StandardCharsets.UTF_8)
        )
        val result = provider.execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertTrue(String(result.output, StandardCharsets.UTF_8).contains("No candidate"))
    }

    @Test
    fun hashIdentifierProviderValidatesInput() {
        val provider = HashIdentifierProvider()
        val emptyInput = provider.execute(
            OperationRequest("hash-identifier", OperationDirection.FORWARD, ParameterValues.EMPTY, null, ByteArray(0))
        )
        assertEquals(Outcome.FAILED, emptyInput.outcome)

        val unknown = provider.execute(
            OperationRequest("mystery", OperationDirection.FORWARD, ParameterValues.EMPTY, null, "abc".toByteArray())
        )
        assertEquals(Outcome.FAILED, unknown.outcome)
    }

    @Test
    fun jwtAnalyzerFlagsDeprecatedAlgorithm() {
        val token = unsignedToken("{\"alg\":\"RS1\"}", "{\"sub\":\"x\"}")
        val analysis = JwtAnalyzer().analyze(JwtAnalysisRequest(token))
        assertTrue(analysis.findings.any { it.id == "alg-deprecated" })
    }

    @Test
    fun jwtAnalyzerFlagsMissingExpiryAndHmac() {
        val token = unsignedToken("{\"alg\":\"HS256\"}", "{\"sub\":\"x\"}")
        val analysis = JwtAnalyzer().analyze(JwtAnalysisRequest(token))
        assertTrue(analysis.findings.any { it.id == "exp-missing" })
        assertTrue(analysis.findings.any { it.id == "alg-hmac-secret" })
    }

    @Test
    fun jwtAnalyzerFlagsLongLifetime() {
        val token = unsignedToken("{\"alg\":\"HS256\"}", "{\"iat\":0,\"exp\":200000}")
        val analysis = JwtAnalyzer().analyze(JwtAnalysisRequest(token))
        assertTrue(analysis.findings.any { it.id == "exp-long" })
    }

    @Test
    fun jwtAnalyzerFlagsRiskyHeadersAndKid() {
        val header = "{\"alg\":\"RS256\",\"jku\":\"http://x\",\"x5u\":\"http://y\",\"jwk\":{},\"kid\":\"1\"}"
        val analysis = JwtAnalyzer().analyze(JwtAnalysisRequest(unsignedToken(header, "{\"exp\":9999999999}")))
        assertTrue(analysis.findings.any { it.id == "header-jku" })
        assertTrue(analysis.findings.any { it.id == "header-x5u" })
        assertTrue(analysis.findings.any { it.id == "header-jwk" })
        assertTrue(analysis.findings.any { it.id == "header-kid" })
    }

    @Test
    fun jwtAnalyzerFlagsSensitiveClaim() {
        val token = unsignedToken("{\"alg\":\"HS256\"}", "{\"password\":\"x\",\"exp\":9999999999}")
        val analysis = JwtAnalyzer().analyze(JwtAnalysisRequest(token))
        assertTrue(analysis.findings.any { it.id == "claim-password" })
    }

    @Test
    fun jwtAnalyzerWordlistReportsMiss() {
        val token = hs256Token("topsecret", "{\"alg\":\"HS256\"}", "{\"sub\":\"x\"}")
        val request = JwtAnalysisRequest(token, wordlist = listOf("alpha", "beta"))
        val analysis = JwtAnalyzer().analyze(request)
        val wordlist = analysis.wordlist
        assertNotNull(wordlist)
        assertEquals(2, wordlist!!.tested)
        assertNull(wordlist.secret)
    }

    @Test
    fun jwtAnalyzerWordlistSkipsNonHmac() {
        val token = unsignedToken("{\"alg\":\"RS256\"}", "{\"sub\":\"x\"}")
        val request = JwtAnalysisRequest(token, wordlist = listOf("alpha"))
        val analysis = JwtAnalyzer().analyze(request)
        val wordlist = analysis.wordlist
        assertNotNull(wordlist)
        assertEquals(0, wordlist!!.tested)
    }

    @Test
    fun jwtAnalyzerVariantsHandleSkippedCases() {
        val hsToken = unsignedToken("{\"alg\":\"HS256\"}", "{\"sub\":\"x\"}")
        val hsAnalysis = JwtAnalyzer().analyze(JwtAnalysisRequest(hsToken, generateVariants = true))
        val hsConfusion = hsAnalysis.variants.first { it.label == "RS256 to HS256 key confusion" }
        assertTrue(hsConfusion.token.isEmpty())
        assertTrue(hsAnalysis.variants.any { it.label == "alg=none" })

        val rsToken = unsignedToken("{\"alg\":\"RS256\"}", "{\"sub\":\"x\"}")
        val rsAnalysis = JwtAnalyzer().analyze(JwtAnalysisRequest(rsToken, generateVariants = true))
        val rsConfusion = rsAnalysis.variants.first { it.label == "RS256 to HS256 key confusion" }
        assertTrue(rsConfusion.token.isEmpty())
    }

    @Test
    fun jwtAnalyzerRejectsJweAndMalformed() {
        val jwe = JwtAnalyzer().analyze(JwtAnalysisRequest(COMPACT_JWE))
        assertNotNull(jwe.error)

        val malformed = JwtAnalyzer().analyze(JwtAnalysisRequest("not.a.token"))
        assertNotNull(malformed.error)
    }

    @Test
    fun jwtAnalyzerProviderRendersReport() {
        val token = hs256Token("secret", "{\"alg\":\"RS256\"}", "{\"sub\":\"x\"}")
        val pem = "-----BEGIN PUBLIC KEY-----\nMIIBPUBLIC\n-----END PUBLIC KEY-----"
        val parameters = ParameterValues(
            mapOf(
                "wordlist" to ParameterValue.Text("one\ntwo"),
                "generateVariants" to ParameterValue.Bool(true),
                "signerPublicKeyPem" to ParameterValue.Text(pem)
            )
        )
        val request = OperationRequest(
            algorithmId = "jwt-analyzer",
            direction = OperationDirection.FORWARD,
            parameters = parameters,
            keyMaterial = null,
            input = token.toByteArray(StandardCharsets.UTF_8)
        )
        val result = JwtAnalyzerProvider().execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertEquals("RS256", result.details["algorithm"])
        assertTrue(String(result.output, StandardCharsets.UTF_8).contains("Algorithm: RS256"))
    }

    @Test
    fun jwtAnalyzerProviderReportsFailureAndValidation() {
        val failure = JwtAnalyzerProvider().execute(
            OperationRequest(
                "jwt-analyzer",
                OperationDirection.FORWARD,
                ParameterValues.EMPTY,
                null,
                "broken".toByteArray(StandardCharsets.UTF_8)
            )
        )
        assertEquals(Outcome.FAILED, failure.outcome)

        val empty = JwtAnalyzerProvider().execute(
            OperationRequest("jwt-analyzer", OperationDirection.FORWARD, ParameterValues.EMPTY, null, ByteArray(0))
        )
        assertEquals(Outcome.FAILED, empty.outcome)
    }

    @Test
    fun certificateViewerParsesExtensions() {
        val report = CertificateViewer().parse(certificateWithExtensions(), format = CertificateSourceFormat.DER)
        val extensions = report.certificates.first().extensions
        assertTrue(extensions.basicConstraints!!.startsWith("CA:true"))
        assertTrue(extensions.keyUsage.contains("keyCertSign"))
        assertTrue(extensions.extendedKeyUsage.contains("serverAuth"))
        assertTrue(extensions.subjectAlternativeNames.any { it.contains("example.test") })
        assertNotNull(extensions.subjectKeyIdentifier)
        assertNotNull(extensions.authorityKeyIdentifier)
    }

    @Test
    fun certificateViewerReportsExpiredAndNotYetValid() {
        val now = Instant.now()
        val der = selfSigned(now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(365)))

        val expiredClock = Clock.fixed(now.plus(Duration.ofDays(400)), ZoneOffset.UTC)
        val expired = CertificateViewer(clock = expiredClock).parse(der, format = CertificateSourceFormat.DER)
        assertEquals(ValidityState.EXPIRED, expired.certificates.first().validity.state)

        val earlyClock = Clock.fixed(now.minus(Duration.ofDays(10)), ZoneOffset.UTC)
        val early = CertificateViewer(clock = earlyClock).parse(der, format = CertificateSourceFormat.DER)
        assertEquals(ValidityState.NOT_YET_VALID, early.certificates.first().validity.state)
    }

    @Test
    fun certificateViewerParsesPemChain() {
        val now = Instant.now()
        val first = selfSigned(now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(30)))
        val second = selfSigned(now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(30)))
        val chain = pem(first) + pem(second)
        val report = CertificateViewer().parse(
            chain.toByteArray(StandardCharsets.UTF_8),
            format = CertificateSourceFormat.PEM
        )
        assertEquals(2, report.certificates.size)
        assertEquals(1, report.chainLinks.size)
    }

    @Test
    fun certificateViewerExportsPublicKey() {
        val now = Instant.now()
        val der = selfSigned(now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(30)))
        val viewer = CertificateViewer()
        val certificate = viewer.parse(der, format = CertificateSourceFormat.DER).certificates.first().certificate
        assertTrue(viewer.exportPublicKeyPem(certificate).contains("PUBLIC KEY"))
        assertTrue(viewer.exportPublicKeyJwk(certificate).contains("kty"))
    }

    @Test
    fun certificateViewerProviderReportsSummary() {
        val now = Instant.now()
        val der = selfSigned(now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(30)))
        val parameters = ParameterValues(mapOf("format" to ParameterValue.Choice("DER")))
        val request = OperationRequest(
            algorithmId = "certificate-viewer",
            direction = OperationDirection.FORWARD,
            parameters = parameters,
            keyMaterial = null,
            input = der
        )
        val result = CertificateViewerProvider().execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertEquals("1", result.details["certificates"])
    }

    @Test
    fun certificateViewerProviderReportsFailures() {
        val badInput = CertificateViewerProvider().execute(
            OperationRequest(
                "certificate-viewer",
                OperationDirection.FORWARD,
                ParameterValues.EMPTY,
                null,
                "not a certificate".toByteArray(StandardCharsets.UTF_8)
            )
        )
        assertEquals(Outcome.FAILED, badInput.outcome)

        val empty = CertificateViewerProvider().execute(
            OperationRequest("certificate-viewer", OperationDirection.FORWARD, ParameterValues.EMPTY, null, ByteArray(0))
        )
        assertEquals(Outcome.FAILED, empty.outcome)
    }

    @Test
    fun randomGeneratorProducesBytesInEncodings() {
        val provider = RandomGeneratorProvider()
        for (encoding in listOf("HEX", "BASE64", "BASE58")) {
            val parameters = ParameterValues(
                mapOf(
                    "length" to ParameterValue.Integer(8),
                    "count" to ParameterValue.Integer(3),
                    "outputEncoding" to ParameterValue.Choice(encoding)
                )
            )
            val result = provider.execute(randomRequest("random-bytes", parameters))
            assertEquals(Outcome.SUCCEEDED, result.outcome, encoding)
            assertEquals(3, String(result.output, StandardCharsets.UTF_8).split("\n").size, encoding)
        }
    }

    @Test
    fun randomGeneratorProducesUuids() {
        val provider = RandomGeneratorProvider()
        for (id in listOf("uuid-v4", "uuid-v7")) {
            val parameters = ParameterValues(mapOf("count" to ParameterValue.Integer(4)))
            val result = provider.execute(randomRequest(id, parameters))
            assertEquals(Outcome.SUCCEEDED, result.outcome, id)
            val values = String(result.output, StandardCharsets.UTF_8).split("\n")
            assertEquals(4, values.size, id)
            assertTrue(values.all { uuidPattern.matches(it) }, id)
        }
    }

    @Test
    fun randomGeneratorValidatesParameters() {
        val provider = RandomGeneratorProvider()
        val unknown = provider.execute(randomRequest("nope", ParameterValues.EMPTY))
        assertEquals(Outcome.FAILED, unknown.outcome)

        val badCount = provider.execute(
            randomRequest("uuid-v4", ParameterValues(mapOf("count" to ParameterValue.Integer(0))))
        )
        assertEquals(Outcome.FAILED, badCount.outcome)

        val badEncoding = provider.execute(
            randomRequest(
                "random-bytes",
                ParameterValues(
                    mapOf(
                        "length" to ParameterValue.Integer(8),
                        "count" to ParameterValue.Integer(1),
                        "outputEncoding" to ParameterValue.Choice("ZZ")
                    )
                )
            )
        )
        assertEquals(Outcome.FAILED, badEncoding.outcome)

        val badLength = provider.execute(
            randomRequest("random-bytes", ParameterValues(mapOf("length" to ParameterValue.Integer(0))))
        )
        assertEquals(Outcome.FAILED, badLength.outcome)

        val noClasses = provider.execute(
            randomRequest(
                "password",
                ParameterValues(
                    mapOf(
                        "length" to ParameterValue.Integer(16),
                        "count" to ParameterValue.Integer(1),
                        "lowercase" to ParameterValue.Bool(false),
                        "uppercase" to ParameterValue.Bool(false),
                        "digits" to ParameterValue.Bool(false),
                        "symbols" to ParameterValue.Bool(false)
                    )
                )
            )
        )
        assertEquals(Outcome.FAILED, noClasses.outcome)
    }

    private fun randomRequest(id: String, parameters: ParameterValues): OperationRequest = OperationRequest(
        algorithmId = id,
        direction = OperationDirection.FORWARD,
        parameters = parameters,
        keyMaterial = null,
        input = ByteArray(0)
    )

    private fun unsignedToken(headerJson: String, payloadJson: String): String {
        val header = urlEncoder.encodeToString(headerJson.toByteArray(StandardCharsets.UTF_8))
        val payload = urlEncoder.encodeToString(payloadJson.toByteArray(StandardCharsets.UTF_8))
        return "$header.$payload.AA"
    }

    private fun hs256Token(secret: String, headerJson: String, payloadJson: String): String {
        val header = urlEncoder.encodeToString(headerJson.toByteArray(StandardCharsets.UTF_8))
        val payload = urlEncoder.encodeToString(payloadJson.toByteArray(StandardCharsets.UTF_8))
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        val signature = mac.doFinal("$header.$payload".toByteArray(StandardCharsets.US_ASCII))
        return "$header.$payload.${urlEncoder.encodeToString(signature)}"
    }

    private fun selfSigned(notBefore: Instant, notAfter: Instant): ByteArray {
        val key = generator.generate(RsaKeySpec(2048))
        val subject = X500Name("CN=Branch Test,O=CryptoUtils")
        return generator.selfSignedCertificate(key, subject, ValidityPeriod(notBefore, notAfter)).encoded
    }

    private fun certificateWithExtensions(): ByteArray {
        val key = generator.generate(RsaKeySpec(2048))
        val keyPair = key.keyPair!!
        val subject = X500Name("CN=Extensions Test,O=CryptoUtils")
        val now = Instant.now()
        val serial = BigInteger.valueOf(System.currentTimeMillis())
        val builder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            Date.from(now.minus(Duration.ofDays(1))),
            Date.from(now.plus(Duration.ofDays(365))),
            subject,
            keyPair.public
        )
        val extensionUtils = JcaX509ExtensionUtils()
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyCertSign))
        builder.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
        builder.addExtension(
            Extension.subjectAlternativeName,
            false,
            GeneralNames(GeneralName(GeneralName.dNSName, "example.test"))
        )
        builder.addExtension(
            Extension.subjectKeyIdentifier,
            false,
            extensionUtils.createSubjectKeyIdentifier(keyPair.public)
        )
        builder.addExtension(
            Extension.authorityKeyIdentifier,
            false,
            extensionUtils.createAuthorityKeyIdentifier(keyPair.public)
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        return builder.build(signer).encoded
    }

    private fun pem(der: ByteArray): String {
        val encoded = Base64.getMimeEncoder(64, "\n".toByteArray(StandardCharsets.UTF_8)).encodeToString(der)
        return "-----BEGIN CERTIFICATE-----\n$encoded\n-----END CERTIFICATE-----\n"
    }

    companion object {

        private const val COMPACT_JWE =
            "eyJhbGciOiJSU0EtT0FFUCIsImVuYyI6IkEyNTZHQ00ifQ." +
                "OKOawDo13gRp2ojaHV7LFpZcgV7T6DVZKTyKOMTYUmKoTCVJRgckCL9kiMT03JGe." +
                "48V1_ALb6US04U3b." +
                "5eym8TW_c8SuK0ltJ3rpYIzOeDQz7TALvtu6UG9oMo4vpzs9tX_EFShS8iB7j6ji." +
                "XFBoMYUZodetZdvTiFvSkQ"

        private val generator = KeyGenerator()
    }
}
