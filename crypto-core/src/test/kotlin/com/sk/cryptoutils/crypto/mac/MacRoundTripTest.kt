package com.sk.cryptoutils.crypto.mac

import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import java.util.stream.Stream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class MacRoundTripTest {

    private val provider = MacOperationProvider()

    @ParameterizedTest(name = "{0} generate-then-verify")
    @MethodSource("macCases")
    fun generateThenVerifyHoldsAndTamperFails(
        algorithmId: String,
        keySizeBytes: Int,
        message: String
    ) {
        val key = deterministicBytes(keySizeBytes, 0x5A)
        val input = message.toByteArray(Charsets.UTF_8)
        val parameters = parametersFor(algorithmId)

        val generated = provider.execute(
            request(algorithmId, OperationDirection.FORWARD, parameters, key, input, null)
        )
        assertEquals(Outcome.SUCCEEDED, generated.outcome)
        assertTrue(generated.output.isNotEmpty())

        val verified = provider.execute(
            request(algorithmId, OperationDirection.REVERSE, parameters, key, input, generated.output)
        )
        assertEquals(Outcome.SUCCEEDED, verified.outcome)
        assertEquals("Valid", verified.details["result"])

        val tamperedTag = flipByte(generated.output)
        val tagMismatch = provider.execute(
            request(algorithmId, OperationDirection.REVERSE, parameters, key, input, tamperedTag)
        )
        assertEquals(Outcome.INTEGRITY_FAILURE, tagMismatch.outcome)

        val wrongKey = invertBytes(key)
        val keyMismatch = provider.execute(
            request(algorithmId, OperationDirection.REVERSE, parameters, wrongKey, input, generated.output)
        )
        assertEquals(Outcome.INTEGRITY_FAILURE, keyMismatch.outcome)
    }

    private fun request(
        algorithmId: String,
        direction: OperationDirection,
        parameters: ParameterValues,
        key: ByteArray,
        input: ByteArray,
        expected: ByteArray?
    ): OperationRequest =
        OperationRequest(
            algorithmId = algorithmId,
            direction = direction,
            parameters = parameters,
            keyMaterial = KeyMaterial.Symmetric(
                SecretMaterial(key, KeyFormat.RAW_HEX),
                key.size * 8
            ),
            input = input,
            expectedValue = expected
        )

    private fun parametersFor(algorithmId: String): ParameterValues =
        if (algorithmId == "AES-GMAC") {
            ParameterValues(
                mapOf("nonce" to ParameterValue.Bytes(deterministicBytes(12, 0x11), DataEncoding.HEX))
            )
        } else {
            ParameterValues.EMPTY
        }

    private fun deterministicBytes(size: Int, seed: Int): ByteArray =
        ByteArray(size) { index -> ((seed + index * 7) and 0xFF).toByte() }

    private fun flipByte(bytes: ByteArray): ByteArray {
        val copy = bytes.copyOf()
        val last = copy.size - 1
        copy[last] = (copy[last].toInt() xor 0x01).toByte()
        return copy
    }

    private fun invertBytes(bytes: ByteArray): ByteArray =
        ByteArray(bytes.size) { index -> (bytes[index].toInt() xor 0xFF).toByte() }

    companion object {

        @JvmStatic
        fun macCases(): Stream<Arguments> = Stream.of(
            Arguments.of("HmacSHA1", 32, "legacy hmac message"),
            Arguments.of("HmacSHA256", 32, "the quick brown fox"),
            Arguments.of("HmacSHA512", 64, "jumps over the lazy dog"),
            Arguments.of("HmacSHA3-256", 32, "sha3 keyed message"),
            Arguments.of("AES-CMAC", 32, "cmac over a block"),
            Arguments.of("AES-GMAC", 32, "gmac authenticated data"),
            Arguments.of("KMAC128", 32, "kmac one two eight"),
            Arguments.of("KMAC256", 32, "kmac two five six"),
            Arguments.of("Poly1305", 32, "poly one three zero five"),
            Arguments.of("BLAKE2b-MAC", 32, "keyed blake2b payload"),
            Arguments.of("BLAKE3-MAC", 32, "keyed blake3 payload"),
            Arguments.of("SipHash-2-4", 16, "siphash short input")
        )
    }
}
