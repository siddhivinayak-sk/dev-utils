package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.key.KeyGenerationSpec
import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.key.SymmetricAlgorithm
import com.sk.cryptoutils.crypto.key.SymmetricKeySpec
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import java.nio.charset.StandardCharsets
import java.util.Base64
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JoseDecoderBranchTest {

    private val decoder = JoseDecoder()
    private val provider = JoseDecoderProvider()

    @Test
    fun decodeSignedJwtExposesAlgorithmAndClaimTimes() {
        val result = decoder.decode(SIGNED_JWT)
        val success = assertInstanceOf(JoseDecodeResult.Success::class.java, result)
        assertEquals(JoseKind.JWS, success.decoding.kind)
        assertEquals("HS256", success.decoding.algorithm)
        assertTrue(success.decoding.claimTimes.any { it.claim == "iat" })
    }

    @Test
    fun decodeUnsecuredJwtIsRecognised() {
        val result = decoder.decode(UNSECURED_JWT)
        val success = assertInstanceOf(JoseDecodeResult.Success::class.java, result)
        assertEquals(JoseKind.UNSECURED_JWT, success.decoding.kind)
        assertEquals("none", success.decoding.algorithm)
    }

    @Test
    fun decodeCompactJweExposesEncryptionAndSegments() {
        val result = decoder.decode(COMPACT_JWE)
        val success = assertInstanceOf(JoseDecodeResult.Success::class.java, result)
        assertEquals(JoseKind.JWE, success.decoding.kind)
        assertEquals("RSA-OAEP", success.decoding.algorithm)
        assertEquals("A256GCM", success.decoding.encryption)
        assertEquals(4, success.decoding.segments.size)
    }

    @Test
    fun providerDecodesSignedJwtWithDetails() {
        val result = provider.execute(decodeRequest(SIGNED_JWT))
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertEquals("JWS", result.details["type"])
        assertEquals("COMPACT", result.details["serialization"])
        assertEquals("HS256", result.details["alg"])
        assertTrue(String(result.output, StandardCharsets.UTF_8).contains("Payload"))
    }

    @Test
    fun providerDecodesCompactJweWithEncryptionDetails() {
        val result = provider.execute(decodeRequest(COMPACT_JWE))
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertEquals("JWE", result.details["type"])
        assertEquals("RSA-OAEP", result.details["alg"])
        assertEquals("A256GCM", result.details["enc"])
    }

    @Test
    fun providerDecodesJsonSerializedJws() {
        val token = jsonJws()
        val result = provider.execute(decodeRequest(token))
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertEquals("JWS", result.details["type"])
        assertEquals("JSON", result.details["serialization"])
    }

    @Test
    fun providerDecodesJsonSerializedJwe() {
        val token = jsonJwe()
        val result = provider.execute(decodeRequest(token))
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertEquals("JWE", result.details["type"])
        assertEquals("JSON", result.details["serialization"])
    }

    @Test
    fun decodeReportsMalformedSegments() {
        val cases = listOf(
            Triple("bad base64 header", "@@@." + base64Url("{\"a\":1}") + ".AA", "header"),
            Triple("bad json header", base64Url("not json") + "." + base64Url("{\"a\":1}") + ".AA", "header"),
            Triple("wrong segment count", "one.two", "serialization"),
            Triple("empty", "   ", "input")
        )
        for ((label, token, segment) in cases) {
            val result = decoder.decode(token)
            val malformed = assertInstanceOf(JoseDecodeResult.Malformed::class.java, result, label)
            assertEquals(segment, malformed.segment, label)
        }
    }

    @Test
    fun providerReportsFailureForMalformedInput() {
        val result = provider.execute(decodeRequest("not-a-token"))
        assertEquals(Outcome.FAILED, result.outcome)
        assertNotNull(result.details["segment"])
        assertNotNull(result.details["reason"])
    }

    @Test
    fun providerRejectsEmptyInput() {
        val result = provider.execute(
            OperationRequest(
                JoseDecoderProvider.ALGORITHM_ID,
                OperationDirection.FORWARD,
                ParameterValues.EMPTY,
                null,
                ByteArray(0)
            )
        )
        assertEquals(Outcome.FAILED, result.outcome)
        assertNotNull(result.details["input"])
    }

    private fun decodeRequest(token: String): OperationRequest = OperationRequest(
        algorithmId = JoseDecoderProvider.ALGORITHM_ID,
        direction = OperationDirection.FORWARD,
        parameters = ParameterValues.EMPTY,
        keyMaterial = null,
        input = token.toByteArray(StandardCharsets.UTF_8)
    )

    private fun jsonJws(): String {
        val parameters = ParameterValues(
            mapOf("serialization" to ParameterValue.Choice(JwsSerialization.JSON_GENERAL.name))
        )
        val request = OperationRequest(
            algorithmId = "HS256",
            direction = OperationDirection.FORWARD,
            parameters = parameters,
            keyMaterial = hmacKey,
            input = CLAIMS
        )
        return String(JwsProvider().execute(request).output, StandardCharsets.UTF_8)
    }

    private fun jsonJwe(): String {
        val parameters = ParameterValues(
            mapOf(
                "alg" to ParameterValue.Choice("RSA-OAEP-256"),
                "enc" to ParameterValue.Choice("A256GCM"),
                "serialization" to ParameterValue.Choice(JweSerialization.JSON_GENERAL.name)
            )
        )
        val request = OperationRequest(
            algorithmId = JweProvider.JWE,
            direction = OperationDirection.FORWARD,
            parameters = parameters,
            keyMaterial = rsaKey,
            input = CLAIMS
        )
        return String(JweProvider().execute(request).output, StandardCharsets.UTF_8)
    }

    companion object {

        private val CLAIMS = "{\"sub\":\"1234567890\",\"iat\":1516239022}".toByteArray(StandardCharsets.UTF_8)

        private const val SIGNED_JWT =
            "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9." +
                "eyJzdWIiOiIxMjM0NTY3ODkwIiwibmFtZSI6IkpvaG4gRG9lIiwiaWF0IjoxNTE2MjM5MDIyfQ." +
                "SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"

        private const val UNSECURED_JWT =
            "eyJhbGciOiJub25lIn0." +
                "eyJpc3MiOiJqb2UiLCJleHAiOjEzMDA4MTkzODAsImh0dHA6Ly9leGFtcGxlLmNvbS9pc19yb290Ijp0cnVlfQ."

        private const val COMPACT_JWE =
            "eyJhbGciOiJSU0EtT0FFUCIsImVuYyI6IkEyNTZHQ00ifQ." +
                "OKOawDo13gRp2ojaHV7LFpZcgV7T6DVZKTyKOMTYUmKoTCVJRgckCL9kiMT03JGe" +
                "ipsEdY3mx_etLbbWSrFr05kLzcSr4qKAq7YN7e9jwQRb23nfa6c9d-StnImGyFDb" +
                "Sv04uVuxIp5Zms1gNxKKK2Da14B8S4rzVRltdYwam_lDp5XnZAYpQdb76FdIKLaV" +
                "mqgfwX7XWRxv2322i-vDxRfqNzo_tETKzpVLzfiwQyeyPGLBIO56YJ7eObdv0je8" +
                "1860ppamavo35UgoRdbYaBcoh9QcfylQr66oc6vFWXRcZ_ZT2LawVCWTIy3brGPi" +
                "6UklfCpIMfIjf7iGdXKHzg." +
                "48V1_ALb6US04U3b." +
                "5eym8TW_c8SuK0ltJ3rpYIzOeDQz7TALvtu6UG9oMo4vpzs9tX_EFShS8iB7j6ji" +
                "SdiwkIr3ajwQzaBtQD_A." +
                "XFBoMYUZodetZdvTiFvSkQ"

        private val generator = KeyGenerator()

        private fun keyFrom(spec: KeyGenerationSpec): KeyMaterial = generator.generate(spec).keyMaterial

        private val hmacKey = keyFrom(SymmetricKeySpec(SymmetricAlgorithm.HMAC, 256))
        private val rsaKey = keyFrom(RsaKeySpec(2048))

        private fun base64Url(text: String): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray(StandardCharsets.UTF_8))
    }
}
