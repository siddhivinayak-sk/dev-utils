package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.EdwardsAlgorithm
import com.sk.cryptoutils.crypto.key.EdwardsKeySpec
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
import kotlin.test.assertContentEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class JwsRoundTripTest {

    private val provider = JwsProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("roundTripCases")
    fun signThenVerifyRestoresPayload(case: JwsRoundTripCase) {
        val signParameters = ParameterValues(
            mapOf(JwsProvider.PARAM_SERIALIZATION to ParameterValue.Choice(case.serialization.name))
        )
        val signRequest = OperationRequest(
            algorithmId = case.algorithmId,
            direction = OperationDirection.FORWARD,
            parameters = signParameters,
            keyMaterial = case.keyMaterial,
            input = case.payload
        )
        val signed = provider.execute(signRequest)
        assertEquals(Outcome.SUCCEEDED, signed.outcome, case.label)
        assertTrue(signed.output.isNotEmpty(), case.label)

        val verifyRequest = OperationRequest(
            algorithmId = case.algorithmId,
            direction = OperationDirection.REVERSE,
            parameters = ParameterValues.EMPTY,
            keyMaterial = case.keyMaterial,
            input = signed.output
        )
        val verified = provider.execute(verifyRequest)
        assertEquals(Outcome.SUCCEEDED, verified.outcome, case.label)
        assertEquals("Valid", verified.details["result"], case.label)
        assertContentEquals(case.payload, verified.output, case.label)
    }

    data class JwsRoundTripCase(
        val label: String,
        val algorithmId: String,
        val serialization: JwsSerialization,
        val keyMaterial: KeyMaterial,
        val payload: ByteArray
    ) {
        override fun toString(): String = label
    }

    companion object {

        private val generator = KeyGenerator()

        private fun keyFrom(spec: KeyGenerationSpec): KeyMaterial =
            generator.generate(spec).keyMaterial

        private fun payloadFor(label: String): ByteArray =
            "jws round trip $label".toByteArray(Charsets.UTF_8)

        private fun case(
            algorithmId: String,
            spec: KeyGenerationSpec,
            serialization: JwsSerialization
        ): JwsRoundTripCase {
            val label = "$algorithmId ${serialization.name}"
            return JwsRoundTripCase(label, algorithmId, serialization, keyFrom(spec), payloadFor(label))
        }

        @JvmStatic
        fun roundTripCases(): List<JwsRoundTripCase> = listOf(
            case("HS256", SymmetricKeySpec(SymmetricAlgorithm.HMAC, 256), JwsSerialization.COMPACT),
            case("RS256", RsaKeySpec(2048), JwsSerialization.COMPACT),
            case("PS256", RsaKeySpec(2048), JwsSerialization.COMPACT),
            case("ES256", EcKeySpec("P-256"), JwsSerialization.COMPACT),
            case("EdDSA", EdwardsKeySpec(EdwardsAlgorithm.ED25519), JwsSerialization.COMPACT),
            case("HS256", SymmetricKeySpec(SymmetricAlgorithm.HMAC, 256), JwsSerialization.JSON_GENERAL),
            case("ES256", EcKeySpec("P-256"), JwsSerialization.JSON_FLATTENED)
        )
    }
}
