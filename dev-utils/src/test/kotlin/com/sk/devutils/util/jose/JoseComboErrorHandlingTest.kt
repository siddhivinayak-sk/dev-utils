package com.sk.devutils.util.jose

import com.nimbusds.jose.JWEObject
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JoseComboErrorHandlingTest {
    private val utility = JoseComboUtility()
    private val codec = JoseComboCodec()

    private fun run(input: String, options: Map<String, String>): UtilityResult =
        utility.run(
            UtilityRequest(
                input.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8,
                CancellationToken.NEVER, ProgressSink.IGNORED
            )
        )

    private fun wrap(body: String, options: Map<String, String>): String =
        run(body, options + (JoseComboUtility.MODE to JoseComboUtility.MODE_WRAP)).output.toString(Charsets.UTF_8)

    private fun b64(text: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray())

    @Test
    fun `nested wrap exposes the signed token and controls the content type`() {
        val options = mapOf(
            JoseComboUtility.MODE to JoseComboUtility.MODE_WRAP,
            JoseComboUtility.WRAP_OUTPUT to "BOTH",
            JoseComboCodec.KEY_SIGN_ALGORITHM to "HS256",
            JoseComboUtility.SIGNING_KEY to "signing-secret-signing-secret-0123456789",
            JoseComboCodec.KEY_MANAGEMENT to "dir",
            JoseComboCodec.KEY_ENCRYPTION to "A128GCM",
            JoseComboUtility.ENCRYPTION_KEY to "0123456789abcdef",
            JoseComboUtility.KEY_FORMAT to "TEXT"
        )
        for (include in listOf(false, true)) {
            val result = run("""{"sub":"alice"}""", options + (JoseComboUtility.INCLUDE_CONTENT_TYPE to include.toString()))
            val token = result.output.toString(Charsets.UTF_8)
            assertEquals(if (include) "JWT" else null, JWEObject.parse(token).header.contentType)
            assertEquals(!include, result.warnings.isNotEmpty())
            val jwt = result.details.getValue("jwt")
            assertTrue((result.preview as PreviewModel.KeyValueTable).rows.any { it.second == jwt })
            val unwrapped = run(token, mapOf(
                JoseComboUtility.DECRYPTION_KEY to "0123456789abcdef",
                JoseComboUtility.VERIFICATION_KEY to "signing-secret-signing-secret-0123456789",
                JoseComboUtility.KEY_FORMAT to "TEXT"
            ))
            assertEquals(jwt, unwrapped.details["decryptedJwt"])
            assertEquals("true", unwrapped.details["verified"])
        }
    }

    @Test
    fun `explicit custom content type is preserved when checkbox is off`() {
        val result = run("""{"sub":"alice"}""", mapOf(
            JoseComboUtility.MODE to JoseComboUtility.MODE_WRAP,
            JoseComboUtility.WRAP_OUTPUT to "BOTH",
            JoseComboCodec.KEY_SIGN_ALGORITHM to "HS256",
            JoseComboUtility.SIGNING_KEY to "signing-secret-signing-secret-0123456789",
            JoseComboCodec.KEY_MANAGEMENT to "dir",
            JoseComboCodec.KEY_ENCRYPTION to "A128GCM",
            JoseComboUtility.ENCRYPTION_KEY to "0123456789abcdef",
            JoseComboUtility.KEY_FORMAT to "TEXT",
            JoseComboCodec.KEY_JWE_HEADERS to """{"cty":"JWT"}"""
        ))
        assertEquals("JWT", JWEObject.parse(result.output.toString(Charsets.UTF_8)).header.contentType)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `automatic secret format decodes a base64url dir key to the length the content encryption needs`() {
        val key = "Vc89HYnJGB9vAL4dU0xuCHlqqcO_iBkcJ9hw9asbOb6"
        for (encryption in listOf("A128CBC-HS256", "A256GCM")) {
            val wrapOptions = mapOf(
                JoseComboUtility.WRAP_OUTPUT to "JWE",
                JoseComboCodec.KEY_MANAGEMENT to "dir",
                JoseComboCodec.KEY_ENCRYPTION to encryption,
                JoseComboUtility.ENCRYPTION_KEY to key
            )
            val token = wrap("""{"sub":"alice"}""", wrapOptions)
            assertTrue(token.count { it == '.' } == 4, "$encryption: $token")
            val unwrapped = run(token, mapOf(JoseComboUtility.MODE to JoseComboUtility.MODE_UNWRAP, JoseComboUtility.DECRYPTION_KEY to key))
            assertTrue(unwrapped.output.toString(Charsets.UTF_8).contains("alice"), "$encryption: ${unwrapped.warnings}")
        }
    }

    @Test
    fun `automatic secret format keeps a text secret that already has the needed length`() {
        val key = "0123456789abcdef0123456789abcdef"
        val options = mapOf(
            JoseComboUtility.WRAP_OUTPUT to "JWE",
            JoseComboCodec.KEY_MANAGEMENT to "dir",
            JoseComboCodec.KEY_ENCRYPTION to "A128CBC-HS256",
            JoseComboUtility.ENCRYPTION_KEY to key
        )
        val token = wrap("""{"sub":"bob"}""", options)
        val text = run(token, mapOf(JoseComboUtility.MODE to JoseComboUtility.MODE_UNWRAP, JoseComboUtility.DECRYPTION_KEY to key, JoseComboUtility.KEY_FORMAT to "TEXT"))
        assertTrue(text.output.toString(Charsets.UTF_8).contains("bob"), text.warnings.toString())
    }

    @Test
    fun `decryption failure reports the decryption stage and no partial output`() {
        val token = wrap(
            """{"sub":"alice"}""",
            mapOf(
                JoseComboUtility.WRAP_OUTPUT to "JWE",
                JoseComboCodec.KEY_MANAGEMENT to "dir",
                JoseComboCodec.KEY_ENCRYPTION to "A128GCM",
                JoseComboUtility.ENCRYPTION_KEY to "0123456789abcdef"
            )
        )

        val result = run(token, mapOf(JoseComboUtility.DECRYPTION_KEY to "fedcba9876543210"))

        assertEquals(JoseComboFindings.stageLabel(JoseComboFindings.STAGE_DECRYPTION), result.details["failedStage"])
        assertEquals(0, result.output.size)
        assertNull(result.details["claims"])
        assertNull(result.details["decryptedJwt"])
    }

    @Test
    fun `verification failure still shows the claims as untrusted`() {
        val token = wrap(
            """{"sub":"alice"}""",
            mapOf(
                JoseComboUtility.WRAP_OUTPUT to "JWT",
                JoseComboCodec.KEY_SIGN_ALGORITHM to "HS256",
                JoseComboUtility.SIGNING_KEY to "signing-secret-signing-secret-0123456789"
            )
        )

        val result = run(token, mapOf(JoseComboUtility.VERIFICATION_KEY to "other-secret-other-secret-0123456789ab"))

        assertEquals(JoseComboFindings.stageLabel(JoseComboFindings.STAGE_VERIFICATION), result.details["failedStage"])
        assertTrue(result.output.toString(Charsets.UTF_8).contains("alice"))
        assertTrue(result.warnings.size > 1)
    }

    @Test
    fun `alg none is reported as unsigned`() {
        val token = "${b64("""{"alg":"none"}""")}.${b64("""{"sub":"alice"}""")}."

        val report = codec.unwrap(token, UnwrapOptions())

        assertEquals(SignatureState.UNSIGNED, report.signature)
        assertTrue(report.findings.any { it.code == "unsigned" })
        assertEquals(false, report.valid)
    }

    @Test
    fun `b64 false is reported as unsupported`() {
        val token = "${b64("""{"alg":"HS256","b64":false,"crit":["b64"]}""")}.payload.c2ln"

        val report = codec.unwrap(token, UnwrapOptions())

        assertEquals(JoseComboFindings.STAGE_PARSE, report.failedStage)
        assertTrue(report.findings.any { it.code == "b64Unsupported" })
    }
}
