package com.sk.cryptoutils.crypto.jose

import com.nimbusds.jose.PlainHeader
import com.nimbusds.jose.JWEObject
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.PlainJWT
import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.key.SymmetricAlgorithm
import com.sk.cryptoutils.crypto.key.SymmetricKeySpec
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import java.nio.charset.StandardCharsets
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JoseHeaderDetectionTest {

    private val jwt = JwtProvider()
    private val jwe = JweProvider()
    private val generator = KeyGenerator()

    @Test
    fun jwtKeyIsOptionalOnlyWhenDecodingSignedTokens() {
        val requirement = jwt.algorithms().single().keyRequirement
        assertTrue(requirement.requiredFor(OperationDirection.FORWARD))
        assertFalse(requirement.requiredFor(OperationDirection.REVERSE))
        assertFalse(requirement.alwaysRequired)
        val create = jwt.validate(jwtRequest(OperationDirection.FORWARD, mapOf("mode" to choice("SIGNED")), null, ByteArray(0)))
        assertTrue(create.any { it.field == "keyMaterial" }, create.toString())
        val token = signedToken("HS256", hmacKey())
        val decode = jwt.validate(jwtRequest(OperationDirection.REVERSE, mapOf("mode" to choice("SIGNED")), null, token))
        assertTrue(decode.none { it.field == "keyMaterial" }, decode.toString())
        val encrypted = jwt.validate(jwtRequest(OperationDirection.REVERSE, mapOf("mode" to choice("ENCRYPTED")), null, token))
        assertTrue(encrypted.any { it.field == "keyMaterial" }, encrypted.toString())
    }

    @Test
    fun signedTokenWithoutKeyIsDecodedButReportedAsNotVerified() {
        val token = signedToken("RS256", rsaKey())
        val values = mapOf("mode" to choice("SIGNED"), "signAlgorithm" to choice("RS256"))
        val result = jwt.execute(jwtRequest(OperationDirection.REVERSE, values, null, token))
        assertEquals(Outcome.INTEGRITY_FAILURE, result.outcome)
        assertTrue(String(result.output, StandardCharsets.UTF_8).contains("\"sub\":\"user-1\""))
        assertTrue(result.details.getValue("check.signature").startsWith("Failed: Not verified"))
        assertTrue(result.details.getValue("header").contains("RS256"))
        assertTrue(result.warnings.any { it.contains("not verified") }, result.warnings.toString())
    }

    @Test
    fun detectionTakesTheSignAlgorithmFromTheHeader() {
        val key = rsaKey()
        val token = signedToken("PS384", key)
        val pinned = jwt.execute(
            jwtRequest(OperationDirection.REVERSE, mapOf("mode" to choice("SIGNED"), "signAlgorithm" to choice("RS256")), key, token)
        )
        assertEquals(Outcome.INTEGRITY_FAILURE, pinned.outcome)
        val detected = jwt.execute(
            jwtRequest(
                OperationDirection.REVERSE,
                mapOf("mode" to choice("SIGNED"), "signAlgorithm" to choice("RS256"), JwtProvider.DETECT_FROM_HEADER to ParameterValue.Bool(true)),
                key,
                token
            )
        )
        assertEquals(Outcome.SUCCEEDED, detected.outcome, detected.details.toString())
        assertEquals("SIGNED", detected.details["mode"])
    }

    @Test
    fun detectionFindsTheModeAndEncryptionAlgorithmsOfAnEncryptedToken() {
        val key = ecKey()
        val created = jwt.execute(
            jwtRequest(
                OperationDirection.FORWARD,
                mapOf("mode" to choice("ENCRYPTED"), "alg" to choice("ECDH-ES+A128KW"), "enc" to choice("A128CBC-HS256"), "sub" to text("user-1")),
                key,
                ByteArray(0)
            )
        )
        assertEquals(Outcome.SUCCEEDED, created.outcome, created.details.toString())
        val validated = jwt.execute(
            jwtRequest(
                OperationDirection.REVERSE,
                mapOf("mode" to choice("SIGNED"), JwtProvider.DETECT_FROM_HEADER to ParameterValue.Bool(true)),
                key,
                created.output
            )
        )
        assertEquals(Outcome.SUCCEEDED, validated.outcome, validated.details.toString())
        assertEquals("ENCRYPTED", validated.details["mode"])
    }

    @Test
    fun detectedUnsecuredTokenIsNeverTreatedAsVerified() {
        val token = PlainJWT(PlainHeader(), JWTClaimsSet.Builder().subject("user-1").build()).serialize()
        val result = jwt.execute(
            jwtRequest(
                OperationDirection.REVERSE,
                mapOf("mode" to choice("SIGNED"), JwtProvider.DETECT_FROM_HEADER to ParameterValue.Bool(true)),
                hmacKey(),
                token.toByteArray(StandardCharsets.UTF_8)
            )
        )
        assertEquals(Outcome.INTEGRITY_FAILURE, result.outcome)
        assertEquals("UNSECURED", result.details["mode"])
        assertTrue(result.details.getValue("check.signature").startsWith("Failed"))
    }

    @Test
    fun detectFromHeaderParametersApplyOnlyToTheReverseDirection() {
        val jwtDefinition = jwt.algorithms().single().parameterSchema.definition(JwtProvider.DETECT_FROM_HEADER)
        val jweDefinition = jwe.algorithms().single().parameterSchema.definition(JweProvider.DETECT_FROM_HEADER)
        listOf(jwtDefinition, jweDefinition).forEach { definition ->
            assertEquals(ParameterKind.BOOLEAN, definition?.kind)
            assertEquals(OperationDirection.REVERSE, definition?.direction)
            assertEquals(ParameterValue.Bool(false), definition?.defaultValue)
        }
    }

    @Test
    fun nestedJwtContentTypeIsOptionalAndExplicitModeStillValidates() {
        val key = rsaKey()
        val values = mapOf(
            "mode" to choice("NESTED"), "signAlgorithm" to choice("RS256"),
            "alg" to choice("RSA-OAEP-256"), "enc" to choice("A256GCM"), "sub" to text("user-1")
        )
        val withoutType = jwt.execute(jwtRequest(OperationDirection.FORWARD, values, key, ByteArray(0)))
        assertEquals(Outcome.SUCCEEDED, withoutType.outcome, withoutType.details.toString())
        assertNull(JWEObject.parse(String(withoutType.output, StandardCharsets.UTF_8)).header.contentType)
        assertTrue(withoutType.warnings.any { it.contains("cty=JWT") })
        val validated = jwt.execute(jwtRequest(OperationDirection.REVERSE, values, key, withoutType.output))
        assertEquals(Outcome.SUCCEEDED, validated.outcome, validated.details.toString())

        val withType = jwt.execute(
            jwtRequest(
                OperationDirection.FORWARD,
                values + (JwtProvider.INCLUDE_NESTED_CONTENT_TYPE to ParameterValue.Bool(true)),
                key,
                ByteArray(0)
            )
        )
        assertEquals(Outcome.SUCCEEDED, withType.outcome, withType.details.toString())
        assertEquals("JWT", JWEObject.parse(String(withType.output, StandardCharsets.UTF_8)).header.contentType)
        assertTrue(withType.warnings.none { it.contains("cty=JWT") })
        val detected = jwt.execute(
            jwtRequest(
                OperationDirection.REVERSE,
                values + (JwtProvider.DETECT_FROM_HEADER to ParameterValue.Bool(true)),
                key,
                withType.output
            )
        )
        assertEquals(Outcome.SUCCEEDED, detected.outcome, detected.details.toString())

        val definition = jwt.algorithms().single().parameterSchema.definition(JwtProvider.INCLUDE_NESTED_CONTENT_TYPE)
        assertEquals(ParameterKind.BOOLEAN, definition?.kind)
        assertEquals(ParameterValue.Bool(false), definition?.defaultValue)
        assertEquals(OperationDirection.FORWARD, definition?.direction)
    }

    @Test
    fun jweDecryptionCanReadAlgAndEncFromTheHeader() {
        val key = symmetricKey()
        val encrypted = jwe.execute(
            jweRequest(OperationDirection.FORWARD, mapOf("alg" to choice("A128KW"), "enc" to choice("A128GCM")), key, PAYLOAD)
        )
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome, encrypted.details.toString())
        val defaults = mapOf("alg" to choice("RSA-OAEP-256"), "enc" to choice("A256GCM"))
        val pinned = jwe.execute(jweRequest(OperationDirection.REVERSE, defaults, key, encrypted.output))
        assertEquals(Outcome.FAILED, pinned.outcome)
        assertEquals("A128KW", pinned.details["headerAlg"])
        val detected = jwe.execute(
            jweRequest(OperationDirection.REVERSE, defaults + (JweProvider.DETECT_FROM_HEADER to ParameterValue.Bool(true)), key, encrypted.output)
        )
        assertEquals(Outcome.SUCCEEDED, detected.outcome, detected.details.toString())
        assertEquals(String(PAYLOAD, StandardCharsets.UTF_8), String(detected.output, StandardCharsets.UTF_8))
        assertEquals("A128KW", detected.details["alg"])
        assertEquals("A128GCM", detected.details["enc"])
    }

    @Test
    fun headerAlgorithmsReadsCompactAndJsonSerializations() {
        val service = JweService()
        val key = symmetricKey()
        JweSerialization.entries.forEach { serialization ->
            val token = service.encrypt(
                key,
                JweEncryptRequest("A128KW", "A128CBC-HS256", serialization, JweHeaderOptions(), 16, 1000, PAYLOAD)
            )
            assertEquals("A128KW" to "A128CBC-HS256", service.headerAlgorithms(token), serialization.name)
        }
    }

    private fun signedToken(algorithm: String, key: KeyMaterial): ByteArray {
        val created = jwt.execute(
            jwtRequest(
                OperationDirection.FORWARD,
                mapOf("mode" to choice("SIGNED"), "signAlgorithm" to choice(algorithm), "sub" to text("user-1")),
                key,
                ByteArray(0)
            )
        )
        assertEquals(Outcome.SUCCEEDED, created.outcome, created.details.toString())
        return created.output
    }

    private fun jwtRequest(
        direction: OperationDirection,
        values: Map<String, ParameterValue>,
        key: KeyMaterial?,
        input: ByteArray
    ): OperationRequest = OperationRequest(JwtProvider.JWT, direction, ParameterValues(values), key, input)

    private fun jweRequest(
        direction: OperationDirection,
        values: Map<String, ParameterValue>,
        key: KeyMaterial,
        input: ByteArray
    ): OperationRequest = OperationRequest(JweProvider.JWE, direction, ParameterValues(values), key, input)

    private fun choice(value: String): ParameterValue = ParameterValue.Choice(value)

    private fun text(value: String): ParameterValue = ParameterValue.Text(value)

    private fun rsaKey(): KeyMaterial = generator.generate(RsaKeySpec(2048)).keyMaterial

    private fun ecKey(): KeyMaterial = generator.generate(EcKeySpec("P-256")).keyMaterial

    private fun hmacKey(): KeyMaterial = generator.generate(SymmetricKeySpec(SymmetricAlgorithm.HMAC, 256)).keyMaterial

    private fun symmetricKey(): KeyMaterial = generator.generate(SymmetricKeySpec(SymmetricAlgorithm.AES, 128)).keyMaterial

    private companion object {
        val PAYLOAD: ByteArray = "{\"hello\":\"world\"}".toByteArray(StandardCharsets.UTF_8)
    }
}
