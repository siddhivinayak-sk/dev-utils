package com.sk.cryptoutils.crypto.symmetric

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import kotlin.test.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class SymmetricTamperTest {

    private val provider = SymmetricOperationProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("tamperCases")
    fun tamperedAeadInputYieldsIntegrityFailure(case: TamperCase) {
        val key = KeyMaterial.Symmetric(
            SecretMaterial(case.key, KeyFormat.RAW_HEX),
            case.key.size * 8
        )
        val encrypted = provider.execute(
            OperationRequest(
                algorithmId = case.algorithmId,
                direction = OperationDirection.FORWARD,
                parameters = ParameterValues.EMPTY,
                keyMaterial = key,
                input = case.plaintext,
                additionalData = case.additionalData
            )
        )
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome, case.label)

        val tamperedInput: ByteArray
        val tamperedAad: ByteArray
        when (case.mutation) {
            Mutation.CIPHERTEXT -> {
                tamperedInput = flipByte(encrypted.output, case.ivLengthBytes)
                tamperedAad = case.additionalData
            }
            Mutation.TAG -> {
                tamperedInput = flipByte(encrypted.output, encrypted.output.size - 1)
                tamperedAad = case.additionalData
            }
            Mutation.ADDITIONAL_DATA -> {
                tamperedInput = encrypted.output
                tamperedAad = flipByte(case.additionalData, 0)
            }
        }

        val decrypted = provider.execute(
            OperationRequest(
                algorithmId = case.algorithmId,
                direction = OperationDirection.REVERSE,
                parameters = ParameterValues.EMPTY,
                keyMaterial = key,
                input = tamperedInput,
                additionalData = tamperedAad
            )
        )
        assertEquals(Outcome.INTEGRITY_FAILURE, decrypted.outcome, case.label)
    }

    enum class Mutation { CIPHERTEXT, TAG, ADDITIONAL_DATA }

    data class TamperCase(
        val label: String,
        val algorithmId: String,
        val key: ByteArray,
        val additionalData: ByteArray,
        val plaintext: ByteArray,
        val ivLengthBytes: Int,
        val mutation: Mutation
    ) {
        override fun toString(): String = label
    }

    companion object {

        private fun filledBytes(length: Int, seed: Int): ByteArray =
            ByteArray(length) { ((it + seed) % 251).toByte() }

        private fun flipByte(source: ByteArray, index: Int): ByteArray =
            source.copyOf().also { it[index] = (it[index].toInt() xor 0xFF).toByte() }

        private fun casesFor(algorithmId: String, keyBytes: Int, ivLengthBytes: Int): List<TamperCase> =
            Mutation.entries.map { mutation ->
                TamperCase(
                    label = "$algorithmId $mutation tamper",
                    algorithmId = algorithmId,
                    key = filledBytes(keyBytes, 7),
                    additionalData = filledBytes(12, 3),
                    plaintext = filledBytes(32, 1),
                    ivLengthBytes = ivLengthBytes,
                    mutation = mutation
                )
            }

        @JvmStatic
        fun tamperCases(): List<TamperCase> =
            casesFor("AES/GCM", 32, 12) +
                casesFor("AES/CCM", 32, 12) +
                casesFor("ChaCha20-Poly1305", 32, 12)
    }
}
