package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import kotlin.test.assertContentEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class JosePbes2HmacEdgeTest {

    private val jweService = JweService()
    private val jweProvider = JweProvider()
    private val jwsProvider = JwsProvider()

    @Test
    fun pbes2CountOverCapIsRejectedReportingCount() {
        val overCap = JweService.MAX_PBES2_COUNT + 1
        val encrypted = encryptPbes2ViaProvider(overCap)
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome)

        val decrypted = decryptPbes2ViaProvider(encrypted.output)
        assertEquals(Outcome.FAILED, decrypted.outcome)
        assertEquals(overCap.toString(), decrypted.details["pbes2Count"])
    }

    @Test
    fun pbes2ReasonableCountDecryptsSuccessfully() {
        val encrypted = encryptPbes2ViaProvider(REASONABLE_COUNT)
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome)

        val decrypted = decryptPbes2ViaProvider(encrypted.output)
        assertEquals(Outcome.SUCCEEDED, decrypted.outcome)
        assertContentEquals(PAYLOAD, decrypted.output)
    }

    @Test
    fun pbes2CountAtLimitIsAccepted() {
        val serialized = encryptPbes2ViaService(BOUNDARY_COUNT)
        val request = JweDecryptRequest(
            keyManagement = PBES2_ALG,
            contentEncryption = CONTENT_ENC,
            maxPbes2Count = BOUNDARY_COUNT,
            input = serialized
        )
        val result = jweService.decrypt(passwordKey(), request)
        assertContentEquals(PAYLOAD, result.payload)
    }

    @Test
    fun pbes2CountJustAboveLimitIsRejected() {
        val serialized = encryptPbes2ViaService(BOUNDARY_COUNT)
        val request = JweDecryptRequest(
            keyManagement = PBES2_ALG,
            contentEncryption = CONTENT_ENC,
            maxPbes2Count = BOUNDARY_COUNT - 1,
            input = serialized
        )
        val error = assertThrows<JwePbes2TooHigh> { jweService.decrypt(passwordKey(), request) }
        assertEquals(BOUNDARY_COUNT, error.count)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("hmacCases")
    fun hmacKeyBelowMinimumIsRejected(case: HmacCase) {
        val key = symmetricKey(case.minimumBits - BITS_PER_BYTE)
        val result = jwsProvider.execute(signRequest(case.algorithmId, key))
        assertEquals(Outcome.FAILED, result.outcome, case.algorithmId)
        val reason = result.details["keyMaterial"] ?: ""
        assertTrue(reason.contains(case.algorithmId), reason)
        assertTrue(reason.contains("${case.minimumBits} bits"), reason)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("hmacCases")
    fun hmacKeyAtMinimumSignsSuccessfully(case: HmacCase) {
        val key = symmetricKey(case.minimumBits)
        val result = jwsProvider.execute(signRequest(case.algorithmId, key))
        assertEquals(Outcome.SUCCEEDED, result.outcome, case.algorithmId)
        assertTrue(result.output.isNotEmpty(), case.algorithmId)
    }

    private fun signRequest(algorithmId: String, key: KeyMaterial): OperationRequest = OperationRequest(
        algorithmId = algorithmId,
        direction = OperationDirection.FORWARD,
        parameters = ParameterValues.EMPTY,
        keyMaterial = key,
        input = PAYLOAD
    )

    private fun encryptPbes2ViaProvider(count: Int): com.sk.cryptoutils.crypto.spi.OperationResult {
        val parameters = ParameterValues(
            mapOf(
                "alg" to ParameterValue.Choice(PBES2_ALG),
                "enc" to ParameterValue.Choice(CONTENT_ENC),
                "serialization" to ParameterValue.Choice(JweSerialization.COMPACT.name),
                "pbes2SaltLength" to ParameterValue.Integer(SALT_LENGTH.toLong()),
                "pbes2Count" to ParameterValue.Integer(count.toLong())
            )
        )
        return jweProvider.execute(
            OperationRequest(
                algorithmId = JweProvider.JWE,
                direction = OperationDirection.FORWARD,
                parameters = parameters,
                keyMaterial = passwordKey(),
                input = PAYLOAD
            )
        )
    }

    private fun decryptPbes2ViaProvider(input: ByteArray): com.sk.cryptoutils.crypto.spi.OperationResult {
        val parameters = ParameterValues(
            mapOf(
                "alg" to ParameterValue.Choice(PBES2_ALG),
                "enc" to ParameterValue.Choice(CONTENT_ENC)
            )
        )
        return jweProvider.execute(
            OperationRequest(
                algorithmId = JweProvider.JWE,
                direction = OperationDirection.REVERSE,
                parameters = parameters,
                keyMaterial = passwordKey(),
                input = input
            )
        )
    }

    private fun encryptPbes2ViaService(count: Int): String = jweService.encrypt(
        passwordKey(),
        JweEncryptRequest(
            keyManagement = PBES2_ALG,
            contentEncryption = CONTENT_ENC,
            serialization = JweSerialization.COMPACT,
            header = JweHeaderOptions(),
            pbes2SaltLength = SALT_LENGTH,
            pbes2Count = count,
            payload = PAYLOAD
        )
    )

    private fun passwordKey(): KeyMaterial =
        KeyMaterial.Password(SecretMaterial(filledBytes(24), KeyFormat.RAW_BASE64))

    private fun symmetricKey(bitLength: Int): KeyMaterial =
        KeyMaterial.Symmetric(SecretMaterial(filledBytes(bitLength / BITS_PER_BYTE), KeyFormat.RAW_BASE64), bitLength)

    data class HmacCase(val algorithmId: String, val minimumBits: Int) {
        override fun toString(): String = "$algorithmId min $minimumBits bits"
    }

    companion object {

        private const val PBES2_ALG = "PBES2-HS256+A128KW"
        private const val CONTENT_ENC = "A256GCM"
        private const val SALT_LENGTH = 16
        private const val REASONABLE_COUNT = 10000
        private const val BOUNDARY_COUNT = 8192
        private const val BITS_PER_BYTE = 8

        private val PAYLOAD = "pbes2 and hmac edge cases".toByteArray(Charsets.UTF_8)

        private fun filledBytes(length: Int): ByteArray =
            ByteArray(length) { ((it + 7) % 251).toByte() }

        @JvmStatic
        fun hmacCases(): List<HmacCase> = listOf(
            HmacCase("HS256", 256),
            HmacCase("HS384", 384),
            HmacCase("HS512", 512)
        )
    }
}
