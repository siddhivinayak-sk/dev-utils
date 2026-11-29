package com.sk.cryptoutils.crypto.symmetric

import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class SymmetricBreadthTest {

    private val provider = SymmetricOperationProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("aesModeCases")
    fun aesModesRoundTrip(case: RoundTripCase) {
        assertRoundTrip(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("alternateCipherCases")
    fun alternateCiphersRoundTrip(case: RoundTripCase) {
        assertRoundTrip(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("legacyAndStreamCases")
    fun legacyAndStreamCiphersRoundTrip(case: RoundTripCase) {
        assertRoundTrip(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("passwordCases")
    fun passwordBasedRoundTrip(case: PasswordCase) {
        val key = KeyMaterial.Password(SecretMaterial(case.password, KeyFormat.RAW_HEX))
        val encrypted = provider.execute(
            OperationRequest(
                algorithmId = case.algorithmId,
                direction = OperationDirection.FORWARD,
                parameters = case.parameters,
                keyMaterial = key,
                input = case.plaintext
            )
        )
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome, case.label)

        val decrypted = provider.execute(
            OperationRequest(
                algorithmId = case.algorithmId,
                direction = OperationDirection.REVERSE,
                parameters = case.parameters,
                keyMaterial = key,
                input = encrypted.output
            )
        )
        assertEquals(Outcome.SUCCEEDED, decrypted.outcome, case.label)
        assertContentEquals(case.plaintext, decrypted.output, case.label)
    }

    @org.junit.jupiter.api.Test
    fun everyAlgorithmExposesSchema() {
        val descriptors = provider.algorithms()
        assertTrue(descriptors.isNotEmpty())
        descriptors.forEach { descriptor ->
            assertTrue(descriptor.id.isNotBlank(), descriptor.id)
            assertEquals(OperationCategory.SYMMETRIC_CIPHER, descriptor.category, descriptor.id)
            assertTrue(descriptor.supportsDirection, descriptor.id)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectionCases")
    fun rejectsInvalidRequests(case: RejectCase) {
        val request = OperationRequest(
            algorithmId = case.algorithmId,
            direction = case.direction,
            parameters = case.parameters,
            keyMaterial = case.key,
            input = filledBytes(16, 1)
        )
        assertTrue(provider.validate(request).any { it.field == case.field }, case.label)
        assertEquals(Outcome.FAILED, provider.execute(request).outcome, case.label)
    }

    private fun assertRoundTrip(case: RoundTripCase) {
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

        val decrypted = provider.execute(
            OperationRequest(
                algorithmId = case.algorithmId,
                direction = OperationDirection.REVERSE,
                parameters = ParameterValues.EMPTY,
                keyMaterial = key,
                input = encrypted.output,
                additionalData = case.additionalData
            )
        )
        assertEquals(Outcome.SUCCEEDED, decrypted.outcome, case.label)
        assertContentEquals(case.plaintext, decrypted.output, case.label)
    }

    data class RoundTripCase(
        val algorithmId: String,
        val key: ByteArray,
        val plaintext: ByteArray,
        val additionalData: ByteArray?
    ) {
        val label: String get() = algorithmId
        override fun toString(): String = algorithmId
    }

    data class PasswordCase(
        val label: String,
        val algorithmId: String,
        val password: ByteArray,
        val plaintext: ByteArray,
        val parameters: ParameterValues
    ) {
        override fun toString(): String = label
    }

    data class RejectCase(
        val label: String,
        val algorithmId: String,
        val direction: OperationDirection,
        val parameters: ParameterValues,
        val key: KeyMaterial?,
        val field: String
    ) {
        override fun toString(): String = label
    }

    companion object {

        private fun filledBytes(length: Int, seed: Int): ByteArray =
            ByteArray(length) { ((it + seed) % 251).toByte() }

        private fun aead(algorithmId: String, keyBytes: Int): RoundTripCase =
            RoundTripCase(algorithmId, filledBytes(keyBytes, 7), filledBytes(32, 1), filledBytes(12, 3))

        private fun plain(algorithmId: String, keyBytes: Int, textBytes: Int = 32): RoundTripCase =
            RoundTripCase(algorithmId, filledBytes(keyBytes, 7), filledBytes(textBytes, 1), null)

        @JvmStatic
        fun aesModeCases(): List<RoundTripCase> = listOf(
            aead("AES/GCM-SIV", 32),
            aead("AES/CCM", 32),
            plain("AES/CFB", 32),
            plain("AES/OFB", 32),
            plain("AES/ECB", 32),
            plain("AES/KW", 32, 32),
            plain("AES/KWP", 32, 20)
        )

        @JvmStatic
        fun alternateCipherCases(): List<RoundTripCase> = listOf(
            aead("Camellia/GCM", 32),
            plain("Camellia/CBC", 32),
            plain("Camellia/CTR", 32),
            aead("ARIA/GCM", 32),
            plain("ARIA/CBC", 32),
            plain("ARIA/CTR", 32),
            aead("SM4/GCM", 16),
            plain("SM4/CBC", 16),
            plain("SM4/CTR", 16),
            aead("Twofish/GCM", 32),
            plain("Twofish/CBC", 32),
            plain("Twofish/CTR", 32),
            aead("Serpent/GCM", 32),
            plain("Serpent/CBC", 32),
            plain("Serpent/CTR", 32)
        )

        @JvmStatic
        fun legacyAndStreamCases(): List<RoundTripCase> = listOf(
            plain("DES/CBC", 8),
            plain("DES/ECB", 8),
            plain("Blowfish/CBC", 16),
            plain("Blowfish/ECB", 16),
            plain("RC4", 16),
            aead("XChaCha20-Poly1305", 32)
        )

        @JvmStatic
        fun passwordCases(): List<PasswordCase> {
            val pbkdf2 = ParameterValues(
                mapOf("pbeIterations" to ParameterValue.Integer(1000))
            )
            val argon2 = ParameterValues(
                mapOf("pbeKdf" to ParameterValue.Choice("Argon2id"))
            )
            val password = filledBytes(20, 9)
            val plaintext = filledBytes(32, 1)
            return listOf(
                PasswordCase("AES/GCM PBKDF2 password", "AES/GCM", password, plaintext, pbkdf2),
                PasswordCase("AES/CBC PBKDF2 password", "AES/CBC", password, plaintext, pbkdf2),
                PasswordCase("AES/GCM Argon2 password", "AES/GCM", password, plaintext, argon2)
            )
        }

        @JvmStatic
        fun rejectionCases(): List<RejectCase> {
            val validKey = KeyMaterial.Symmetric(
                SecretMaterial(filledBytes(32, 7), KeyFormat.RAW_HEX),
                256
            )
            val shortKey = KeyMaterial.Symmetric(
                SecretMaterial(filledBytes(5, 7), KeyFormat.RAW_HEX),
                40
            )
            val separateLayout = ParameterValues(
                mapOf("outputLayout" to ParameterValue.Choice("separate"))
            )
            return listOf(
                RejectCase(
                    "unknown algorithm",
                    "AES/XYZ",
                    OperationDirection.FORWARD,
                    ParameterValues.EMPTY,
                    validKey,
                    "algorithmId"
                ),
                RejectCase(
                    "bad key length",
                    "AES/GCM",
                    OperationDirection.FORWARD,
                    ParameterValues.EMPTY,
                    shortKey,
                    "keyMaterial"
                ),
                RejectCase(
                    "missing nonce on decrypt",
                    "AES/GCM",
                    OperationDirection.REVERSE,
                    separateLayout,
                    validKey,
                    "iv"
                )
            )
        }
    }
}
