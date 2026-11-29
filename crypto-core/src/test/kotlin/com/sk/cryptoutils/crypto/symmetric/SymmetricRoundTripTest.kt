package com.sk.cryptoutils.crypto.symmetric

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class SymmetricRoundTripTest {

    private val provider = SymmetricOperationProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("roundTripCases")
    fun roundTripRestoresPlaintext(case: RoundTripCase) {
        val key = KeyMaterial.Symmetric(
            SecretMaterial(case.key, KeyFormat.RAW_HEX),
            case.key.size * 8
        )
        val encryptRequest = OperationRequest(
            algorithmId = case.algorithmId,
            direction = OperationDirection.FORWARD,
            parameters = ParameterValues.EMPTY,
            keyMaterial = key,
            input = case.plaintext,
            additionalData = case.additionalData
        )
        val encrypted = provider.execute(encryptRequest)
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome, case.label)

        val decryptRequest = OperationRequest(
            algorithmId = case.algorithmId,
            direction = OperationDirection.REVERSE,
            parameters = ParameterValues.EMPTY,
            keyMaterial = key,
            input = encrypted.output,
            additionalData = case.additionalData
        )
        val decrypted = provider.execute(decryptRequest)
        assertEquals(Outcome.SUCCEEDED, decrypted.outcome, case.label)
        assertContentEquals(case.plaintext, decrypted.output, case.label)
    }

    data class RoundTripCase(
        val label: String,
        val algorithmId: String,
        val key: ByteArray,
        val additionalData: ByteArray?,
        val plaintext: ByteArray
    ) {
        override fun toString(): String = label
    }

    companion object {

        private val plaintextSizes = listOf(0, 15, 16, 100)

        private fun filledBytes(length: Int, seed: Int): ByteArray =
            ByteArray(length) { ((it + seed) % 251).toByte() }

        private fun casesFor(
            algorithmId: String,
            keyBytes: Int,
            authenticated: Boolean
        ): List<RoundTripCase> =
            plaintextSizes.map { size ->
                RoundTripCase(
                    label = "$algorithmId plaintext $size bytes",
                    algorithmId = algorithmId,
                    key = filledBytes(keyBytes, 7),
                    additionalData = if (authenticated) filledBytes(12, 3) else null,
                    plaintext = filledBytes(size, 1)
                )
            }

        @JvmStatic
        fun roundTripCases(): List<RoundTripCase> =
            casesFor("AES/GCM", 32, true) +
                casesFor("AES/CBC", 32, false) +
                casesFor("AES/CTR", 32, false) +
                casesFor("ChaCha20-Poly1305", 32, true) +
                casesFor("DESede/CBC", 24, false)
    }
}
