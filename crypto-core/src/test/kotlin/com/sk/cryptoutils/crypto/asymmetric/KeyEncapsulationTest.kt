package com.sk.cryptoutils.crypto.asymmetric

import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.PostQuantumFamily
import com.sk.cryptoutils.crypto.key.PostQuantumKeySpec
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class KeyEncapsulationTest {

    private val provider = KeyEncapsulationProvider()
    private val keyGenerator = KeyGenerator()
    private val roundsPerParameterSet = 3

    @ParameterizedTest
    @ValueSource(strings = ["ML-KEM-512", "ML-KEM-768", "ML-KEM-1024"])
    fun decapsulatedSecretEqualsEncapsulatedSecret(parameterSet: String) {
        repeat(roundsPerParameterSet) {
            val keyMaterial = generatePair(parameterSet)

            val encapsulation = provider.execute(
                OperationRequest(
                    algorithmId = parameterSet,
                    direction = OperationDirection.FORWARD,
                    parameters = ParameterValues.EMPTY,
                    keyMaterial = keyMaterial,
                    input = ByteArray(0)
                )
            )
            assertEquals(Outcome.SUCCEEDED, encapsulation.outcome)
            val ciphertext = encapsulation.output
            val encapsulatedSecret = encapsulation.details["sharedSecret"]
            assertNotNull(encapsulatedSecret)
            assertTrue(ciphertext.isNotEmpty())

            val decapsulation = provider.execute(
                OperationRequest(
                    algorithmId = parameterSet,
                    direction = OperationDirection.REVERSE,
                    parameters = ParameterValues.EMPTY,
                    keyMaterial = keyMaterial,
                    input = ciphertext
                )
            )
            assertEquals(Outcome.SUCCEEDED, decapsulation.outcome)

            assertEquals(encapsulatedSecret, decapsulation.details["sharedSecret"])
        }
    }

    private fun generatePair(parameterSet: String): KeyMaterial {
        val spec = PostQuantumKeySpec(PostQuantumFamily.ML_KEM, parameterSet)
        return keyGenerator.generate(spec).keyMaterial
    }
}
