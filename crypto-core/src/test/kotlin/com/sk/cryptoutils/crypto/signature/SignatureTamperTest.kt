package com.sk.cryptoutils.crypto.signature

import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.EdwardsAlgorithm
import com.sk.cryptoutils.crypto.key.EdwardsKeySpec
import com.sk.cryptoutils.crypto.key.KeyGenerationSpec
import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import kotlin.test.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class SignatureTamperTest {

    private val provider = SignatureOperationProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("tamperCases")
    fun tamperedMessageFailsVerification(case: TamperCase) {
        val signature = signature(case)
        val tampered = flipFirst(case.message)
        assertEquals(Outcome.INTEGRITY_FAILURE, verify(case, tampered, signature).outcome, case.label)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tamperCases")
    fun tamperedSignatureFailsVerification(case: TamperCase) {
        val signature = signature(case)
        val tampered = flipLast(signature)
        assertEquals(Outcome.INTEGRITY_FAILURE, verify(case, case.message, tampered).outcome, case.label)
    }

    private fun signature(case: TamperCase): ByteArray {
        val request = OperationRequest(
            algorithmId = case.algorithmId,
            direction = OperationDirection.FORWARD,
            parameters = ParameterValues.EMPTY,
            keyMaterial = case.keyMaterial,
            input = case.message
        )
        val result = provider.execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome, case.label)
        return result.output
    }

    private fun verify(case: TamperCase, message: ByteArray, signature: ByteArray) =
        provider.execute(
            OperationRequest(
                algorithmId = case.algorithmId,
                direction = OperationDirection.REVERSE,
                parameters = ParameterValues.EMPTY,
                keyMaterial = case.keyMaterial,
                input = message,
                expectedValue = signature
            )
        )

    data class TamperCase(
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

        private fun flipFirst(data: ByteArray): ByteArray {
            val copy = data.copyOf()
            copy[0] = (copy[0].toInt() xor 0xFF).toByte()
            return copy
        }

        private fun flipLast(data: ByteArray): ByteArray {
            val copy = data.copyOf()
            val last = copy.size - 1
            copy[last] = (copy[last].toInt() xor 0xFF).toByte()
            return copy
        }

        @JvmStatic
        fun tamperCases(): List<TamperCase> {
            val message = "Tamper detection representative message".toByteArray()
            return listOf(
                TamperCase("RS256", "SHA256withRSA", keyPair(RsaKeySpec(2048)), message),
                TamperCase("ES256", "SHA256withECDSA", keyPair(EcKeySpec("P-256")), message),
                TamperCase("Ed25519", "Ed25519", keyPair(EdwardsKeySpec(EdwardsAlgorithm.ED25519)), message)
            )
        }
    }
}
