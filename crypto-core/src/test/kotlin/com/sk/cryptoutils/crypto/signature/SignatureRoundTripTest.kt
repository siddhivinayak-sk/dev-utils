package com.sk.cryptoutils.crypto.signature

import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.EdwardsAlgorithm
import com.sk.cryptoutils.crypto.key.EdwardsKeySpec
import com.sk.cryptoutils.crypto.key.KeyGenerationSpec
import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.PostQuantumFamily
import com.sk.cryptoutils.crypto.key.PostQuantumKeySpec
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class SignatureRoundTripTest {

    private val provider = SignatureOperationProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("roundTripCases")
    fun signThenVerifySucceeds(case: RoundTripCase) {
        val signRequest = OperationRequest(
            algorithmId = case.algorithmId,
            direction = OperationDirection.FORWARD,
            parameters = ParameterValues.EMPTY,
            keyMaterial = case.keyMaterial,
            input = case.message
        )
        val signed = provider.execute(signRequest)
        assertEquals(Outcome.SUCCEEDED, signed.outcome, case.label)
        assertTrue(signed.output.isNotEmpty(), case.label)

        val verifyRequest = OperationRequest(
            algorithmId = case.algorithmId,
            direction = OperationDirection.REVERSE,
            parameters = ParameterValues.EMPTY,
            keyMaterial = case.keyMaterial,
            input = case.message,
            expectedValue = signed.output
        )
        val verified = provider.execute(verifyRequest)
        assertEquals(Outcome.SUCCEEDED, verified.outcome, case.label)
        assertEquals("Valid", verified.details["result"], case.label)
    }

    data class RoundTripCase(
        val label: String,
        val algorithmId: String,
        val keyMaterial: KeyMaterial,
        val message: ByteArray
    ) {
        override fun toString(): String = label
    }

    companion object {

        private val generator = KeyGenerator()

        private fun keyPair(spec: KeyGenerationSpec): KeyMaterial =
            generator.generate(spec).keyMaterial

        private fun messageBytes(label: String): ByteArray =
            "sign then verify $label".toByteArray(Charsets.UTF_8)

        private fun case(algorithmId: String, spec: KeyGenerationSpec): RoundTripCase =
            RoundTripCase(algorithmId, algorithmId, keyPair(spec), messageBytes(algorithmId))

        @JvmStatic
        fun roundTripCases(): List<RoundTripCase> = listOf(
            case("SHA256withRSA", RsaKeySpec(2048)),
            case("RSASSA-PSS-SHA256", RsaKeySpec(2048)),
            case("SHA256withECDSA", EcKeySpec("P-256")),
            case("Ed25519", EdwardsKeySpec(EdwardsAlgorithm.ED25519)),
            case("ML-DSA-44", PostQuantumKeySpec(PostQuantumFamily.ML_DSA, "ML-DSA-44")),
            case("SLH-DSA-SHA2-128F", PostQuantumKeySpec(PostQuantumFamily.SLH_DSA, "SLH-DSA-SHA2-128F"))
        )
    }
}
