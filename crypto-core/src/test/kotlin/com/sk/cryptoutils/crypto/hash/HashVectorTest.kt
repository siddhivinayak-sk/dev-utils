package com.sk.cryptoutils.crypto.hash

import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import java.util.stream.Stream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class HashVectorTest {

    private val provider = HashProvider()

    @ParameterizedTest(name = "{0} vector {index}")
    @MethodSource("publishedVectors")
    fun computedDigestMatchesPublishedVector(
        algorithmId: String,
        message: String,
        outputLength: Int,
        expectedHex: String
    ) {
        val parameters = if (outputLength > 0) {
            ParameterValues(mapOf(OUTPUT_PARAMETER to ParameterValue.Integer(outputLength.toLong())))
        } else {
            ParameterValues.EMPTY
        }
        val request = OperationRequest(
            algorithmId = algorithmId,
            direction = OperationDirection.FORWARD,
            parameters = parameters,
            keyMaterial = null,
            input = message.toByteArray(Charsets.UTF_8)
        )
        val result = provider.execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertEquals(expectedHex, toHex(result.output))
    }

    private fun toHex(bytes: ByteArray): String {
        val builder = StringBuilder(bytes.size * 2)
        for (value in bytes) {
            builder.append(HEX_DIGITS[(value.toInt() ushr 4) and 0xF])
            builder.append(HEX_DIGITS[value.toInt() and 0xF])
        }
        return builder.toString()
    }

    companion object {

        private const val OUTPUT_PARAMETER = "outputLength"
        private const val HEX_DIGITS = "0123456789abcdef"

        @JvmStatic
        fun publishedVectors(): Stream<Arguments> = Stream.of(
            Arguments.of("SHA-256", "", 0, "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"),
            Arguments.of("SHA-256", "abc", 0, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"),
            Arguments.of("SHA-512", "", 0, "cf83e1357eefb8bdf1542850d66d8007d620e4050b5715dc83f4a921d36ce9ce47d0d13c5d85f2b0ff8318d2877eec2f63b931bd47417a81a538327af927da3e"),
            Arguments.of("SHA-512", "abc", 0, "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f"),
            Arguments.of("SHA3-256", "", 0, "a7ffc6f8bf1ed76651c14756a061d662f580ff4de43b49fa82d80a4b80f8434a"),
            Arguments.of("SHA3-256", "abc", 0, "3a985da74fe225b2045c172d6bd390bd855f086e3e9d525b46bfe24511431532"),
            Arguments.of("SHA3-512", "abc", 0, "b751850b1a57168a5693cd924b6b096e08f621827444f70d884f5d0240d2712e10e116e9192af3c91a7ec57647e3934057340b4cf408d5a56592f8274eec53f0"),
            Arguments.of("SHA-1", "", 0, "da39a3ee5e6b4b0d3255bfef95601890afd80709"),
            Arguments.of("SHA-1", "abc", 0, "a9993e364706816aba3e25717850c26c9cd0d89d"),
            Arguments.of("MD5", "", 0, "d41d8cd98f00b204e9800998ecf8427e"),
            Arguments.of("MD5", "abc", 0, "900150983cd24fb0d6963f7d28e17f72"),
            Arguments.of("SHA-224", "abc", 0, "23097d223405d8228642a477bda255b32aadbce4bda0b3f7e36c9da7"),
            Arguments.of("SHA-384", "abc", 0, "cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed8086072ba1e7cc2358baeca134c825a7"),
            Arguments.of("RIPEMD-160", "abc", 0, "8eb208f7e05d987a9b044a8e98c6b087f15a0bfc"),
            Arguments.of("SM3", "abc", 0, "66c7f0f462eeedd9d1f2d46bdc10e4e24167c4875cf2f7a2297da02b8f4ba8e0"),
            Arguments.of("SHAKE128", "", 32, "7f9c2ba4e88f827d616045507605853ed73b8093f6efbc88eb1a6eacfa66ef26"),
            Arguments.of("SHAKE256", "", 32, "46b9dd2b0ba88d13233b3feb743eeb243fcd52ea62b81b82b50c27646ed5762f")
        )
    }
}
