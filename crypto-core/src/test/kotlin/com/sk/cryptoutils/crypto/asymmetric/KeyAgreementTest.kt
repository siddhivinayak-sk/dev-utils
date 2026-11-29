package com.sk.cryptoutils.crypto.asymmetric

import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.EdwardsAlgorithm
import com.sk.cryptoutils.crypto.key.EdwardsKeySpec
import com.sk.cryptoutils.crypto.key.KeyGenerationSpec
import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class KeyAgreementTest {

    private val provider = KeyAgreementProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("agreementCases")
    fun agreementIsSymmetric(case: AgreementCase) {
        val rawFromA = runAgreement(case, case.partyA, publicOf(case.partyB), false)
        val rawFromB = runAgreement(case, case.partyB, publicOf(case.partyA), false)
        assertEquals(Outcome.SUCCEEDED, rawFromA.outcome, case.label)
        assertEquals(Outcome.SUCCEEDED, rawFromB.outcome, case.label)
        assertContentEquals(rawFromA.output, rawFromB.output, case.label)

        val derivedFromA = runAgreement(case, case.partyA, publicOf(case.partyB), true)
        val derivedFromB = runAgreement(case, case.partyB, publicOf(case.partyA), true)
        assertEquals(Outcome.SUCCEEDED, derivedFromA.outcome, case.label)
        assertEquals(Outcome.SUCCEEDED, derivedFromB.outcome, case.label)
        assertContentEquals(derivedFromA.output, derivedFromB.output, case.label)
    }

    private fun runAgreement(
        case: AgreementCase,
        own: KeyMaterial.Pair,
        peer: ByteArray,
        derive: Boolean
    ): OperationResult {
        val values = linkedMapOf<String, ParameterValue>(
            PARAM_PEER to ParameterValue.Bytes(peer, DataEncoding.HEX)
        )
        if (derive) {
            values[PARAM_DERIVE] = ParameterValue.Bool(true)
        }
        val request = OperationRequest(
            algorithmId = case.algorithmId,
            direction = OperationDirection.FORWARD,
            parameters = ParameterValues(values),
            keyMaterial = own,
            input = ByteArray(0)
        )
        return provider.execute(request)
    }

    private fun publicOf(pair: KeyMaterial.Pair): ByteArray = pair.publicKey.encoded

    data class AgreementCase(
        val label: String,
        val algorithmId: String,
        val partyA: KeyMaterial.Pair,
        val partyB: KeyMaterial.Pair
    ) {
        override fun toString(): String = label
    }

    companion object {

        private const val PARAM_PEER = "peerPublicKey"
        private const val PARAM_DERIVE = "deriveKey"

        private val generator = KeyGenerator()

        private fun pair(spec: KeyGenerationSpec): KeyMaterial.Pair =
            generator.generate(spec).keyMaterial as KeyMaterial.Pair

        @JvmStatic
        fun agreementCases(): List<AgreementCase> = listOf(
            AgreementCase("ECDH P-256", "ECDH", pair(EcKeySpec("P-256")), pair(EcKeySpec("P-256"))),
            AgreementCase("ECDH P-384", "ECDH", pair(EcKeySpec("P-384")), pair(EcKeySpec("P-384"))),
            AgreementCase(
                "X25519",
                "X25519",
                pair(EdwardsKeySpec(EdwardsAlgorithm.X25519)),
                pair(EdwardsKeySpec(EdwardsAlgorithm.X25519))
            ),
            AgreementCase(
                "X448",
                "X448",
                pair(EdwardsKeySpec(EdwardsAlgorithm.X448)),
                pair(EdwardsKeySpec(EdwardsAlgorithm.X448))
            )
        )
    }
}
