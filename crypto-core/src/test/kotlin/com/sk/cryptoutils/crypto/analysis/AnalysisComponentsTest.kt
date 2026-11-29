package com.sk.cryptoutils.crypto.analysis

import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.key.ValidityPeriod
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.asn1.x500.X500Name
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AnalysisComponentsTest {

    private val fingerprintPattern = Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}")
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()

    @Test
    fun hashIdentifierRanksMd5LengthHexAsMd5() {
        val result = HashIdentifier.identify("900150983cd24fb0d6963f7d28e17f72")
        assertEquals("hexadecimal", result.charset)
        assertEquals(32, result.length)
        assertEquals("MD5", result.candidates.first().name)
        assertTrue(result.candidates.any { it.name == "NTLM" })
    }

    @Test
    fun hashIdentifierRanksSha256LengthHexAsSha256() {
        val sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        val result = HashIdentifier.identify(sha256)
        assertEquals("hexadecimal", result.charset)
        assertEquals("SHA-256", result.candidates.first().name)
    }

    @Test
    fun hashIdentifierRecognisesBcryptEncodedFormat() {
        val bcrypt = "\$2a\$10\$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        val result = HashIdentifier.identify(bcrypt)
        val match = result.candidates.first()
        assertEquals("bcrypt (2a)", match.name)
        assertEquals("Encoded format", match.group)
    }

    @Test
    fun hashIdentifierMatchesKnownPlaintext() {
        val result = HashIdentifier.identify("900150983cd24fb0d6963f7d28e17f72", "abc")
        val top = result.candidates.first()
        assertEquals("MD5", top.name)
        assertEquals(true, top.digestMatches)
        assertEquals(100, top.confidence)
    }

    @Test
    fun jwtAnalyzerFlagsAlgorithmNone() {
        val token = noneToken("{\"alg\":\"none\",\"typ\":\"JWT\"}", "{\"sub\":\"123\"}")
        val analysis = JwtAnalyzer().analyze(JwtAnalysisRequest(token))
        assertEquals("none", analysis.algorithm)
        assertTrue(analysis.findings.any { it.id == "alg-none" && it.severity == JwtSeverity.HIGH })
    }

    @Test
    fun jwtAnalyzerFindsWeakHmacSecretWithWordlist() {
        val token = hs256Token("secret", "{\"alg\":\"HS256\",\"typ\":\"JWT\"}", "{\"sub\":\"abc\"}")
        val request = JwtAnalysisRequest(token, wordlist = listOf("wrong", "secret", "other"))
        val analysis = JwtAnalyzer().analyze(request)
        val wordlist = analysis.wordlist
        assertNotNull(wordlist)
        assertEquals("secret", wordlist!!.secret)
        assertEquals(2, wordlist.tested)
    }

    @Test
    fun jwtAnalyzerGeneratesKeyConfusionVariant() {
        val token = hs256Token("secret", "{\"alg\":\"RS256\",\"typ\":\"JWT\"}", "{\"sub\":\"abc\"}")
        val pem = "-----BEGIN PUBLIC KEY-----\nMIIBPUBLIC\n-----END PUBLIC KEY-----"
        val request = JwtAnalysisRequest(token, generateVariants = true, signerPublicKeyPem = pem)
        val analysis = JwtAnalyzer().analyze(request)
        val confusion = analysis.variants.first { it.label == "RS256 to HS256 key confusion" }
        assertTrue(confusion.token.isNotEmpty())
        assertTrue(analysis.variants.any { it.label == "alg=none" })
    }

    @Test
    fun certificateViewerParsesSelfSignedCertificate() {
        val generator = KeyGenerator()
        val key = generator.generate(RsaKeySpec(2048))
        val subject = X500Name("CN=Analysis Test,O=CryptoUtils")
        val now = Instant.now()
        val validity = ValidityPeriod(now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(365)))
        val holder = generator.selfSignedCertificate(key, subject, validity)
        val report = CertificateViewer().parse(holder.encoded, format = CertificateSourceFormat.DER)
        assertEquals(1, report.certificates.size)
        val details = report.certificates.first()
        assertTrue(details.subject.contains("Analysis Test"))
        assertTrue(details.selfSigned)
        assertEquals("RSA", details.publicKeyAlgorithm)
        assertEquals(ValidityState.VALID, details.validity.state)
        assertTrue(fingerprintPattern.matches(details.fingerprintSha256))
    }

    private fun noneToken(headerJson: String, payloadJson: String): String {
        val header = urlEncoder.encodeToString(headerJson.toByteArray(StandardCharsets.UTF_8))
        val payload = urlEncoder.encodeToString(payloadJson.toByteArray(StandardCharsets.UTF_8))
        return "$header.$payload."
    }

    private fun hs256Token(secret: String, headerJson: String, payloadJson: String): String {
        val header = urlEncoder.encodeToString(headerJson.toByteArray(StandardCharsets.UTF_8))
        val payload = urlEncoder.encodeToString(payloadJson.toByteArray(StandardCharsets.UTF_8))
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        val signature = mac.doFinal("$header.$payload".toByteArray(StandardCharsets.US_ASCII))
        return "$header.$payload.${urlEncoder.encodeToString(signature)}"
    }
}
