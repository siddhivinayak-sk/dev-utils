package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.key.EcKeySpec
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
import kotlin.test.assertContentEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JoseProviderBranchTest {

    private val jwkProvider = JwkProvider()
    private val jwsProvider = JwsProvider()
    private val jweProvider = JweProvider()
    private val jwtProvider = JwtProvider()

    @Test
    fun jwkConvertExportsAcrossKeyTypesAndFormats() {
        val cases = listOf(
            Triple("rsa-jwk", rsaKey, "JWK"),
            Triple("rsa-pem", rsaKey, "PEM"),
            Triple("rsa-der", rsaKey, "DER"),
            Triple("ec-jwk-set", ecKey, "JWK_SET"),
            Triple("oct-jwk", hmacKey, "JWK")
        )
        for ((label, key, target) in cases) {
            val parameters = ParameterValues(
                mapOf("targetFormat" to ParameterValue.Choice(target))
            )
            val result = jwkProvider.execute(convertRequest(key, parameters))
            assertEquals(Outcome.SUCCEEDED, result.outcome, label)
            assertTrue(result.output.isNotEmpty(), label)
            assertEquals(target, result.details["format"], label)
        }
    }

    @Test
    fun jwkConvertPublicOnlyEmitsPublicKey() {
        val parameters = ParameterValues(
            mapOf(
                "targetFormat" to ParameterValue.Choice("PEM"),
                "publicOnly" to ParameterValue.Bool(true)
            )
        )
        val result = jwkProvider.execute(convertRequest(rsaKey, parameters))
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        val text = String(result.output, StandardCharsets.UTF_8)
        assertTrue(text.contains("PUBLIC KEY"), text)
    }

    @Test
    fun jwkThumbprintThroughProviderReturnsThumbprint() {
        val parameters = ParameterValues(
            mapOf("hash" to ParameterValue.Choice("SHA-256"))
        )
        val request = OperationRequest(
            algorithmId = JwkProvider.THUMBPRINT,
            direction = OperationDirection.FORWARD,
            parameters = parameters,
            keyMaterial = rsaKey,
            input = ByteArray(0)
        )
        val result = jwkProvider.execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertEquals("SHA-256", result.details["hash"])
        assertNotNull(result.details["thumbprint"])
    }

    @Test
    fun jwkSetListThroughProviderSummarisesKeys() {
        val jwkSet = JwkConverter().export(rsaKey, com.sk.cryptoutils.crypto.spi.KeyFormat.JWK_SET)
        val request = OperationRequest(
            algorithmId = JwkProvider.LIST,
            direction = OperationDirection.FORWARD,
            parameters = ParameterValues.EMPTY,
            keyMaterial = null,
            input = jwkSet.bytes
        )
        val result = jwkProvider.execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertTrue(String(result.output, StandardCharsets.UTF_8).contains("kty=RSA"))
        assertNotNull(result.details["key.0"])
    }

    @Test
    fun opensshFingerprintThroughProviderReturnsSha256() {
        val blob = ByteArray(51) { (it + 1).toByte() }
        val openssh = "ssh-ed25519 " + Base64.getEncoder().encodeToString(blob) + " user@host"
        val request = OperationRequest(
            algorithmId = JwkProvider.OPENSSH,
            direction = OperationDirection.FORWARD,
            parameters = ParameterValues.EMPTY,
            keyMaterial = null,
            input = openssh.toByteArray(StandardCharsets.UTF_8)
        )
        val result = jwkProvider.execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertTrue(result.details["fingerprint"]!!.startsWith("SHA256:"))
    }

    @Test
    fun jwkValidateReportsErrorsForEachOperation() {
        val missingKey = jwkProvider.execute(
            OperationRequest(JwkProvider.CONVERT, OperationDirection.FORWARD, ParameterValues.EMPTY, null, ByteArray(0))
        )
        assertEquals(Outcome.FAILED, missingKey.outcome)
        assertNotNull(missingKey.details["keyMaterial"])

        val badTarget = jwkProvider.execute(
            convertRequest(rsaKey, ParameterValues(mapOf("targetFormat" to ParameterValue.Choice("WRONG"))))
        )
        assertEquals(Outcome.FAILED, badTarget.outcome)
        assertNotNull(badTarget.details["targetFormat"])

        val emptyInput = jwkProvider.execute(
            OperationRequest(JwkProvider.LIST, OperationDirection.FORWARD, ParameterValues.EMPTY, null, ByteArray(0))
        )
        assertEquals(Outcome.FAILED, emptyInput.outcome)
        assertNotNull(emptyInput.details["input"])

        val unknown = jwkProvider.execute(
            OperationRequest("mystery", OperationDirection.FORWARD, ParameterValues.EMPTY, rsaKey, ByteArray(0))
        )
        assertEquals(Outcome.FAILED, unknown.outcome)
        assertNotNull(unknown.details["algorithmId"])
    }

    @Test
    fun jwsHeaderParametersSurviveRoundTrip() {
        val parameters = ParameterValues(
            mapOf(
                "kid" to ParameterValue.Text("key-7"),
                "typ" to ParameterValue.Text("JOSE"),
                "cty" to ParameterValue.Text("example")
            )
        )
        val signed = jwsProvider.execute(signRequest("HS256", hmacKey, PAYLOAD, parameters))
        assertEquals(Outcome.SUCCEEDED, signed.outcome)
        val verified = jwsProvider.execute(verifyRequest("HS256", hmacKey, signed.output))
        assertEquals(Outcome.SUCCEEDED, verified.outcome)
        assertTrue(verified.details["header"]!!.contains("key-7"))
    }

    @Test
    fun jwsDetachedPayloadVerifiesWithProvidedPayload() {
        val parameters = ParameterValues(mapOf("detached" to ParameterValue.Bool(true)))
        val signed = jwsProvider.execute(signRequest("HS256", hmacKey, PAYLOAD, parameters))
        assertEquals(Outcome.SUCCEEDED, signed.outcome)
        assertEquals("true", signed.details["detached"])

        val verify = OperationRequest(
            algorithmId = "HS256",
            direction = OperationDirection.REVERSE,
            parameters = ParameterValues.EMPTY,
            keyMaterial = hmacKey,
            input = signed.output,
            additionalData = PAYLOAD
        )
        val verified = jwsProvider.execute(verify)
        assertEquals(Outcome.SUCCEEDED, verified.outcome)
        assertContentEquals(PAYLOAD, verified.output)
    }

    @Test
    fun jwsUnencodedPayloadSignsSuccessfully() {
        val parameters = ParameterValues(mapOf("b64" to ParameterValue.Bool(false)))
        val signed = jwsProvider.execute(signRequest("HS256", hmacKey, PAYLOAD, parameters))
        assertEquals(Outcome.SUCCEEDED, signed.outcome)
        assertEquals("false", signed.details["b64"])
    }

    @Test
    fun jwsAlgorithmMismatchReportsIntegrityFailure() {
        val signed = jwsProvider.execute(signRequest("HS256", hmacKey512, PAYLOAD, ParameterValues.EMPTY))
        val verified = jwsProvider.execute(verifyRequest("HS384", hmacKey512, signed.output))
        assertEquals(Outcome.INTEGRITY_FAILURE, verified.outcome)
        assertEquals("HS256", verified.details["headerAlgorithm"])
        assertEquals("HS384", verified.details["expectedAlgorithm"])
    }

    @Test
    fun jwsTamperedTokenFailsIntegrity() {
        val signed = jwsProvider.execute(signRequest("HS256", hmacKey, PAYLOAD, ParameterValues.EMPTY))
        val tampered = mutateSegment(String(signed.output, StandardCharsets.UTF_8), 2)
        val verified = jwsProvider.execute(verifyRequest("HS256", hmacKey, tampered.toByteArray(StandardCharsets.UTF_8)))
        assertEquals(Outcome.INTEGRITY_FAILURE, verified.outcome)
    }

    @Test
    fun jwsJsonFlattenedMismatchReportsIntegrityFailure() {
        val parameters = ParameterValues(
            mapOf("serialization" to ParameterValue.Choice(JwsSerialization.JSON_FLATTENED.name))
        )
        val signed = jwsProvider.execute(signRequest("HS256", hmacKey512, PAYLOAD, parameters))
        val verified = jwsProvider.execute(verifyRequest("HS512", hmacKey512, signed.output))
        assertEquals(Outcome.INTEGRITY_FAILURE, verified.outcome)
    }

    @Test
    fun jwsValidateReportsErrors() {
        val unknown = jwsProvider.execute(signRequest("ZZ999", hmacKey, PAYLOAD, ParameterValues.EMPTY))
        assertEquals(Outcome.FAILED, unknown.outcome)
        assertNotNull(unknown.details["algorithmId"])

        val missingKey = jwsProvider.execute(
            OperationRequest("RS256", OperationDirection.FORWARD, ParameterValues.EMPTY, null, PAYLOAD)
        )
        assertEquals(Outcome.FAILED, missingKey.outcome)
        assertNotNull(missingKey.details["keyMaterial"])

        val wrongKeyKind = jwsProvider.execute(signRequest("HS256", rsaKey, PAYLOAD, ParameterValues.EMPTY))
        assertEquals(Outcome.FAILED, wrongKeyKind.outcome)
        assertNotNull(wrongKeyKind.details["keyMaterial"])

        val detachedJson = ParameterValues(
            mapOf(
                "detached" to ParameterValue.Bool(true),
                "serialization" to ParameterValue.Choice(JwsSerialization.JSON_GENERAL.name)
            )
        )
        val detachedError = jwsProvider.execute(signRequest("HS256", hmacKey, PAYLOAD, detachedJson))
        assertEquals(Outcome.FAILED, detachedError.outcome)
        assertNotNull(detachedError.details["detached"])
    }

    @Test
    fun jweAlgorithmCombinationsRoundTrip() {
        val cases = listOf(
            Triple("RSA-OAEP-256", "A256GCM", rsaKey),
            Triple("A256KW", "A256GCM", aesKey),
            Triple("A256GCMKW", "A256GCM", aesKey)
        )
        for ((alg, enc, key) in cases) {
            val encrypted = jweProvider.execute(encryptRequest(alg, enc, key, PAYLOAD, ParameterValues.EMPTY))
            assertEquals(Outcome.SUCCEEDED, encrypted.outcome, alg)
            val decrypted = jweProvider.execute(decryptRequest(alg, enc, key, encrypted.output))
            assertEquals(Outcome.SUCCEEDED, decrypted.outcome, alg)
            assertContentEquals(PAYLOAD, decrypted.output, alg)
        }
    }

    @Test
    fun jweJsonSerializationRoundTrip() {
        val parameters = ParameterValues(
            mapOf("serialization" to ParameterValue.Choice(JweSerialization.JSON_GENERAL.name))
        )
        val encrypted = jweProvider.execute(encryptRequest("A256KW", "A128CBC-HS256", aesKey, PAYLOAD, parameters))
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome)
        assertTrue(String(encrypted.output, StandardCharsets.UTF_8).trim().startsWith("{"))
        val decrypted = jweProvider.execute(decryptRequest("A256KW", "A128CBC-HS256", aesKey, encrypted.output))
        assertEquals(Outcome.SUCCEEDED, decrypted.outcome)
        assertContentEquals(PAYLOAD, decrypted.output)
    }

    @Test
    fun jweHeaderOptionsRoundTrip() {
        val parameters = ParameterValues(
            mapOf(
                "zip" to ParameterValue.Choice("DEF"),
                "typ" to ParameterValue.Text("JWE"),
                "cty" to ParameterValue.Text("payload"),
                "kid" to ParameterValue.Text("enc-key")
            )
        )
        val encrypted = jweProvider.execute(encryptRequest("dir", "A256GCM", aesKey, PAYLOAD, parameters))
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome)
        val decrypted = jweProvider.execute(decryptRequest("dir", "A256GCM", aesKey, encrypted.output))
        assertEquals(Outcome.SUCCEEDED, decrypted.outcome)
        assertContentEquals(PAYLOAD, decrypted.output)
    }

    @Test
    fun jweAlgorithmMismatchFails() {
        val encrypted = jweProvider.execute(encryptRequest("RSA-OAEP-256", "A256GCM", rsaKey, PAYLOAD, ParameterValues.EMPTY))
        val decrypted = jweProvider.execute(decryptRequest("A128KW", "A256GCM", aesKey, encrypted.output))
        assertEquals(Outcome.FAILED, decrypted.outcome)
        assertEquals("RSA-OAEP-256", decrypted.details["headerAlg"])
    }

    @Test
    fun jweTamperedTokenFailsIntegrity() {
        val encrypted = jweProvider.execute(encryptRequest("dir", "A256GCM", aesKey, PAYLOAD, ParameterValues.EMPTY))
        val tampered = mutateSegment(String(encrypted.output, StandardCharsets.UTF_8), 3)
        val decrypted = jweProvider.execute(decryptRequest("dir", "A256GCM", aesKey, tampered.toByteArray(StandardCharsets.UTF_8)))
        assertEquals(Outcome.INTEGRITY_FAILURE, decrypted.outcome)
    }

    @Test
    fun jweInvalidInputFails() {
        val decrypted = jweProvider.execute(
            decryptRequest("RSA-OAEP-256", "A256GCM", rsaKey, "not-a-jwe".toByteArray(StandardCharsets.UTF_8))
        )
        assertEquals(Outcome.FAILED, decrypted.outcome)
        assertNotNull(decrypted.details["error"])
    }

    @Test
    fun jweValidateReportsErrors() {
        val missingKey = jweProvider.execute(
            OperationRequest(
                JweProvider.JWE,
                OperationDirection.FORWARD,
                ParameterValues(
                    mapOf("alg" to ParameterValue.Choice("RSA-OAEP-256"), "enc" to ParameterValue.Choice("A256GCM"))
                ),
                null,
                PAYLOAD
            )
        )
        assertEquals(Outcome.FAILED, missingKey.outcome)
        assertNotNull(missingKey.details["keyMaterial"])

        val missingAlg = jweProvider.execute(
            OperationRequest(JweProvider.JWE, OperationDirection.FORWARD, ParameterValues.EMPTY, rsaKey, PAYLOAD)
        )
        assertEquals(Outcome.FAILED, missingAlg.outcome)
        assertNotNull(missingAlg.details["alg"])
        assertNotNull(missingAlg.details["enc"])

        val badHeaders = ParameterValues(
            mapOf(
                "alg" to ParameterValue.Choice("RSA-OAEP-256"),
                "enc" to ParameterValue.Choice("A256GCM"),
                "headers" to ParameterValue.Text("not json")
            )
        )
        val headerError = jweProvider.execute(
            OperationRequest(JweProvider.JWE, OperationDirection.FORWARD, badHeaders, rsaKey, PAYLOAD)
        )
        assertEquals(Outcome.FAILED, headerError.outcome)
        assertNotNull(headerError.details["headers"])
    }

    @Test
    fun jwtNestedTokenRoundTrip() {
        val create = jwtProvider.execute(jwtCreate(nestedValues(VALID_EXP)))
        assertEquals(Outcome.SUCCEEDED, create.outcome)
        val validate = jwtProvider.execute(jwtValidate(nestedValues(VALID_EXP), create.output))
        assertEquals(Outcome.SUCCEEDED, validate.outcome)
        assertEquals("true", validate.details["valid"])
    }

    @Test
    fun jwtUnsecuredTokenRoundTrip() {
        val values = mapOf<String, ParameterValue>("mode" to ParameterValue.Choice("UNSECURED"))
        val create = jwtProvider.execute(
            OperationRequest(JwtProvider.JWT, OperationDirection.FORWARD, ParameterValues(values), null, ByteArray(0))
        )
        assertEquals(Outcome.SUCCEEDED, create.outcome)
        assertEquals("none", create.details["algorithm"])
        val validate = jwtProvider.execute(
            OperationRequest(JwtProvider.JWT, OperationDirection.REVERSE, ParameterValues(values), null, create.output)
        )
        assertEquals(Outcome.SUCCEEDED, validate.outcome)
    }

    @Test
    fun jwtIssuerCheckFails() {
        val createValues = signedValues(VALID_EXP) + ("iss" to ParameterValue.Text("https://issuer.a"))
        val create = jwtProvider.execute(jwtCreate(createValues))
        val validateValues = signedValues(VALID_EXP) + ("expectedIssuer" to ParameterValue.Text("https://issuer.b"))
        val validate = jwtProvider.execute(jwtValidate(validateValues, create.output))
        assertEquals(Outcome.FAILED, validate.outcome)
        assertTrue(validate.details["check.issuer"]!!.startsWith("Failed"))
    }

    @Test
    fun jwtAudienceCheckFails() {
        val createValues = signedValues(VALID_EXP) + ("aud" to ParameterValue.Text("aud-one"))
        val create = jwtProvider.execute(jwtCreate(createValues))
        val validateValues = signedValues(VALID_EXP) + ("expectedAudience" to ParameterValue.Text("aud-two"))
        val validate = jwtProvider.execute(jwtValidate(validateValues, create.output))
        assertEquals(Outcome.FAILED, validate.outcome)
        assertTrue(validate.details["check.audience"]!!.startsWith("Failed"))
    }

    @Test
    fun jwtNotBeforeCheckFails() {
        val values = signedValues(VALID_EXP) + mapOf(
            "nbfMode" to ParameterValue.Choice("OFFSET"),
            "nbfValue" to ParameterValue.Integer(3600)
        )
        val create = jwtProvider.execute(jwtCreate(values))
        val validate = jwtProvider.execute(jwtValidate(values, create.output))
        assertEquals(Outcome.FAILED, validate.outcome)
        assertTrue(validate.details["check.notBefore"]!!.startsWith("Failed"))
    }

    @Test
    fun jwtClockSkewAllowsRecentlyExpiredToken() {
        val create = jwtProvider.execute(jwtCreate(signedValues(-10)))
        val validateValues = signedValues(-10) + ("clockSkew" to ParameterValue.Integer(120))
        val validate = jwtProvider.execute(jwtValidate(validateValues, create.output))
        assertEquals(Outcome.SUCCEEDED, validate.outcome)
        assertTrue(validate.details["check.expiry"]!!.startsWith("Passed"))
    }

    @Test
    fun jwtValidateReportsErrors() {
        val badMode = jwtProvider.execute(jwtCreate(mapOf("mode" to ParameterValue.Choice("WRONG"))))
        assertEquals(Outcome.FAILED, badMode.outcome)
        assertNotNull(badMode.details["mode"])

        val missingSignAlg = jwtProvider.execute(
            jwtCreate(mapOf("mode" to ParameterValue.Choice("SIGNED")))
        )
        assertEquals(Outcome.FAILED, missingSignAlg.outcome)
        assertNotNull(missingSignAlg.details["signAlgorithm"])

        val badSkew = signedValues(VALID_EXP) + ("clockSkew" to ParameterValue.Integer(-5))
        val skewError = jwtProvider.execute(jwtValidate(badSkew, PAYLOAD))
        assertEquals(Outcome.FAILED, skewError.outcome)
        assertNotNull(skewError.details["clockSkew"])

        val badClaims = signedValues(VALID_EXP) + ("claims" to ParameterValue.Text("not json"))
        val claimsError = jwtProvider.execute(jwtCreate(badClaims))
        assertEquals(Outcome.FAILED, claimsError.outcome)
        assertNotNull(claimsError.details["claims"])

        val emptyInput = jwtProvider.execute(jwtValidate(signedValues(VALID_EXP), ByteArray(0)))
        assertEquals(Outcome.FAILED, emptyInput.outcome)
        assertNotNull(emptyInput.details["input"])
    }

    @Test
    fun providerAlgorithmsExposeSchemas() {
        assertTrue(jwkProvider.algorithms().isNotEmpty())
        assertTrue(jwsProvider.algorithms().isNotEmpty())
        assertTrue(jweProvider.algorithms().isNotEmpty())
        assertTrue(jwtProvider.algorithms().isNotEmpty())
        assertTrue(JoseDecoderProvider().algorithms().isNotEmpty())
        assertFalse(jwkProvider.streamingSupported(JwkProvider.CONVERT))
        assertFalse(jwsProvider.streamingSupported("HS256"))
        assertFalse(jweProvider.streamingSupported(JweProvider.JWE))
        assertFalse(jwtProvider.streamingSupported(JwtProvider.JWT))
    }

    @Test
    fun jwkConvertAppliesJwkParameters() {
        val parameters = ParameterValues(
            mapOf(
                "targetFormat" to ParameterValue.Choice("JWK"),
                "kid" to ParameterValue.Text("param-kid"),
                "use" to ParameterValue.Text("sig"),
                "alg" to ParameterValue.Text("RS256"),
                "keyOps" to ParameterValue.Text("sign verify")
            )
        )
        val result = jwkProvider.execute(convertRequest(rsaKey, parameters))
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertTrue(String(result.output, StandardCharsets.UTF_8).contains("param-kid"))
    }

    @Test
    fun jwkConverterHelpersCoverKeyTypes() {
        val converter = JwkConverter()
        val jwk = converter.toJwk(rsaKey)
        assertNotNull(converter.toJwkSet(rsaKey))
        assertEquals(jwk.keyType, converter.parseJwk(jwk.toJSONString()).keyType)
        assertNotNull(converter.fromJwk(jwk))
        assertEquals("RSA", converter.summarize(jwk).keyType)
        assertNotNull(converter.publicOnlyJwk(jwk))
    }

    @Test
    fun jweCustomHeadersFlattenedRoundTrip() {
        val parameters = ParameterValues(
            mapOf(
                "headers" to ParameterValue.Text("{\"custom\":\"value\"}"),
                "serialization" to ParameterValue.Choice(JweSerialization.JSON_FLATTENED.name)
            )
        )
        val encrypted = jweProvider.execute(encryptRequest("dir", "A256GCM", aesKey, PAYLOAD, parameters))
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome)
        val decrypted = jweProvider.execute(decryptRequest("dir", "A256GCM", aesKey, encrypted.output))
        assertEquals(Outcome.SUCCEEDED, decrypted.outcome)
        assertContentEquals(PAYLOAD, decrypted.output)
    }

    @Test
    fun jwtEncryptedTokenRoundTrip() {
        val values = mapOf<String, ParameterValue>(
            "mode" to ParameterValue.Choice("ENCRYPTED"),
            "alg" to ParameterValue.Choice("RSA-OAEP-256"),
            "enc" to ParameterValue.Choice("A256GCM"),
            "expMode" to ParameterValue.Choice("OFFSET"),
            "expValue" to ParameterValue.Integer(VALID_EXP)
        )
        val create = jwtProvider.execute(jwtCreate(values))
        assertEquals(Outcome.SUCCEEDED, create.outcome)
        assertTrue(create.details["algorithm"]!!.contains("/"))
        val validate = jwtProvider.execute(jwtValidate(values, create.output))
        assertEquals(Outcome.SUCCEEDED, validate.outcome)
    }

    @Test
    fun jwtCreatesRichClaimSet() {
        val values = mapOf<String, ParameterValue>(
            "mode" to ParameterValue.Choice("SIGNED"),
            "signAlgorithm" to ParameterValue.Choice("RS256"),
            "iss" to ParameterValue.Text("https://issuer.example"),
            "sub" to ParameterValue.Text("subject-1"),
            "aud" to ParameterValue.Text("aud-a, aud-b"),
            "jti" to ParameterValue.Text("token-1"),
            "kid" to ParameterValue.Text("signing-key"),
            "expMode" to ParameterValue.Choice("ABSOLUTE"),
            "expValue" to ParameterValue.Integer(ABSOLUTE_EXP),
            "nbfMode" to ParameterValue.Choice("OFFSET"),
            "nbfValue" to ParameterValue.Integer(-60),
            "iatMode" to ParameterValue.Choice("OFFSET"),
            "iatValue" to ParameterValue.Integer(-10),
            "claims" to ParameterValue.Text("{\"role\":\"admin\"}")
        )
        val create = jwtProvider.execute(jwtCreate(values))
        assertEquals(Outcome.SUCCEEDED, create.outcome)
        assertTrue(create.output.isNotEmpty())
    }

    @Test
    fun jwtEncryptedValidationReportsMissingAlgorithms() {
        val values = mapOf<String, ParameterValue>("mode" to ParameterValue.Choice("ENCRYPTED"))
        val result = jwtProvider.execute(jwtCreate(values))
        assertEquals(Outcome.FAILED, result.outcome)
        assertNotNull(result.details["alg"])
        assertNotNull(result.details["enc"])
    }

    private fun convertRequest(key: KeyMaterial, parameters: ParameterValues): OperationRequest = OperationRequest(
        algorithmId = JwkProvider.CONVERT,
        direction = OperationDirection.FORWARD,
        parameters = parameters,
        keyMaterial = key,
        input = ByteArray(0)
    )

    private fun signRequest(
        algorithmId: String,
        key: KeyMaterial,
        payload: ByteArray,
        parameters: ParameterValues
    ): OperationRequest = OperationRequest(
        algorithmId = algorithmId,
        direction = OperationDirection.FORWARD,
        parameters = parameters,
        keyMaterial = key,
        input = payload
    )

    private fun verifyRequest(algorithmId: String, key: KeyMaterial, input: ByteArray): OperationRequest =
        OperationRequest(
            algorithmId = algorithmId,
            direction = OperationDirection.REVERSE,
            parameters = ParameterValues.EMPTY,
            keyMaterial = key,
            input = input
        )

    private fun encryptRequest(
        alg: String,
        enc: String,
        key: KeyMaterial,
        payload: ByteArray,
        extra: ParameterValues
    ): OperationRequest {
        val values = buildMap {
            put("alg", ParameterValue.Choice(alg))
            put("enc", ParameterValue.Choice(enc))
            putAll(extra.values)
        }
        return OperationRequest(JweProvider.JWE, OperationDirection.FORWARD, ParameterValues(values), key, payload)
    }

    private fun decryptRequest(alg: String, enc: String, key: KeyMaterial, input: ByteArray): OperationRequest {
        val values = mapOf(
            "alg" to ParameterValue.Choice(alg),
            "enc" to ParameterValue.Choice(enc)
        )
        return OperationRequest(JweProvider.JWE, OperationDirection.REVERSE, ParameterValues(values), key, input)
    }

    private fun jwtCreate(values: Map<String, ParameterValue>): OperationRequest = OperationRequest(
        algorithmId = JwtProvider.JWT,
        direction = OperationDirection.FORWARD,
        parameters = ParameterValues(values),
        keyMaterial = rsaKey,
        input = ByteArray(0)
    )

    private fun jwtValidate(values: Map<String, ParameterValue>, token: ByteArray): OperationRequest = OperationRequest(
        algorithmId = JwtProvider.JWT,
        direction = OperationDirection.REVERSE,
        parameters = ParameterValues(values),
        keyMaterial = rsaKey,
        input = token
    )

    private fun signedValues(expOffset: Long): Map<String, ParameterValue> = mapOf(
        "mode" to ParameterValue.Choice("SIGNED"),
        "signAlgorithm" to ParameterValue.Choice("RS256"),
        "expMode" to ParameterValue.Choice("OFFSET"),
        "expValue" to ParameterValue.Integer(expOffset)
    )

    private fun nestedValues(expOffset: Long): Map<String, ParameterValue> = mapOf(
        "mode" to ParameterValue.Choice("NESTED"),
        "signAlgorithm" to ParameterValue.Choice("RS256"),
        "alg" to ParameterValue.Choice("RSA-OAEP-256"),
        "enc" to ParameterValue.Choice("A256GCM"),
        "expMode" to ParameterValue.Choice("OFFSET"),
        "expValue" to ParameterValue.Integer(expOffset)
    )

    private fun mutateSegment(serialized: String, index: Int): String {
        val parts = serialized.split(".").toMutableList()
        val segment = parts[index]
        val first = segment.first()
        val replacement = if (first == 'A') 'B' else 'A'
        parts[index] = replacement + segment.substring(1)
        return parts.joinToString(".")
    }

    companion object {
        private const val VALID_EXP = 3600L
        private const val ABSOLUTE_EXP = 4102444800L

        private val PAYLOAD = "jose provider branch payload".toByteArray(StandardCharsets.UTF_8)

        private val generator = KeyGenerator()

        private fun keyFrom(spec: KeyGenerationSpec): KeyMaterial = generator.generate(spec).keyMaterial

        private val rsaKey = keyFrom(RsaKeySpec(2048))
        private val ecKey = keyFrom(EcKeySpec("P-256"))
        private val hmacKey = keyFrom(SymmetricKeySpec(SymmetricAlgorithm.HMAC, 256))
        private val hmacKey512 = keyFrom(SymmetricKeySpec(SymmetricAlgorithm.HMAC, 512))
        private val aesKey = keyFrom(SymmetricKeySpec(SymmetricAlgorithm.AES, 256))
    }
}
