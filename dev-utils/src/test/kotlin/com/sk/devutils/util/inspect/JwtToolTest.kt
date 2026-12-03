package com.sk.devutils.util.inspect

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.crypto.CryptoTextEncoding
import com.sk.devutils.util.crypto.KeyGeneratorTool.KeyType
import com.sk.devutils.util.crypto.KeyHalf
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.Verdict
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.HexFormat
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import tools.jackson.databind.json.JsonMapper

class JwtToolTest {
    private val now: Instant = Instant.parse("2026-01-01T00:00:00Z")
    private val registry = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(registry, 2)
    private val tool = JwtTool(registry, engine, Clock.fixed(now, ZoneOffset.UTC))

    @AfterTest
    fun closeEngine() {
        engine.close()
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

    private fun segment(json: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())

    private fun pem(label: String, encoded: ByteArray): String =
        "-----BEGIN $label-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(encoded) +
            "\n-----END $label-----\n"

    private fun build(claims: String, algorithm: String, key: String, extra: Map<String, String> = emptyMap()): String {
        val options = buildOptions(algorithm, key) + HELPERS_OFF + extra
        val build = request(claims, options)
        assertEquals(emptyList(), tool.validate(build))
        return text(tool.run(build).output)
    }

    private fun buildOptions(algorithm: String, key: String) = mapOf(
        JwtTool.OPTION_MODE to JwtTool.MODE_BUILD,
        JwtTool.OPTION_ALGORITHM to algorithm,
        JwtTool.OPTION_KEY to key
    )

    private fun payloadOf(token: String) = MAPPER.readTree(Base64.getUrlDecoder().decode(token.split('.')[1]))

    private fun verifyOptions(key: String) = mapOf(JwtTool.OPTION_MODE to JwtTool.MODE_VERIFY, JwtTool.OPTION_KEY to key)

    private fun asymmetricRoundTrip(algorithm: String, pair: KeyPair) {
        val token = build(CLAIMS, algorithm, pem("PRIVATE KEY", pair.private.encoded))
        val verify = request(token, verifyOptions(pem("PUBLIC KEY", pair.public.encoded)))
        assertEquals(emptyList(), tool.validate(verify))
        val result = tool.run(verify)
        assertEquals(JwtTool.VERIFIED_TRUE, result.details[JwtTool.DETAIL_VERIFIED])
        assertEquals(algorithm, result.details[JwtTool.DETAIL_ALG])
        val other = KeyPairGenerator.getInstance(pair.public.algorithm).apply {
            if (pair.public.algorithm == "EC") initialize(ECGenParameterSpec("secp256r1")) else initialize(2048)
        }.generateKeyPair()
        val wrong = request(token, verifyOptions(pem("PUBLIC KEY", other.public.encoded)))
        val invalid = tool.run(wrong)
        assertEquals(JwtTool.VERIFIED_FALSE, invalid.details[JwtTool.DETAIL_VERIFIED])
        assertEquals(false, invalid.verdict?.valid)
    }

    @Test
    fun `descriptor declares the jwt inspection tool with jws algorithms`() {
        val descriptor = tool.descriptor
        assertEquals("jwt", descriptor.id)
        assertEquals(UtilityCategory.INSPECTION, descriptor.category)
        assertEquals(InputKind.TEXT, descriptor.inputKind)
        assertTrue("RS256" in tool.algorithms && "ES256" in tool.algorithms)
        assertEquals("HS256", tool.defaultAlgorithm)
    }

    @Test
    fun `decode shows segments and claim timestamps without a key`() {
        val token = build(CLAIMS, "HS256", SECRET, mapOf(JwtTool.OPTION_KID to "k1"))
        val result = tool.run(request(token))
        val report = text(result.output)
        assertTrue("\"alg\": \"HS256\"" in report)
        assertTrue("\"sub\": \"alice\"" in report)
        assertTrue(token.substringAfterLast('.') in report)
        assertTrue("2026-01-01T01:00:00Z (in 1 hour)" in report)
        assertTrue("2025-12-31T23:00:00Z (1 hour ago)" in report)
        assertEquals(JwtTool.VERIFIED_NOT_CHECKED, result.details[JwtTool.DETAIL_VERIFIED])
        assertEquals("JWT", result.details[JwtTool.DETAIL_TYP])
        assertEquals("k1", result.details[JwtTool.DETAIL_KID])
        assertEquals("false", result.details[JwtTool.DETAIL_EXPIRED])
        assertEquals("32", result.details[JwtTool.DETAIL_SIGNATURE_BYTES])
        val rows = assertIs<PreviewModel.KeyValueTable>(result.preview).rows.map { it.second }
        assertTrue("alice" in rows && "api, web" in rows && "id-7" in rows)
        assertEquals(emptyList(), result.warnings)
    }

    @Test
    fun `expired and not yet valid tokens are flagged as warnings`() {
        val claims = """{"exp":1767222000,"nbf":1767232800}"""
        val token = segment(HS_HEADER) + "." + segment(claims) + ".c2ln"
        val result = tool.run(request(token))
        assertEquals("true", result.details[JwtTool.DETAIL_EXPIRED])
        assertEquals("true", result.details[JwtTool.DETAIL_NOT_YET_VALID])
        assertEquals(2, result.warnings.size)
    }

    @Test
    fun `hs256 round trip passes and a wrong secret is a mismatch`() {
        val token = build(CLAIMS, "HS256", SECRET)
        val verified = tool.run(request(token, verifyOptions(SECRET)))
        assertEquals(JwtTool.VERIFIED_TRUE, verified.details[JwtTool.DETAIL_VERIFIED])
        assertEquals(Verdict.VALID, verified.verdict)
        val wrong = request(token, verifyOptions(SECRET.reversed()))
        assertEquals(emptyList(), tool.validate(wrong))
        val invalid = tool.run(wrong)
        assertEquals(JwtTool.VERIFIED_FALSE, invalid.details[JwtTool.DETAIL_VERIFIED])
        assertEquals(Verdict.invalid(MISMATCH), invalid.verdict)
        assertTrue(text(invalid.output).endsWith(MISMATCH))
    }

    @Test
    fun `a valid signature on an expired token is an invalid verdict with the reason`() {
        val claims = """{"sub":"alice","exp":1767222000}"""
        val token = build(claims, "HS256", SECRET)
        val result = tool.run(request(token, verifyOptions(SECRET)))
        assertEquals(JwtTool.VERIFIED_TRUE, result.details[JwtTool.DETAIL_VERIFIED])
        assertEquals(
            Verdict.invalid("The signature is valid, but the token expired at 2025-12-31T23:00:00Z (1 hour ago)."),
            result.verdict
        )
    }

    @Test
    fun `build time helpers set the claims from the clock and warn about replaced input claims`() {
        val jti = UUID.fromString("123e4567-e89b-42d3-a456-426614174000")
        val berlin = JwtTool(registry, engine, Clock.fixed(now, ZoneOffset.UTC), zone = ZoneId.of("Europe/Berlin"), jtiSource = { jti })
        val options = buildOptions("HS256", SECRET) + mapOf(
            JwtTool.OPTION_NOT_BEFORE_OFFSET to "-60",
            JwtTool.OPTION_GENERATE_JTI to "true"
        )
        val build = request("""{"sub":"alice","iat":1,"exp":2}""", options)
        assertEquals(emptyList(), berlin.validate(build))
        val result = berlin.run(build)
        val payload = payloadOf(text(result.output))
        assertEquals(MAPPER.readTree("""{"sub":"alice","iat":1767225600,"exp":1767229200,"nbf":1767225540,"jti":"$jti"}"""), payload)
        assertEquals(
            listOf(
                "The iat claim in the input was replaced by the Issued at = now option.",
                "The exp claim in the input was replaced by the Expires in (seconds) option."
            ),
            result.warnings
        )
        assertEquals(MAPPER.readTree(HS_HEADER), MAPPER.readTree(result.details.getValue(JwtTool.DETAIL_HEADER)))
        assertEquals(payload, MAPPER.readTree(result.details.getValue(JwtTool.DETAIL_CLAIMS)))
        val times = mapOf(
            JwtTool.DETAIL_IAT_UTC to "2026-01-01 00:00:00 UTC",
            JwtTool.DETAIL_IAT_LOCAL to "2026-01-01 01:00:00 CET (+01:00)",
            JwtTool.DETAIL_NBF_UTC to "2025-12-31 23:59:00 UTC",
            JwtTool.DETAIL_NBF_LOCAL to "2026-01-01 00:59:00 CET (+01:00)",
            JwtTool.DETAIL_EXP_UTC to "2026-01-01 01:00:00 UTC",
            JwtTool.DETAIL_EXP_LOCAL to "2026-01-01 02:00:00 CET (+01:00)",
            JwtTool.DETAIL_EXPIRES_IN to "in 1 h"
        )
        assertEquals(times, result.details.filterKeys { it in times })
    }

    @Test
    fun `build without helpers keeps input claims and describes the expiry`() {
        val cases = mapOf(
            """{"exp":1767229199}""" to "in 59 min 59 s",
            """{"exp":1767225300}""" to "expired 5 min ago",
            """{"exp":1767225600}""" to "expired now",
            """{"exp":1767321601}""" to "in 1 d 2 h 40 min 1 s",
            """{"sub":"alice"}""" to "no expiry"
        )
        cases.forEach { (claims, expiresIn) ->
            val result = tool.run(request(claims, buildOptions("HS256", SECRET) + HELPERS_OFF))
            assertEquals(MAPPER.readTree(claims), payloadOf(text(result.output)), claims)
            assertEquals(expiresIn, result.details[JwtTool.DETAIL_EXPIRES_IN], claims)
            assertEquals(null, result.details[JwtTool.DETAIL_IAT_UTC], claims)
        }
        val expired = tool.run(request("""{"exp":1767225300}""", buildOptions("HS256", SECRET) + HELPERS_OFF))
        assertEquals(listOf("The token expired at 2025-12-31T23:55:00Z (5 minutes ago)."), expired.warnings)
        assertEquals("2025-12-31 23:55:00 UTC", expired.details[JwtTool.DETAIL_EXP_UTC])
    }

    @Test
    fun `default build options add iat and a one hour exp`() {
        val result = tool.run(request("""{"sub":"alice"}""", buildOptions("HS256", SECRET)))
        val payload = payloadOf(text(result.output))
        assertEquals(1767225600L, payload.get("iat").longValue())
        assertEquals(3600L, payload.get("exp").longValue() - payload.get("iat").longValue())
        assertEquals(false, payload.has("nbf") || payload.has("jti"))
        assertEquals(emptyList(), result.warnings)
    }

    @Test
    fun `auto key format reads hex and base64 secrets that fit the algorithm and text otherwise`() {
        val bytes = ByteArray(32) { (it * 11 + 5).toByte() }
        val hex = HexFormat.of().formatHex(bytes)
        val base64 = Base64.getEncoder().encodeToString(bytes)
        val token = build(CLAIMS, "HS256", hex)
        listOf(hex, base64, hex.chunked(2).joinToString(" ")).forEach { key ->
            assertEquals(Verdict.VALID, tool.run(request(token, verifyOptions(key))).verdict, key)
        }
        val raw = tool.run(request(token, verifyOptions(hex) + (JwtTool.OPTION_KEY_FORMAT to "RAW")))
        assertEquals(Verdict.VALID, raw.verdict)
        assertTrue(raw.warnings.any { "Hex" in it }, raw.warnings.toString())
        val wrong = request(token, verifyOptions(HexFormat.of().formatHex(ByteArray(32) { 7 })))
        assertEquals(false, tool.run(wrong).verdict?.valid)
        val textToken = build(CLAIMS, "HS256", SECRET)
        val asText = tool.run(request(textToken, verifyOptions(SECRET) + (JwtTool.OPTION_KEY_FORMAT to "RAW")))
        assertEquals(Verdict.VALID, asText.verdict)
    }

    @Test
    fun `secret detection prefers pem and jwk then hex then base64 then text`() {
        val pem = "-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PUBLIC KEY-----"
        assertEquals(CryptoTextEncoding.AUTO, JwtSecretFormat.detect(pem, 256))
        assertEquals(CryptoTextEncoding.AUTO, JwtSecretFormat.detect(""" {"kty":"oct","k":"AA"}""", 256))
        assertEquals(CryptoTextEncoding.HEX, JwtSecretFormat.detect("ab".repeat(32), 256))
        assertEquals(CryptoTextEncoding.RAW, JwtSecretFormat.detect("ab".repeat(31), 256))
        assertEquals(CryptoTextEncoding.BASE64, JwtSecretFormat.detect("QUJD".repeat(11), 256))
        assertEquals(CryptoTextEncoding.RAW, JwtSecretFormat.detect("QUJD".repeat(10), 256))
        assertEquals(CryptoTextEncoding.RAW, JwtSecretFormat.detect("a-string-secret-at-least-256-bits-long", 256))
        assertEquals(CryptoTextEncoding.RAW, JwtSecretFormat.detect("correct horse battery staple and a few more words", 256))
        assertEquals(CryptoTextEncoding.RAW, JwtSecretFormat.detect(SECRET, 256))
        assertEquals(CryptoTextEncoding.RAW, JwtSecretFormat.detect("   ", 256))
    }

    @Test
    fun `key field generate offers key types for the mode and algorithm`() {
        val build = tool.keyFieldContext(
            JwtTool.OPTION_KEY,
            mapOf(JwtTool.OPTION_MODE to JwtTool.MODE_BUILD, JwtTool.OPTION_ALGORITHM to "ES384")
        )
        assertEquals(listOf(KeyType.EC_P384), build.keyTypes)
        assertEquals(KeyHalf.PRIVATE, build.half)
        assertEquals("ES384", build.algorithmName)
        val verify = tool.keyFieldContext(
            JwtTool.OPTION_KEY,
            mapOf(JwtTool.OPTION_MODE to JwtTool.MODE_VERIFY, JwtTool.OPTION_EXPECTED_ALGORITHM to "RS256")
        )
        assertEquals(KeyHalf.PUBLIC, verify.half)
        assertTrue(verify.keyTypes.all { it.name.startsWith("RSA") })
        val header = tool.keyFieldContext(JwtTool.OPTION_KEY, mapOf(JwtTool.OPTION_MODE to JwtTool.MODE_VERIFY))
        assertEquals(null, header.algorithmName)
        assertTrue(header.keyTypes.containsAll(listOf(KeyType.HMAC_SHA256, KeyType.RSA_2048, KeyType.ED25519)))
        val defaults = tool.keyFieldContext(JwtTool.OPTION_KEY, emptyMap())
        assertEquals(KeyType.HMAC_SHA256, defaults.keyTypes.first())
    }

    @Test
    fun `rs256 and es256 tokens round trip with generated keys`() {
        asymmetricRoundTrip("RS256", KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair())
        val ec = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        asymmetricRoundTrip("ES256", ec)
    }

    @Test
    fun `expected algorithm unlike the header is a mismatch`() {
        val token = build(CLAIMS, "HS256", SECRET)
        val options = verifyOptions(SECRET + SECRET) + (JwtTool.OPTION_EXPECTED_ALGORITHM to "HS512")
        val result = tool.run(request(token, options))
        val reason = "The token header algorithm HS256 does not match the expected algorithm HS512."
        assertEquals(Verdict.invalid(reason), result.verdict)
        assertEquals(reason, result.details[JwtTool.DETAIL_REASON])
    }

    @Test
    fun `alg none never verifies`() {
        val token = segment("""{"alg":"none"}""") + "." + segment(CLAIMS) + "."
        val decoded = tool.run(request(token))
        assertEquals(1, decoded.warnings.size)
        val result = tool.run(request(token, verifyOptions(SECRET)))
        assertEquals(JwtTool.VERIFIED_FALSE, result.details[JwtTool.DETAIL_VERIFIED])
        assertEquals(JwtTool.ALG_NONE, result.details[JwtTool.DETAIL_ALG])
        assertEquals(false, result.verdict?.valid)
    }

    @Test
    fun `malformed segments are format errors with positions`() {
        val twoParts = tool.validate(request("abc.def")).single()
        assertEquals(TextPosition(1, 8), twoParts.position)
        val badChar = segment(HS_HEADER) + ".pay+load.sig"
        val badFinding = tool.validate(request(badChar)).single()
        assertEquals(TextPosition(1, segment(HS_HEADER).length + 5), badFinding.position)
        val notJson = segment(HS_HEADER) + "." + segment("not json") + ".sig"
        val failure = assertFailsWith<JwtMalformedException> { tool.run(request(notJson)) }
        assertEquals(JwtTool.SEGMENT_PAYLOAD, failure.segment)
        assertEquals(TextPosition(1, segment(HS_HEADER).length + 2), failure.position)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure))
        val noAlg = assertFailsWith<JwtMalformedException> { tool.run(request(segment("{}") + "." + segment(CLAIMS) + ".")) }
        assertEquals(JwtTool.SEGMENT_HEADER, noAlg.segment)
    }

    @Test
    fun `unusable keys and options are validation errors`() {
        val token = build(CLAIMS, "HS256", SECRET)
        val missing = tool.validate(request(token, mapOf(JwtTool.OPTION_MODE to JwtTool.MODE_VERIFY))).single()
        assertEquals(JwtTool.OPTION_KEY, missing.optionKey)
        val short = request(token, verifyOptions("short"))
        assertEquals(JwtTool.OPTION_KEY, tool.validate(short).single().optionKey)
        val failure = assertFailsWith<JwtKeyUnusableException> { tool.run(short) }
        assertEquals(FailureKind.VALIDATION, RemediationCatalog.kindOf(failure))
        val badMode = tool.validate(request(token, mapOf(JwtTool.OPTION_MODE to "SIGN"))).single()
        assertEquals(JwtTool.OPTION_MODE, badMode.optionKey)
        val badClaims = tool.validate(request("{\"a\":", mapOf(JwtTool.OPTION_MODE to JwtTool.MODE_BUILD, JwtTool.OPTION_KEY to SECRET)))
        assertTrue(badClaims.single().position != null)
    }

    private companion object {
        val MAPPER: JsonMapper = JsonMapper.builder().build()
        val HELPERS_OFF = mapOf(JwtTool.OPTION_ISSUED_AT_NOW to "false", JwtTool.OPTION_EXPIRES_IN to "0")
        const val SECRET = "0123456789abcdef0123456789abcdef"
        const val MISMATCH = "The signature does not match the token content and the key."
        const val HS_HEADER = """{"alg":"HS256","typ":"JWT"}"""
        const val CLAIMS =
            """{"iss":"https://issuer.example","sub":"alice","aud":["api","web"],""" +
                """"exp":1767229200,"nbf":1767222000,"iat":1767222000,"jti":"id-7","role":"admin"}"""
    }
}
