package com.sk.cryptoutils.crypto.hash

import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.ParameterValues
import java.util.Random
import java.util.stream.Stream
import kotlin.test.assertContentEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class HashStreamingTest {

    private val provider = HashProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("inputCases")
    fun streamingMatchesSingleBlock(label: String, input: ByteArray) {
        for (spec in HashCatalog.specs) {
            val whole = singleBlockDigest(spec.descriptor.id, input)
            val chunked = chunkedDigest(spec, input)
            assertContentEquals(
                whole,
                chunked,
                "${spec.descriptor.id} differs for $label"
            )
        }
    }

    private fun singleBlockDigest(algorithmId: String, input: ByteArray): ByteArray {
        val request = OperationRequest(
            algorithmId = algorithmId,
            direction = OperationDirection.FORWARD,
            parameters = ParameterValues.EMPTY,
            keyMaterial = null,
            input = input
        )
        return provider.execute(request).output
    }

    private fun chunkedDigest(spec: HashSpec, input: ByteArray): ByteArray {
        val outputLength = if (spec.extendableOutput) DEFAULT_XOF_OUTPUT_BYTES else 0
        val engine = spec.engineFactory(outputLength)
        val random = Random(SEED)
        var offset = 0
        while (offset < input.size) {
            val remaining = input.size - offset
            val size = minOf(remaining, random.nextInt(MAX_CHUNK) + 1)
            engine.update(input, offset, size)
            offset += size
        }
        return engine.finish()
    }

    private companion object {
        const val SEED = 20L
        const val MAX_CHUNK = 17

        @JvmStatic
        fun inputCases(): Stream<Arguments> = Stream.of(
            case("empty", 0),
            case("oneByte", 1),
            case("twoBytes", 2),
            case("threeBytes", 3),
            case("sevenBytes", 7),
            case("fifteenBytes", 15),
            case("blockBytes", 16),
            case("blockPlusOne", 17),
            case("thirtyOneBytes", 31),
            case("thirtyTwoBytes", 32),
            case("thirtyThreeBytes", 33),
            case("sixtyThreeBytes", 63),
            case("sixtyFourBytes", 64),
            case("sixtyFiveBytes", 65),
            case("oneTwentySeven", 127),
            case("oneTwentyEight", 128),
            case("twoHundred", 200),
            case("oneThousand", 1000)
        )

        private fun case(label: String, size: Int): Arguments =
            Arguments.of(label, patternBytes(size))

        private fun patternBytes(size: Int): ByteArray =
            ByteArray(size) { ((it * 31 + 7) and 0xFF).toByte() }
    }
}
