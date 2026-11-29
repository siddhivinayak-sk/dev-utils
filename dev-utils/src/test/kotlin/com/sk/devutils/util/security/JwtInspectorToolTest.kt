package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.mac.MacOperationProvider
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.devutils.util.inspect.JwtMalformedException
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JwtInspectorToolTest {

    private val fixedClock: Clock = Clock.fixed(Instant.ofEpochSecond(2_000), ZoneOffset.UTC)
    private val tool = JwtInspectorTool(clock = fixedClock)
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val macProvider = MacOperationProvider()

    private fun request(
        token: String,
        wordlist: String? = null,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ): UtilityRequest = UtilityRequest(
        token.toByteArray(StandardCharsets.UTF_8),
        wordlist?.toByteArray(StandardCharsets.UTF_8),
        options,
        StandardCharsets.UTF_8,
        cancellation,
        ProgressSink.IGNORED
    )

    private fun output(request: UtilityRequest): String =
        String(tool.run(request).output, StandardCharsets.UTF_8)

    private fun b64(text: String): String =
        urlEncoder.encodeToString(text.toByteArray(StandardCharsets.UTF_8))

    private fun hmac(macId: String, secret: ByteArray, input: ByteArray): ByteArray =
        macProvider.execute(
            OperationRequest(
                algorithmId = macId,
                direction = OperationDirection.FORWARD,
                parameters = ParameterValues.EMPTY,
                keyMaterial = KeyMaterial.Symmetric(SecretMaterial(secret, KeyFormat.RAW_BASE64), secret.size * 8),
                input = input
            )
        ).output

    private fun signedHs256(payload: String, secret: ByteArray): String {
        val signingInput = "${b64("""{"alg":"HS256","typ":"JWT"}""")}.${b64(payload)}"
        val signature = urlEncoder.encodeToString(
            hmac("HmacSHA256", secret, signingInput.toByteArray(StandardCharsets.US_ASCII))
        )
        return "$signingInput.$signature"
    }

    private fun unsignedToken(algorithm: String, payload: String): String =
        "${b64("""{"alg":"$algorithm","typ":"JWT"}""")}.${b64(payload)}."

    private fun headerOnly(algorithm: String, payload: String): String =
        "${b64("""{"alg":"$algorithm"}""")}.${b64(payload)}.AAAA"

    private fun rsaPublicKeyPem(): String {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val body = Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte()))
            .encodeToString(pair.public.encoded)
        return "-----BEGIN PUBLIC KEY-----\n$body\n-----END PUBLIC KEY-----\n"
    }

    @Test
    fun `descriptor is a dual-text security tool with wordlist and key options`() {
        val descriptor = tool.descriptor
        assertEquals(JwtInspectorTool.ID, descriptor.id)
        assertEquals(UtilityCategory.SECURITY, descriptor.category)
        assertEquals(InputKind.DUAL_TEXT, descriptor.inputKind)
        assertTrue(descriptor.isSecurityTool)
        assertEquals(1, descriptor.options.size)
        assertTrue(descriptor.options.any { it.key == JwtInspectorTool.OPTION_PUBLIC_KEY })
    }

    @Test
    fun `decodes header and payload without a key`() {
        val token = signedHs256("""{"sub":"alice","name":"Alice"}""", "k".toByteArray())
        val result = tool.run(request(token))
        val report = String(result.output, StandardCharsets.UTF_8)
        assertEquals("HS256", result.details[JwtInspectorTool.DETAIL_ALGORITHM])
        assertTrue(report.contains("\"alg\": \"HS256\""), report)
        assertTrue(report.contains("alice"), report)
    }

    @Test
    fun `flags alg none across case variants`() {
        for (algorithm in listOf("none", "None", "NONE")) {
            val result = tool.run(request(unsignedToken(algorithm, """{"sub":"x"}""")))
            assertEquals("true", result.details[JwtInspectorTool.DETAIL_ALG_NONE], algorithm)
            assertTrue(
                String(result.output, StandardCharsets.UTF_8).contains("Unsigned token"),
                algorithm
            )
        }
    }

    @Test
    fun `wordlist reports a hit with the matching line and a miss otherwise`() {
        val token = signedHs256("""{"sub":"x"}""", "s3cret".toByteArray())
        val hit = tool.run(request(token, wordlist = "wrong\ns3cret\nother"))
        assertEquals("true", hit.details[JwtInspectorTool.DETAIL_SECRET_FOUND])
        assertEquals("2", hit.details[JwtInspectorTool.DETAIL_SECRET_LINE])
        assertTrue(String(hit.output, StandardCharsets.UTF_8).contains("s3cret"))

        val miss = tool.run(request(token, wordlist = "wrong\nnope"))
        assertEquals("false", miss.details[JwtInspectorTool.DETAIL_SECRET_FOUND])
        assertTrue(String(miss.output, StandardCharsets.UTF_8).contains("No candidate"))
    }

    @Test
    fun `confirms algorithm confusion when the public key is the HMAC secret`() {
        val pem = rsaPublicKeyPem()
        val token = signedHs256("""{"sub":"x"}""", pem.toByteArray(StandardCharsets.UTF_8))
        val result = tool.run(
            request(token, options = mapOf(JwtInspectorTool.OPTION_PUBLIC_KEY to pem))
        )
        assertEquals("valid", result.details[JwtInspectorTool.DETAIL_KEY_STATUS])
        assertEquals("true", result.details[JwtInspectorTool.DETAIL_CONFUSION_CONFIRMED])
        assertNotNull(result.details[JwtInspectorTool.DETAIL_CONFUSION_FORM])
        assertTrue(
            String(result.output, StandardCharsets.UTF_8).contains("Confirmed algorithm confusion"),
            String(result.output, StandardCharsets.UTF_8)
        )
    }

    @Test
    fun `reports potential confusion for an asymmetric token with a supplied key`() {
        val pem = rsaPublicKeyPem()
        val result = tool.run(
            request(
                headerOnly("RS256", """{"sub":"x"}"""),
                options = mapOf(JwtInspectorTool.OPTION_PUBLIC_KEY to pem)
            )
        )
        assertEquals("true", result.details[JwtInspectorTool.DETAIL_CONFUSION])
        assertEquals("false", result.details[JwtInspectorTool.DETAIL_CONFUSION_CONFIRMED])
        assertEquals("valid", result.details[JwtInspectorTool.DETAIL_KEY_STATUS])
        assertTrue(
            String(result.output, StandardCharsets.UTF_8).contains("Potential algorithm confusion")
        )
    }

    @Test
    fun `an invalid public key yields an option finding`() {
        val token = signedHs256("""{"sub":"x"}""", "k".toByteArray())
        val brokenKey = "-----BEGIN PUBLIC KEY-----\n!!!not-valid!!!\n-----END PUBLIC KEY-----\n"
        val findings = tool.validate(
            request(token, options = mapOf(JwtInspectorTool.OPTION_PUBLIC_KEY to brokenKey))
        )
        assertEquals(1, findings.size)
        assertEquals(JwtInspectorTool.OPTION_PUBLIC_KEY, findings.single().optionKey)
        val result = tool.run(
            request(token, options = mapOf(JwtInspectorTool.OPTION_PUBLIC_KEY to brokenKey))
        )
        assertEquals("invalid", result.details[JwtInspectorTool.DETAIL_KEY_STATUS])
    }

    @Test
    fun `reports expired not-yet-valid and missing time claims`() {
        val expired = tool.run(request(signedHs256("""{"exp":1000,"nbf":500,"iat":500}""", "k".toByteArray())))
        assertEquals("true", expired.details[JwtInspectorTool.DETAIL_EXPIRED])
        assertEquals("false", expired.details[JwtInspectorTool.DETAIL_NOT_YET_VALID])

        val future = tool.run(request(signedHs256("""{"exp":10000,"nbf":5000,"iat":500}""", "k".toByteArray())))
        assertEquals("true", future.details[JwtInspectorTool.DETAIL_NOT_YET_VALID])
        assertEquals("false", future.details[JwtInspectorTool.DETAIL_EXPIRED])

        val missing = tool.run(request(signedHs256("""{"sub":"x"}""", "k".toByteArray())))
        val reported = missing.details[JwtInspectorTool.DETAIL_MISSING_CLAIMS].orEmpty()
        assertTrue(reported.contains("exp") && reported.contains("nbf") && reported.contains("iat"), reported)
    }

    @Test
    fun `a malformed token reports a segment and position and run throws`() {
        val malformed = "!!!.${b64("""{"sub":"x"}""")}.AAAA"
        val findings = tool.validate(request(malformed))
        val finding = findings.single()
        val position = assertNotNull(finding.position)
        assertEquals(1, position.line)
        assertFalse(finding.reason.isBlank())
        assertFailsWith<JwtMalformedException> { tool.run(request(malformed)) }
    }

    @Test
    fun `a cancelled request stops inspection`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        val token = signedHs256("""{"sub":"x"}""", "k".toByteArray())
        assertFailsWith<CancellationException> { tool.run(request(token, cancellation = cancelled)) }
    }
}
