package com.sk.devutils.util.inspect

import com.nimbusds.jose.jwk.Curve
import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.jwk.OctetSequenceKey
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.OctetKeyPairGenerator
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.crypto.CryptoIntegrityFailure
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.Verdict
import java.io.StringWriter
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Provider
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.AlgorithmParameterSpec
import java.security.spec.ECGenParameterSpec
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.HexFormat
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openssl.PKCS8Generator
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.openssl.jcajce.JcaPKCS8Generator
import org.bouncycastle.openssl.jcajce.JceOpenSSLPKCS8EncryptorBuilder
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import tools.jackson.databind.json.JsonMapper

class JwtCasesTest {
    private val registry = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(registry, 2)
    private val tool = JwtTool(registry, engine, Clock.fixed(NOW, ZoneOffset.UTC))

    @AfterTest
    fun closeEngine() {
        engine.close()
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("decodeCases")
    fun keylessDecodeShowsExactSegmentsForEachAlgorithm(case: DecodeCase) {
        val decode = request(case.token)
        assertEquals(emptyList(), tool.validate(decode))
        val result = tool.run(decode)
        val signature = case.token.substringAfterLast('.')
        val hex = HexFormat.of().formatHex(Base64.getUrlDecoder().decode(signature))
        val expected = listOf(
            "Header", headerPretty(case.alg), "", "Payload", DECODE_PAYLOAD_PRETTY, "",
            "Signature (Base64URL)", signature, "Signature (hex): $hex",
            "Signature length: ${case.signatureBytes} bytes", "", "Standard claims"
        ) + DECODE_ROWS.map { "${it.first}: ${it.second}" } + listOf("", NOT_VERIFIED)
        assertEquals(expected.joinToString("\n"), text(result.output))
        val details = mapOf(
            JwtTool.DETAIL_MODE to JwtTool.MODE_DECODE,
            JwtTool.DETAIL_ALG to case.alg,
            JwtTool.DETAIL_TYP to "JWT",
            JwtTool.DETAIL_KID to "k-${case.alg}",
            JwtTool.DETAIL_VERIFIED to JwtTool.VERIFIED_NOT_CHECKED,
            JwtTool.DETAIL_EXPIRED to "false",
            JwtTool.DETAIL_NOT_YET_VALID to "false",
            JwtTool.DETAIL_SIGNATURE_BYTES to case.signatureBytes.toString()
        )
        assertEquals(details, result.details)
        assertEquals(emptyList(), result.warnings)
        assertEquals(DECODE_ROWS, assertIs<PreviewModel.KeyValueTable>(result.preview).rows)
        val verified = tool.run(request(case.token, verifyWith(case.verifyKey)))
        assertEquals(JwtTool.VERIFIED_TRUE, verified.details[JwtTool.DETAIL_VERIFIED])
    }

    @Test
    fun rfc7519ExampleTokenDecodesAndVerifiesExactly() {
        val result = tool.run(request(RFC_TOKEN))
        val expected = listOf(
            "Header", "{\n  \"typ\": \"JWT\",\n  \"alg\": \"HS256\"\n}", "",
            "Payload", "{\n  \"iss\": \"joe\",\n  \"exp\": 1300819380,\n  \"http://example.com/is_root\": true\n}", "",
            "Signature (Base64URL)", RFC_SIGNATURE,
            "Signature (hex): 7418dfb49799e0254ffa607dd8adbbba16d4254d69d6bff05b58055853848d79",
            "Signature length: 32 bytes", "",
            "Standard claims", "Issuer (iss): joe", "Expires (exp): 2011-03-22T18:43:00Z (5398 days ago)", "",
            NOT_VERIFIED
        )
        assertEquals(expected.joinToString("\n"), text(result.output))
        assertEquals(listOf("The token expired at 2011-03-22T18:43:00Z (5398 days ago)."), result.warnings)
        assertEquals("HS256", result.details[JwtTool.DETAIL_ALG])
        assertEquals("JWT", result.details[JwtTool.DETAIL_TYP])
        assertEquals("", result.details[JwtTool.DETAIL_KID])
        assertEquals("true", result.details[JwtTool.DETAIL_EXPIRED])
        val verify = request(RFC_TOKEN, verifyWith(RFC_JWK, AUTO))
        assertEquals(emptyList(), tool.validate(verify))
        val verified = tool.run(verify)
        assertEquals(JwtTool.VERIFIED_TRUE, verified.details[JwtTool.DETAIL_VERIFIED])
        assertTrue(text(verified.output).endsWith("Signature verified with HS256."))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("claimCases")
    fun standardClaimsRenderWithExactTimesAndWarnings(case: ClaimCase) {
        val token = segment(HS_HEADER) + "." + segment(case.claims) + ".c2ln"
        val result = tool.run(request(token))
        assertEquals(case.rows, assertIs<PreviewModel.KeyValueTable>(result.preview).rows)
        assertEquals(case.warnings, result.warnings)
        assertEquals(case.expired.toString(), result.details[JwtTool.DETAIL_EXPIRED])
        assertEquals(case.notYetValid.toString(), result.details[JwtTool.DETAIL_NOT_YET_VALID])
        val lines = text(result.output).lines()
        val claimLines = lines.subList(lines.indexOf("Standard claims") + 1, lines.size - 2)
        val expected = case.rows.map { "${it.first}: ${it.second}" }.ifEmpty { listOf("No standard claims are present.") }
        assertEquals(expected, claimLines)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("roundTripCases")
    fun buildThenVerifyRoundTripsForEachAlgorithmAndKeyFormat(case: RoundTripCase) {
        val options = mapOf(
            JwtTool.OPTION_MODE to JwtTool.MODE_BUILD,
            JwtTool.OPTION_ALGORITHM to case.alg,
            JwtTool.OPTION_KEY to case.signKey,
            JwtTool.OPTION_KEY_FORMAT to case.signFormat,
            JwtTool.OPTION_KEY_PASSWORD to case.password,
            JwtTool.OPTION_KID to case.kid,
            JwtTool.OPTION_TYP to case.typ,
            JwtTool.OPTION_ISSUED_AT_NOW to "false",
            JwtTool.OPTION_EXPIRES_IN to "0"
        )
        val build = request(EXACT_CLAIMS, options)
        assertEquals(emptyList(), tool.validate(build))
        val built = tool.run(build)
        val token = text(built.output)
        val parts = token.split('.')
        assertEquals(3, parts.size)
        assertEquals(EXACT_CLAIMS, String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8))
        val header = MAPPER.createObjectNode().put("alg", case.alg)
        if (case.kid.isNotEmpty()) header.put("kid", case.kid)
        if (case.typ.isNotEmpty()) header.put("typ", case.typ)
        assertEquals(header, MAPPER.readTree(Base64.getUrlDecoder().decode(parts[0])))
        val details = mapOf(
            JwtTool.DETAIL_MODE to JwtTool.MODE_BUILD,
            JwtTool.DETAIL_ALG to case.alg,
            JwtTool.DETAIL_TYP to case.typ,
            JwtTool.DETAIL_KID to case.kid,
            JwtTool.DETAIL_VERIFIED to JwtTool.VERIFIED_NOT_CHECKED,
            JwtTool.DETAIL_EXPIRED to "false",
            JwtTool.DETAIL_NOT_YET_VALID to "false",
            JwtTool.DETAIL_SIGNATURE_BYTES to case.signatureBytes.toString()
        )
        val buildOnly = setOf(
            JwtTool.DETAIL_HEADER,
            JwtTool.DETAIL_CLAIMS,
            JwtTool.DETAIL_EXP_UTC,
            JwtTool.DETAIL_EXP_LOCAL,
            JwtTool.DETAIL_EXPIRES_IN
        )
        assertEquals(details, built.details - buildOnly)
        assertEquals(buildOnly + details.keys, built.details.keys)
        assertEquals(header, MAPPER.readTree(built.details.getValue(JwtTool.DETAIL_HEADER)))
        assertEquals(EXACT_CLAIMS, built.details[JwtTool.DETAIL_CLAIMS])
        assertEquals("2026-01-01 01:00:00 UTC", built.details[JwtTool.DETAIL_EXP_UTC])
        assertEquals("in 1 h", built.details[JwtTool.DETAIL_EXPIRES_IN])
        assertEquals(emptyList(), built.warnings)
        for (expectedAlgorithm in listOf(JwtTool.ALGORITHM_HEADER, case.alg)) {
            val verifyOptions = verifyWith(case.verifyKey, case.verifyFormat) +
                (JwtTool.OPTION_EXPECTED_ALGORITHM to expectedAlgorithm)
            val verify = request(token, verifyOptions)
            assertEquals(emptyList(), tool.validate(verify))
            val verified = tool.run(verify)
            val verifiedDetails = details + mapOf(
                JwtTool.DETAIL_MODE to JwtTool.MODE_VERIFY,
                JwtTool.DETAIL_VERIFIED to JwtTool.VERIFIED_TRUE
            )
            assertEquals(verifiedDetails, verified.details)
            val report = text(verified.output)
            assertTrue(report.endsWith("Signature verified with ${case.alg}."), report)
            assertTrue("\"sub\": \"ünïcode ✓\"" in report, report)
            assertTrue("\"amount\": 1.50" in report, report)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("integrityCases")
    fun signatureFailuresAreInvalidVerdictsNotErrors(case: IntegrityCase) {
        val decoded = tool.run(request(case.token))
        assertEquals(JwtTool.VERIFIED_NOT_CHECKED, decoded.details[JwtTool.DETAIL_VERIFIED])
        val verify = request(case.token, case.options)
        assertEquals(emptyList(), tool.validate(verify))
        val result = tool.run(verify)
        assertEquals(Verdict.invalid(case.reason), result.verdict)
        assertEquals(case.headerAlgorithm, result.details[JwtTool.DETAIL_ALG])
        assertEquals(JwtTool.MODE_VERIFY, result.details[JwtTool.DETAIL_MODE])
        assertEquals(JwtTool.VERIFIED_FALSE, result.details[JwtTool.DETAIL_VERIFIED])
        assertEquals(case.reason, result.details[JwtTool.DETAIL_REASON])
        assertTrue(text(result.output).endsWith(case.reason), text(result.output))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedCases")
    fun malformedTokensAreFormatErrorsAtTheSegmentPosition(case: MalformedCase) {
        for (options in listOf(emptyMap(), verifyWith(SECRET_256))) {
            val request = request(case.text, options)
            val finding = tool.validate(request).single()
            assertNull(finding.optionKey)
            assertEquals(case.position, finding.position)
            assertEquals(case.reason, finding.reason)
            val failure = assertFailsWith<JwtMalformedException> { tool.run(request) }
            assertEquals(case.segment, failure.segment)
            assertEquals(case.position, failure.position)
            assertEquals(case.reason, failure.reason)
            assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure))
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unusableCases")
    fun unusableKeysAreValidationErrorsOnTheKeyOptions(case: UnusableCase) {
        val request = request(case.input, case.options)
        val findings = tool.validate(request)
        if (case.optionKey == null) {
            assertEquals(emptyList(), findings)
        } else {
            val finding = findings.single()
            assertEquals(case.optionKey, finding.optionKey)
            assertTrue(case.phrase in finding.reason, finding.reason)
        }
        val failure = assertFailsWith<JwtKeyUnusableException> { tool.run(request) }
        assertTrue(case.phrase in failure.reason, failure.reason)
        assertEquals(FailureKind.VALIDATION, RemediationCatalog.kindOf(failure))
    }

    @Test
    fun failureClassesMapToFormatIntegrityAndValidation() {
        val malformed = JwtMalformedException(JwtTool.SEGMENT_HEADER, TextPosition(1, 1), 0, "bad header")
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(malformed))
        assertEquals(FailureKind.INTEGRITY, RemediationCatalog.kindOf(CryptoIntegrityFailure("HS256", emptyMap())))
        assertEquals(FailureKind.VALIDATION, RemediationCatalog.kindOf(JwtKeyUnusableException("bad key", null)))
    }

    private fun request(text: String, options: Map<String, String> = emptyMap()) = UtilityRequest(
        input = text.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = options,
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    private fun text(bytes: ByteArray) = String(bytes, Charsets.UTF_8)

    class DecodeCase(val alg: String, val token: String, val signatureBytes: Int, val verifyKey: String) {
        override fun toString(): String = alg
    }

    data class ClaimCase(
        val label: String,
        val claims: String,
        val rows: List<Pair<String, String>>,
        val warnings: List<String> = emptyList(),
        val expired: Boolean = false,
        val notYetValid: Boolean = false
    ) {
        override fun toString(): String = label
    }

    data class RoundTripCase(
        val label: String,
        val alg: String,
        val signKey: String,
        val signFormat: String,
        val verifyKey: String,
        val verifyFormat: String,
        val password: String,
        val kid: String,
        val typ: String,
        val signatureBytes: Int
    ) {
        override fun toString(): String = label
    }

    data class IntegrityCase(
        val label: String,
        val token: String,
        val options: Map<String, String>,
        val headerAlgorithm: String,
        val reason: String
    ) {
        override fun toString(): String = label
    }

    data class MalformedCase(
        val label: String,
        val text: String,
        val segment: String,
        val position: TextPosition,
        val reason: String
    ) {
        override fun toString(): String = label
    }

    data class UnusableCase(
        val label: String,
        val input: String,
        val options: Map<String, String>,
        val optionKey: String?,
        val phrase: String
    ) {
        override fun toString(): String = label
    }

    companion object {
        private val NOW: Instant = Instant.parse("2026-01-01T00:00:00Z")
        private const val NOW_SECONDS = 1_767_225_600L
        private const val RAW = "RAW"
        private const val AUTO = "AUTO"
        private const val KEY_PASSWORD = "s3cret-pass"
        private const val SECRET_256 = "0123456789abcdef0123456789abcdef"
        private const val SECRET_384 = SECRET_256 + "0123456789abcdef"
        private const val SECRET_512 = SECRET_256 + SECRET_256
        private const val HS_HEADER = """{"alg":"HS256","typ":"JWT"}"""
        private const val DECODE_CLAIMS =
            """{"iss":"https://issuer.example","sub":"alice","aud":"api","iat":1767222000,"exp":1767229200}"""
        private const val DECODE_PAYLOAD_PRETTY =
            "{\n  \"iss\": \"https://issuer.example\",\n  \"sub\": \"alice\",\n  \"aud\": \"api\",\n" +
                "  \"iat\": 1767222000,\n  \"exp\": 1767229200\n}"
        private const val EXACT_CLAIMS =
            """{"iss":"https://issuer.example","sub":"ünïcode ✓","aud":["api","web"],"exp":1767229200,""" +
                """"amount":1.50,"big":12345678901234567890,"nested":{"flags":[true,false,null],"empty":{},"list":[]}}"""
        private const val TAMPERED_CLAIMS = """{"iss":"https://issuer.example","sub":"mallory","aud":"api"}"""
        private const val NOT_VERIFIED =
            "The signature was not verified. Choose the VERIFY mode and enter a key to verify it."
        private const val MISMATCH = "The signature does not match the token content and the key."
        private const val UNSECURED = "The token uses alg none and carries no signature, so it cannot be verified."
        private const val EMPTY_REASON =
            "Enter a JWT made of three Base64URL segments separated by dots: header.payload.signature."
        private const val NO_ALG = "The header segment has no alg parameter."
        private const val HEADER_NOT_JSON = "The header segment could not be decoded: The header is not valid JSON"
        private const val RFC_SIGNATURE = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        private const val RFC_TOKEN =
            "eyJ0eXAiOiJKV1QiLA0KICJhbGciOiJIUzI1NiJ9." +
                "eyJpc3MiOiJqb2UiLA0KICJleHAiOjEzMDA4MTkzODAsDQogImh0dHA6Ly9leGFtcGxlLmNvbS9pc19yb290Ijp0cnVlfQ." +
                RFC_SIGNATURE
        private const val RFC_JWK =
            """{"kty":"oct","k":"AyM1SysPpbyDfgZld3umj1qzKObwVMkoqQ-EstJQLr_T-1qS0gZH75aKtMN3Yj0iPS4hcgUuTwjAzZr1Z9CAow"}"""
        private const val TRUNCATED_PEM = "-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PUBLIC KEY-----\n"
        private const val ISS = "Issuer (iss)"
        private const val SUB = "Subject (sub)"
        private const val AUD = "Audience (aud)"
        private const val EXP = "Expires (exp)"
        private const val NBF = "Not before (nbf)"
        private const val IAT = "Issued at (iat)"
        private const val JTI = "JWT ID (jti)"
        private const val SIG = "c2ln"

        private val MAPPER: JsonMapper = JsonMapper.builder().build()
        private val B64URL: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
        private val BC: Provider = BouncyCastleProvider()
        private val RSA: KeyPair = rsaPair()
        private val RSA_OTHER: KeyPair = rsaPair()
        private val P256: KeyPair = ecPair("secp256r1")
        private val P256_OTHER: KeyPair = ecPair("secp256r1")
        private val P384: KeyPair = ecPair("secp384r1")
        private val P384_OTHER: KeyPair = ecPair("secp384r1")
        private val P521: KeyPair = ecPair("secp521r1")
        private val ED: KeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        private val ED_OTHER: KeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        private val OKP = OctetKeyPairGenerator(Curve.Ed25519).generate()
        private val HEX_SECRET: String = HexFormat.of().formatHex(ByteArray(32) { (it * 7 + 3).toByte() })
        private val B64_SECRET: String = Base64.getEncoder().encodeToString(ByteArray(64) { (255 - it).toByte() })
        private val OCT_JWK: String = OctetSequenceKey.Builder(ByteArray(48) { (it * 5 + 1).toByte() }).build().toJSONString()
        private val ENCRYPTED_PEM: String = encryptedPem(RSA.private, KEY_PASSWORD)
        private val H: String = segment(HS_HEADER)
        private val P: String = segment(DECODE_CLAIMS)
        private val DECODE_ROWS: List<Pair<String, String>> = listOf(
            ISS to "https://issuer.example",
            SUB to "alice",
            AUD to "api",
            EXP to "2026-01-01T01:00:00Z (in 1 hour)",
            IAT to "2025-12-31T23:00:00Z (1 hour ago)"
        )
        private val HS256_TOKEN: String = signed("HS256", hmac("HmacSHA256", SECRET_256))
        private val RS256_TOKEN: String = signed("RS256", jca("SHA256withRSA", RSA.private))
        private val ES256_TOKEN: String = signed("ES256", jca("SHA256withECDSAinP1363Format", P256.private))
        private val ED_TOKEN: String = signed("EdDSA", jca("Ed25519", ED.private))
        private val NONE_TOKEN: String = segment("""{"alg":"none","typ":"JWT"}""") + "." + segment(DECODE_CLAIMS) + "."

        private fun rsaPair(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

        private fun ecPair(curve: String): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(curve)) }.generateKeyPair()

        private fun segment(json: String): String = B64URL.encodeToString(json.toByteArray(Charsets.UTF_8))

        private fun pem(label: String, encoded: ByteArray): String =
            "-----BEGIN $label-----\n" +
                Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(encoded) +
                "\n-----END $label-----\n"

        private fun privatePem(pair: KeyPair): String = pem("PRIVATE KEY", pair.private.encoded)

        private fun publicPem(pair: KeyPair): String = pem("PUBLIC KEY", pair.public.encoded)

        private fun rsaJwk(pair: KeyPair): RSAKey = RSAKey.Builder(pair.public as RSAPublicKey).privateKey(pair.private).build()

        private fun ecJwk(curve: Curve, pair: KeyPair): ECKey =
            ECKey.Builder(curve, pair.public as ECPublicKey).privateKey(pair.private).build()

        private fun encryptedPem(key: PrivateKey, password: String): String {
            val encryptor = JceOpenSSLPKCS8EncryptorBuilder(PKCS8Generator.AES_256_CBC)
                .setProvider(BC)
                .setPassword(password.toCharArray())
                .build()
            val writer = StringWriter()
            JcaPEMWriter(writer).use { it.writeObject(JcaPKCS8Generator(key, encryptor)) }
            return writer.toString()
        }

        private fun hmac(name: String, secret: String): (ByteArray) -> ByteArray = { data ->
            Mac.getInstance(name).run {
                init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), name))
                doFinal(data)
            }
        }

        private fun jca(name: String, key: PrivateKey, spec: AlgorithmParameterSpec? = null): (ByteArray) -> ByteArray =
            { data ->
                Signature.getInstance(name).run {
                    spec?.let { setParameter(it) }
                    initSign(key)
                    update(data)
                    sign()
                }
            }

        private fun pss(bits: Int): PSSParameterSpec =
            PSSParameterSpec("SHA-$bits", "MGF1", MGF1ParameterSpec("SHA-$bits"), bits / 8, 1)

        private fun headerOf(alg: String): String = """{"alg":"$alg","typ":"JWT","kid":"k-$alg"}"""

        private fun headerPretty(alg: String): String =
            "{\n  \"alg\": \"$alg\",\n  \"typ\": \"JWT\",\n  \"kid\": \"k-$alg\"\n}"

        private fun signed(alg: String, signer: (ByteArray) -> ByteArray): String {
            val input = segment(headerOf(alg)) + "." + segment(DECODE_CLAIMS)
            return input + "." + B64URL.encodeToString(signer(input.toByteArray(Charsets.US_ASCII)))
        }

        private fun tamperPayload(token: String): String {
            val parts = token.split('.')
            return parts[0] + "." + segment(TAMPERED_CLAIMS) + "." + parts[2]
        }

        private fun tamperSignature(token: String): String {
            val signature = token.substringAfterLast('.').toCharArray()
            signature[10] = if (signature[10] == 'A') 'B' else 'A'
            return token.substringBeforeLast('.') + "." + String(signature)
        }

        private fun replaceAt(text: String, index: Int, character: Char): String =
            text.substring(0, index) + character + text.substring(index + 1)

        private fun verifyWith(key: String, format: String = RAW): Map<String, String> = mapOf(
            JwtTool.OPTION_MODE to JwtTool.MODE_VERIFY,
            JwtTool.OPTION_KEY to key,
            JwtTool.OPTION_KEY_FORMAT to format
        )

        private fun buildWith(alg: String, key: String): Map<String, String> = mapOf(
            JwtTool.OPTION_MODE to JwtTool.MODE_BUILD,
            JwtTool.OPTION_ALGORITHM to alg,
            JwtTool.OPTION_KEY to key
        )

        private fun expecting(alg: String): Pair<String, String> = JwtTool.OPTION_EXPECTED_ALGORITHM to alg

        private fun algorithmMismatch(header: String, expected: String): String =
            "The token header algorithm $header does not match the expected algorithm $expected."

        private fun segments(count: Int): String = "A JWT has 3 segments separated by dots, but this token has $count."

        private fun base64(segment: String): String = "The $segment segment is not valid Base64URL."

        private fun at(column: Int): TextPosition = TextPosition(1, column)

        private fun exp(delta: Long): String = """{"exp":${NOW_SECONDS + delta}}"""

        private fun nbf(delta: Long): String = """{"nbf":${NOW_SECONDS + delta}}"""

        private fun iat(delta: Long): String = """{"iat":${NOW_SECONDS + delta}}"""

        @JvmStatic
        fun decodeCases(): List<DecodeCase> = listOf(
            DecodeCase("HS256", signed("HS256", hmac("HmacSHA256", SECRET_256)), 32, SECRET_256),
            DecodeCase("HS384", signed("HS384", hmac("HmacSHA384", SECRET_384)), 48, SECRET_384),
            DecodeCase("HS512", signed("HS512", hmac("HmacSHA512", SECRET_512)), 64, SECRET_512),
            DecodeCase("RS256", RS256_TOKEN, 256, publicPem(RSA)),
            DecodeCase("RS384", signed("RS384", jca("SHA384withRSA", RSA.private)), 256, publicPem(RSA)),
            DecodeCase("RS512", signed("RS512", jca("SHA512withRSA", RSA.private)), 256, publicPem(RSA)),
            DecodeCase("PS256", signed("PS256", jca("RSASSA-PSS", RSA.private, pss(256))), 256, publicPem(RSA)),
            DecodeCase("PS384", signed("PS384", jca("RSASSA-PSS", RSA.private, pss(384))), 256, publicPem(RSA)),
            DecodeCase("PS512", signed("PS512", jca("RSASSA-PSS", RSA.private, pss(512))), 256, publicPem(RSA)),
            DecodeCase("ES256", ES256_TOKEN, 64, publicPem(P256)),
            DecodeCase("ES384", signed("ES384", jca("SHA384withECDSAinP1363Format", P384.private)), 96, publicPem(P384)),
            DecodeCase("ES512", signed("ES512", jca("SHA512withECDSAinP1363Format", P521.private)), 132, publicPem(P521)),
            DecodeCase("EdDSA", ED_TOKEN, 64, publicPem(ED))
        )

        @JvmStatic
        fun claimCases(): List<ClaimCase> = listOf(
            ClaimCase(
                "string claims in standard order",
                """{"jti":"id-7","sub":"alice","iss":"https://issuer.example"}""",
                listOf(ISS to "https://issuer.example", SUB to "alice", JTI to "id-7")
            ),
            ClaimCase("audience string", """{"aud":"api"}""", listOf(AUD to "api")),
            ClaimCase("audience array", """{"aud":["api","web","mobile"]}""", listOf(AUD to "api, web, mobile")),
            ClaimCase("audience single element array", """{"aud":["api"]}""", listOf(AUD to "api")),
            ClaimCase(
                "exp exactly now is expired", exp(0), listOf(EXP to "2026-01-01T00:00:00Z (now)"),
                listOf("The token expired at 2026-01-01T00:00:00Z (now)."), expired = true
            ),
            ClaimCase("exp one second ahead", exp(1), listOf(EXP to "2026-01-01T00:00:01Z (in 1 second)")),
            ClaimCase(
                "exp one second ago is expired", exp(-1), listOf(EXP to "2025-12-31T23:59:59Z (1 second ago)"),
                listOf("The token expired at 2025-12-31T23:59:59Z (1 second ago)."), expired = true
            ),
            ClaimCase("exp half a second ahead", """{"exp":1767225600.5}""", listOf(EXP to "2026-01-01T00:00:00.500Z (now)")),
            ClaimCase(
                "nbf one second ahead is not yet valid", nbf(1), listOf(NBF to "2026-01-01T00:00:01Z (in 1 second)"),
                listOf("The token is not valid before 2026-01-01T00:00:01Z (in 1 second)."), notYetValid = true
            ),
            ClaimCase("nbf exactly now is valid", nbf(0), listOf(NBF to "2026-01-01T00:00:00Z (now)")),
            ClaimCase("iat 59 seconds ago", iat(-59), listOf(IAT to "2025-12-31T23:59:01Z (59 seconds ago)")),
            ClaimCase("iat two days ago", iat(-172_800), listOf(IAT to "2025-12-30T00:00:00Z (2 days ago)")),
            ClaimCase("exp one minute ahead", exp(60), listOf(EXP to "2026-01-01T00:01:00Z (in 1 minute)")),
            ClaimCase("exp 59 minutes ahead", exp(3_599), listOf(EXP to "2026-01-01T00:59:59Z (in 59 minutes)")),
            ClaimCase("exp 23 hours ahead", exp(86_399), listOf(EXP to "2026-01-01T23:59:59Z (in 23 hours)")),
            ClaimCase("exp one day ahead", exp(86_400), listOf(EXP to "2026-01-02T00:00:00Z (in 1 day)")),
            ClaimCase(
                "non-numeric exp string", """{"exp":"tomorrow"}""", listOf(EXP to "tomorrow"),
                listOf("The exp claim is not a numeric date: tomorrow")
            ),
            ClaimCase(
                "non-numeric nbf and null iat", """{"iat":null,"nbf":true}""", listOf(NBF to "true", IAT to "null"),
                listOf("The nbf claim is not a numeric date: true", "The iat claim is not a numeric date: null")
            ),
            ClaimCase(
                "exp beyond the instant range", """{"exp":99999999999999999999}""",
                listOf(EXP to "99999999999999999999"),
                listOf("The exp claim is not a numeric date: 99999999999999999999")
            ),
            ClaimCase("no standard claims", """{"role":"admin"}""", emptyList())
        )

        @JvmStatic
        fun roundTripCases(): List<RoundTripCase> {
            val rsaPem = privatePem(RSA)
            val rsaPublic = publicPem(RSA)
            val rsaJwk = rsaJwk(RSA)
            val p384Jwk = ecJwk(Curve.P_384, P384)
            return listOf(
                RoundTripCase("HS256 raw secret", "HS256", SECRET_256, RAW, SECRET_256, RAW, "", "hs-256", "JWT", 32),
                RoundTripCase("HS384 raw secret", "HS384", SECRET_384, RAW, SECRET_384, RAW, "", "hs-384", "at+jwt", 48),
                RoundTripCase("HS512 raw secret without kid or typ", "HS512", SECRET_512, RAW, SECRET_512, RAW, "", "", "", 64),
                RoundTripCase("HS256 hex secret", "HS256", HEX_SECRET, "HEX", HEX_SECRET, "HEX", "", "hex", "JWT", 32),
                RoundTripCase("HS512 base64 secret", "HS512", B64_SECRET, "BASE64", B64_SECRET, "BASE64", "", "b64", "JWT", 64),
                RoundTripCase("HS384 oct jwk", "HS384", OCT_JWK, AUTO, OCT_JWK, AUTO, "", "oct", "JWT", 48),
                RoundTripCase("RS256 pem", "RS256", rsaPem, RAW, rsaPublic, RAW, "", "rsa-pem", "JWT", 256),
                RoundTripCase(
                    "RS384 jwk", "RS384", rsaJwk.toJSONString(), AUTO, rsaJwk.toPublicJWK().toJSONString(), AUTO,
                    "", "rsa-jwk", "JWT", 256
                ),
                RoundTripCase("RS512 pem", "RS512", rsaPem, RAW, rsaPublic, RAW, "", "rsa-512", "at+jwt", 256),
                RoundTripCase("PS256 pem", "PS256", rsaPem, RAW, rsaPublic, RAW, "", "pss-256", "JWT", 256),
                RoundTripCase(
                    "PS384 jwk", "PS384", rsaJwk.toJSONString(), AUTO, rsaJwk.toPublicJWK().toJSONString(), AUTO,
                    "", "pss-384", "JWT", 256
                ),
                RoundTripCase(
                    "PS512 encrypted pem with password", "PS512", ENCRYPTED_PEM, RAW, rsaPublic, RAW,
                    KEY_PASSWORD, "pss-512", "JWT", 256
                ),
                RoundTripCase("ES256 pem", "ES256", privatePem(P256), RAW, publicPem(P256), RAW, "", "p-256", "JWT", 64),
                RoundTripCase(
                    "ES384 jwk", "ES384", p384Jwk.toJSONString(), AUTO, p384Jwk.toPublicJWK().toJSONString(), AUTO,
                    "", "p-384", "JWT", 96
                ),
                RoundTripCase("ES512 pem", "ES512", privatePem(P521), RAW, publicPem(P521), RAW, "", "p-521", "JWT", 132),
                RoundTripCase("EdDSA pem", "EdDSA", privatePem(ED), RAW, publicPem(ED), RAW, "", "ed-pem", "JWT", 64),
                RoundTripCase(
                    "EdDSA okp jwk", "EdDSA", OKP.toJSONString(), AUTO, OKP.toPublicJWK().toJSONString(), AUTO,
                    "", "ed-jwk", "JWT", 64
                )
            )
        }

        @JvmStatic
        fun integrityCases(): List<IntegrityCase> = listOf(
            IntegrityCase("HS256 tampered payload", tamperPayload(HS256_TOKEN), verifyWith(SECRET_256), "HS256", MISMATCH),
            IntegrityCase("RS256 tampered payload", tamperPayload(RS256_TOKEN), verifyWith(publicPem(RSA)), "RS256", MISMATCH),
            IntegrityCase(
                "ES256 tampered signature", tamperSignature(ES256_TOKEN), verifyWith(publicPem(P256)), "ES256", MISMATCH
            ),
            IntegrityCase("EdDSA tampered signature", tamperSignature(ED_TOKEN), verifyWith(publicPem(ED)), "EdDSA", MISMATCH),
            IntegrityCase(
                "HS512 wrong secret", signed("HS512", hmac("HmacSHA512", SECRET_512)),
                verifyWith(SECRET_512.reversed()), "HS512", MISMATCH
            ),
            IntegrityCase(
                "PS256 wrong rsa key", signed("PS256", jca("RSASSA-PSS", RSA.private, pss(256))),
                verifyWith(publicPem(RSA_OTHER)), "PS256", MISMATCH
            ),
            IntegrityCase(
                "ES384 wrong ec key", signed("ES384", jca("SHA384withECDSAinP1363Format", P384.private)),
                verifyWith(publicPem(P384_OTHER)), "ES384", MISMATCH
            ),
            IntegrityCase("ES256 wrong ec key", ES256_TOKEN, verifyWith(publicPem(P256_OTHER)), "ES256", MISMATCH),
            IntegrityCase("EdDSA wrong key", ED_TOKEN, verifyWith(publicPem(ED_OTHER)), "EdDSA", MISMATCH),
            IntegrityCase(
                "HS256 token expected HS384", HS256_TOKEN, verifyWith(SECRET_384) + expecting("HS384"), "HS256",
                algorithmMismatch("HS256", "HS384")
            ),
            IntegrityCase(
                "RS256 token expected PS256", RS256_TOKEN, verifyWith(publicPem(RSA)) + expecting("PS256"), "RS256",
                algorithmMismatch("RS256", "PS256")
            ),
            IntegrityCase(
                "HS256 token with rsa key expected RS256", HS256_TOKEN, verifyWith(publicPem(RSA)) + expecting("RS256"),
                "HS256", algorithmMismatch("HS256", "RS256")
            ),
            IntegrityCase("alg none without key", NONE_TOKEN, mapOf(JwtTool.OPTION_MODE to JwtTool.MODE_VERIFY), "none", UNSECURED),
            IntegrityCase(
                "alg none with key and expected HS256", NONE_TOKEN, verifyWith(SECRET_256) + expecting("HS256"),
                "none", UNSECURED
            ),
            IntegrityCase("alg none with signature bytes", NONE_TOKEN + SIG, verifyWith(SECRET_256), "none", UNSECURED)
        )

        @JvmStatic
        fun malformedCases(): List<MalformedCase> {
            val l = H.length
            val m = P.length
            val token = JwtTool.SEGMENT_TOKEN
            val header = JwtTool.SEGMENT_HEADER
            val payload = JwtTool.SEGMENT_PAYLOAD
            val signature = JwtTool.SEGMENT_SIGNATURE
            return listOf(
                MalformedCase("empty input", "", token, at(1), EMPTY_REASON),
                MalformedCase("whitespace only", "   ", token, at(4), EMPTY_REASON),
                MalformedCase("one segment", H, token, at(l + 1), segments(1)),
                MalformedCase("one segment on second line", "\nabc", token, TextPosition(2, 4), segments(1)),
                MalformedCase("two segments", "$H.$P", token, at(l + m + 2), segments(2)),
                MalformedCase("two segments after leading spaces", "  $H.$P", token, at(l + m + 4), segments(2)),
                MalformedCase("four segments", "$H.$P.$SIG.extra", token, at(l + m + 7), segments(4)),
                MalformedCase("five segments", "$H.$P.$SIG.a.b", token, at(l + m + 7), segments(5)),
                MalformedCase("plus in header", replaceAt(H, 3, '+') + ".$P.$SIG", header, at(4), base64(header)),
                MalformedCase("space inside header", replaceAt(H, 10, ' ') + ".$P.$SIG", header, at(11), base64(header)),
                MalformedCase("slash in payload", "$H." + replaceAt(P, 5, '/') + ".$SIG", payload, at(l + 7), base64(payload)),
                MalformedCase("padding inside payload", "$H." + replaceAt(P, 4, '=') + ".$SIG", payload, at(l + 6), base64(payload)),
                MalformedCase("bang in signature", "$H.$P.c2!n", signature, at(l + m + 5), base64(signature)),
                MalformedCase(
                    "signature of one character", "$H.$P.A", signature, at(l + m + 3),
                    "The signature segment could not be decoded: The signature is not valid Base64URL"
                ),
                MalformedCase("header not json", segment("not json") + ".$P.$SIG", header, at(1), HEADER_NOT_JSON),
                MalformedCase("header json array", segment("[1,2]") + ".$P.$SIG", header, at(1), HEADER_NOT_JSON),
                MalformedCase(
                    "payload json array", "$H." + segment("[1,2]") + ".$SIG", payload, at(l + 2),
                    "The payload segment does not decode to a JSON object."
                ),
                MalformedCase("header without alg", segment("""{"typ":"JWT"}""") + ".$P.$SIG", header, at(1), NO_ALG),
                MalformedCase("header with empty alg", segment("""{"alg":""}""") + ".$P.$SIG", header, at(1), NO_ALG),
                MalformedCase("header with numeric alg", segment("""{"alg":256}""") + ".$P.$SIG", header, at(1), NO_ALG)
            )
        }

        @JvmStatic
        fun unusableCases(): List<UnusableCase> {
            val key = JwtTool.OPTION_KEY
            val loadFailure = "The key could not be loaded"
            return listOf(
                UnusableCase(
                    "HS256 secret of 31 bytes", HS256_TOKEN, verifyWith(SECRET_256.drop(1)), key,
                    "HMAC key for HS256 must be at least 256 bits"
                ),
                UnusableCase(
                    "HS512 build with a 256-bit secret", EXACT_CLAIMS, buildWith("HS512", SECRET_256), key,
                    "HMAC key for HS512 must be at least 512 bits"
                ),
                UnusableCase("invalid hex secret", HS256_TOKEN, verifyWith("zz-not-hex", "HEX"), key, "The key is not valid HEX text"),
                UnusableCase("invalid base64 secret", HS256_TOKEN, verifyWith("!!!!", "BASE64"), key, "The key is not valid BASE64 text"),
                UnusableCase(
                    "garbage key text for RS256", RS256_TOKEN, verifyWith("not a key at all!"),
                    key, loadFailure
                ),
                UnusableCase("garbage jwk text for RS256", RS256_TOKEN, verifyWith("{not a key", AUTO), key, loadFailure),
                UnusableCase("truncated public key pem for ES256", ES256_TOKEN, verifyWith(TRUNCATED_PEM), key, loadFailure),
                UnusableCase("malformed rsa jwk", RS256_TOKEN, verifyWith("""{"kty":"RSA"}""", AUTO), key, loadFailure),
                UnusableCase(
                    "rsa public key cannot sign", EXACT_CLAIMS, buildWith("RS256", publicPem(RSA)), key,
                    "Signing requires a private key"
                ),
                UnusableCase(
                    "symmetric secret for RS256", RS256_TOKEN, verifyWith(SECRET_256.reversed()), key,
                    "Verification requires a public key"
                ),
                UnusableCase(
                    "encrypted key with a wrong password", RS256_TOKEN,
                    verifyWith(ENCRYPTED_PEM) + (JwtTool.OPTION_KEY_PASSWORD to "wrong-pass"), key, loadFailure
                ),
                UnusableCase(
                    "encrypted key without a password", RS256_TOKEN, verifyWith(ENCRYPTED_PEM),
                    JwtTool.OPTION_KEY_PASSWORD, "The key is protected; enter its password"
                ),
                UnusableCase(
                    "build without a signing key", EXACT_CLAIMS, buildWith("HS256", ""), key,
                    "Enter the key to sign the token with."
                ),
                UnusableCase("rsa key for ES256", ES256_TOKEN, verifyWith(publicPem(RSA)), null, "ES256 needs an EC key, but the key is an RSA key"),
                UnusableCase("ec key for RS256", RS256_TOKEN, verifyWith(publicPem(P256)), null, "RS256 needs an RSA key, but the key is an EC key")
            )
        }
    }
}
