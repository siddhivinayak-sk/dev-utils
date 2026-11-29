package com.sk.cryptoutils.crypto.asymmetric

import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.KeyGenerationSpec
import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class AsymmetricRoundTripTest {

    private val provider = AsymmetricEncryptionProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("roundTripCases")
    fun roundTripRestoresPlaintext(case: RoundTripCase) {
        val encryptRequest = OperationRequest(
            algorithmId = case.algorithmId,
            direction = OperationDirection.FORWARD,
            parameters = ParameterValues.EMPTY,
            keyMaterial = case.keyMaterial,
            input = case.plaintext
        )
        val encrypted = provider.execute(encryptRequest)
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome, case.label)

        val decryptRequest = OperationRequest(
            algorithmId = case.algorithmId,
            direction = OperationDirection.REVERSE,
            parameters = ParameterValues.EMPTY,
            keyMaterial = case.keyMaterial,
            input = encrypted.output
        )
        val decrypted = provider.execute(decryptRequest)
        assertEquals(Outcome.SUCCEEDED, decrypted.outcome, case.label)
        assertContentEquals(case.plaintext, decrypted.output, case.label)
    }

    data class RoundTripCase(
        val label: String,
        val algorithmId: String,
        val keyMaterial: KeyMaterial,
        val plaintext: ByteArray
    ) {
        override fun toString(): String = label
    }

    companion object {

        private val generator = KeyGenerator()

        private fun keyPair(spec: KeyGenerationSpec): KeyMaterial =
            generator.generate(spec).keyMaterial

        private fun filledBytes(length: Int, seed: Int): ByteArray =
            ByteArray(length) { ((it + seed) % 251).toByte() }

        private fun casesFor(
            algorithmId: String,
            keyMaterial: KeyMaterial,
            sizes: List<Int>
        ): List<RoundTripCase> =
            sizes.map { size ->
                RoundTripCase(
                    label = "$algorithmId plaintext $size bytes",
                    algorithmId = algorithmId,
                    keyMaterial = keyMaterial,
                    plaintext = filledBytes(size, 1)
                )
            }

        @JvmStatic
        fun roundTripCases(): List<RoundTripCase> {
            val rsaKey = keyPair(RsaKeySpec(2048))
            val ecKey = keyPair(EcKeySpec("P-256"))
            return casesFor("RSA-OAEP", rsaKey, listOf(0, 1, 50, 190)) +
                casesFor("RSA-PKCS1", rsaKey, listOf(0, 1, 50, 200)) +
                casesFor("ECIES", ecKey, listOf(0, 16, 64, 256)) +
                casesFor("RSA-OAEP-HYBRID", rsaKey, listOf(0, 100, 1000))
        }
    }
}
