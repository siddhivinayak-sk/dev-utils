package com.sk.cryptoutils.crypto.kdf

import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class KdfOperationTest {

    private val provider = KdfOperationProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("deriveCases")
    fun derivesKeyWithRequestedLength(case: DeriveCase) {
        val result = provider.execute(
            request(case.algorithmId, case.parameters, case.ikm)
        )
        assertEquals(Outcome.SUCCEEDED, result.outcome, case.algorithmId)
        assertEquals(case.outputLength, result.output.size, case.algorithmId)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectionCases")
    fun rejectsInvalidRequests(case: RejectCase) {
        val findings = provider.validate(request(case.algorithmId, case.parameters, ikm))
        assertTrue(findings.any { it.field == case.field }, case.label)

        val result = provider.execute(request(case.algorithmId, case.parameters, ikm))
        assertEquals(Outcome.FAILED, result.outcome, case.label)
    }

    private fun request(
        algorithmId: String,
        parameters: ParameterValues,
        input: ByteArray
    ): OperationRequest =
        OperationRequest(
            algorithmId = algorithmId,
            direction = OperationDirection.FORWARD,
            parameters = parameters,
            keyMaterial = null,
            input = input
        )

    data class DeriveCase(
        val algorithmId: String,
        val parameters: ParameterValues,
        val ikm: ByteArray,
        val outputLength: Int
    ) {
        override fun toString(): String = algorithmId
    }

    data class RejectCase(
        val label: String,
        val algorithmId: String,
        val parameters: ParameterValues,
        val field: String
    ) {
        override fun toString(): String = label
    }

    companion object {

        private const val OUTPUT_LENGTH = 32
        private const val LOW_ITERATIONS = 1000L

        private val ikm = filledBytes(24, 11)
        private val salt = filledBytes(16, 5)
        private val info = filledBytes(8, 3)

        private fun filledBytes(length: Int, seed: Int): ByteArray =
            ByteArray(length) { ((it + seed) % 251).toByte() }

        private fun bytes(value: ByteArray): ParameterValue.Bytes =
            ParameterValue.Bytes(value, DataEncoding.HEX)

        private fun hkdfParameters(outputLength: Int): ParameterValues =
            ParameterValues(
                mapOf(
                    "salt" to bytes(salt),
                    "info" to bytes(info),
                    "outputLength" to ParameterValue.Integer(outputLength.toLong())
                )
            )

        private fun pbkdf2Parameters(outputLength: Int, iterations: Long): ParameterValues =
            ParameterValues(
                mapOf(
                    "salt" to bytes(salt),
                    "iterations" to ParameterValue.Integer(iterations),
                    "outputLength" to ParameterValue.Integer(outputLength.toLong())
                )
            )

        @JvmStatic
        fun deriveCases(): List<DeriveCase> = listOf(
            DeriveCase("HKDF-SHA256", hkdfParameters(OUTPUT_LENGTH), ikm, OUTPUT_LENGTH),
            DeriveCase("HKDF-SHA384", hkdfParameters(OUTPUT_LENGTH), ikm, OUTPUT_LENGTH),
            DeriveCase("HKDF-SHA512", hkdfParameters(OUTPUT_LENGTH), ikm, OUTPUT_LENGTH),
            DeriveCase(
                "PBKDF2-HMAC-SHA1",
                pbkdf2Parameters(OUTPUT_LENGTH, LOW_ITERATIONS),
                ikm,
                OUTPUT_LENGTH
            ),
            DeriveCase(
                "PBKDF2-HMAC-SHA256",
                pbkdf2Parameters(OUTPUT_LENGTH, LOW_ITERATIONS),
                ikm,
                OUTPUT_LENGTH
            ),
            DeriveCase(
                "PBKDF2-HMAC-SHA512",
                pbkdf2Parameters(OUTPUT_LENGTH, LOW_ITERATIONS),
                ikm,
                OUTPUT_LENGTH
            )
        )

        @JvmStatic
        fun rejectionCases(): List<RejectCase> = listOf(
            RejectCase(
                "unknown algorithm",
                "HKDF-SHA999",
                hkdfParameters(OUTPUT_LENGTH),
                "algorithmId"
            ),
            RejectCase(
                "output length out of range",
                "HKDF-SHA256",
                hkdfParameters(0),
                "outputLength"
            ),
            RejectCase(
                "iterations below minimum",
                "PBKDF2-HMAC-SHA256",
                pbkdf2Parameters(OUTPUT_LENGTH, 0L),
                "iterations"
            )
        )
    }
}
