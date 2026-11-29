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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class JwtRoundTripTest {

    private val provider = JwtProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("roundTripCases")
    fun createThenValidatePassesEveryClaimCheck(case: JwtRoundTripCase) {
        val created = provider.execute(createRequest(case))
        assertEquals(Outcome.SUCCEEDED, created.outcome, case.label)
        assertTrue(created.output.isNotEmpty(), case.label)

        val validated = provider.execute(validateRequest(case, created.output))
        assertEquals(Outcome.SUCCEEDED, validated.outcome, case.label)
        checkKeys.forEach { key ->
            val detail = validated.details[key]
            assertTrue(detail != null && detail.startsWith("Passed"), "${case.label} $key")
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("expiredCases")
    fun validateFailsExpiryCheckForExpiredToken(case: JwtRoundTripCase) {
        val created = provider.execute(createRequest(case))
        assertEquals(Outcome.SUCCEEDED, created.outcome, case.label)

        val validated = provider.execute(validateRequest(case, created.output))
        assertEquals(Outcome.FAILED, validated.outcome, case.label)
        val expiry = validated.details["check.expiry"]
        assertTrue(expiry != null && expiry.startsWith("Failed"), case.label)
    }

    private fun createRequest(case: JwtRoundTripCase): OperationRequest = OperationRequest(
        algorithmId = JwtProvider.JWT,
        direction = OperationDirection.FORWARD,
        parameters = ParameterValues(createValues(case)),
        keyMaterial = case.keyMaterial,
        input = ByteArray(0)
    )

    private fun validateRequest(case: JwtRoundTripCase, token: ByteArray): OperationRequest = OperationRequest(
        algorithmId = JwtProvider.JWT,
        direction = OperationDirection.REVERSE,
        parameters = ParameterValues(validateValues(case)),
        keyMaterial = case.keyMaterial,
        input = token
    )

    private fun createValues(case: JwtRoundTripCase): Map<String, ParameterValue> = buildMap {
        put("mode", ParameterValue.Choice(case.mode))
        putAlgorithms(case)
        put("iss", ParameterValue.Text(ISSUER))
        put("sub", ParameterValue.Text(SUBJECT))
        put("aud", ParameterValue.Text(AUDIENCE))
        put("jti", ParameterValue.Text(JWT_ID))
        put("expMode", ParameterValue.Choice(OFFSET))
        put("expValue", ParameterValue.Integer(case.expOffsetSeconds))
        put("nbfMode", ParameterValue.Choice(OFFSET))
        put("nbfValue", ParameterValue.Integer(-NEAR_PAST_SECONDS))
        put("iatMode", ParameterValue.Choice(OFFSET))
        put("iatValue", ParameterValue.Integer(-ISSUED_AGO_SECONDS))
    }

    private fun validateValues(case: JwtRoundTripCase): Map<String, ParameterValue> = buildMap {
        put("mode", ParameterValue.Choice(case.mode))
        putAlgorithms(case)
        put("expectedIssuer", ParameterValue.Text(ISSUER))
        put("expectedAudience", ParameterValue.Text(AUDIENCE))
        put("clockSkew", ParameterValue.Integer(CLOCK_SKEW_SECONDS))
    }

    private fun MutableMap<String, ParameterValue>.putAlgorithms(case: JwtRoundTripCase) {
        case.signAlgorithm?.let { put("signAlgorithm", ParameterValue.Choice(it)) }
        case.keyManagement?.let { put("alg", ParameterValue.Choice(it)) }
        case.contentEncryption?.let { put("enc", ParameterValue.Choice(it)) }
    }

    data class JwtRoundTripCase(
        val label: String,
        val mode: String,
        val signAlgorithm: String?,
        val keyManagement: String?,
        val contentEncryption: String?,
        val keyMaterial: KeyMaterial,
        val expOffsetSeconds: Long
    ) {
        override fun toString(): String = label
    }

    companion object {

        private const val ISSUER = "https://issuer.example"
        private const val SUBJECT = "user-123"
        private const val AUDIENCE = "audience-one"
        private const val JWT_ID = "token-xyz"
        private const val OFFSET = "OFFSET"
        private const val VALID_EXP_SECONDS = 3600L
        private const val EXPIRED_EXP_SECONDS = -3600L
        private const val NEAR_PAST_SECONDS = 60L
        private const val ISSUED_AGO_SECONDS = 10L
        private const val CLOCK_SKEW_SECONDS = 30L

        private val checkKeys = listOf(
            "check.signature",
            "check.expiry",
            "check.notBefore",
            "check.issuer",
            "check.audience"
        )

        private val generator = KeyGenerator()

        private fun keyFrom(spec: KeyGenerationSpec): KeyMaterial = generator.generate(spec).keyMaterial

        private fun signedCase(algorithm: String, spec: KeyGenerationSpec): JwtRoundTripCase = JwtRoundTripCase(
            label = "SIGNED $algorithm",
            mode = "SIGNED",
            signAlgorithm = algorithm,
            keyManagement = null,
            contentEncryption = null,
            keyMaterial = keyFrom(spec),
            expOffsetSeconds = VALID_EXP_SECONDS
        )

        private fun encryptedCase(alg: String, enc: String, spec: KeyGenerationSpec): JwtRoundTripCase =
            JwtRoundTripCase(
                label = "ENCRYPTED $alg+$enc",
                mode = "ENCRYPTED",
                signAlgorithm = null,
                keyManagement = alg,
                contentEncryption = enc,
                keyMaterial = keyFrom(spec),
                expOffsetSeconds = VALID_EXP_SECONDS
            )

        @JvmStatic
        fun roundTripCases(): List<JwtRoundTripCase> = listOf(
            signedCase("RS256", RsaKeySpec(2048)),
            signedCase("ES256", EcKeySpec("P-256")),
            signedCase("HS256", SymmetricKeySpec(SymmetricAlgorithm.HMAC, 256)),
            encryptedCase("RSA-OAEP-256", "A256GCM", RsaKeySpec(2048)),
            encryptedCase("dir", "A256GCM", SymmetricKeySpec(SymmetricAlgorithm.AES, 256)),
            encryptedCase("ECDH-ES", "A256GCM", EcKeySpec("P-256"))
        )

        @JvmStatic
        fun expiredCases(): List<JwtRoundTripCase> = listOf(
            signedCase("RS256", RsaKeySpec(2048)).copy(label = "SIGNED RS256 expired", expOffsetSeconds = EXPIRED_EXP_SECONDS),
            signedCase("HS256", SymmetricKeySpec(SymmetricAlgorithm.HMAC, 256))
                .copy(label = "SIGNED HS256 expired", expOffsetSeconds = EXPIRED_EXP_SECONDS)
        )
    }
}
