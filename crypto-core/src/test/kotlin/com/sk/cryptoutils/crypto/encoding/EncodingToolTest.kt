package com.sk.cryptoutils.crypto.encoding

import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EncodingToolTest {

    private val provider = EncodingToolProvider()

    private fun request(
        algorithmId: String,
        direction: OperationDirection,
        parameters: Map<String, ParameterValue>,
        input: ByteArray
    ): OperationRequest =
        OperationRequest(
            algorithmId = algorithmId,
            direction = direction,
            parameters = ParameterValues(parameters),
            keyMaterial = null,
            input = input
        )

    @Test
    fun chainExposesEachIntermediateResultInOrder() {
        val outcome = EncodingOperations.runChain(
            "Hi".toByteArray(Charsets.UTF_8),
            listOf(
                EncodingOperations.ChainStep(EncodingOperations.StepDirection.ENCODE, EncodingScheme.BASE64),
                EncodingOperations.ChainStep(EncodingOperations.StepDirection.DECODE, EncodingScheme.BASE64)
            )
        )

        assertTrue(outcome is EncodingOperations.ChainOutcome.Completed)
        val completed = outcome as EncodingOperations.ChainOutcome.Completed
        assertEquals(2, completed.steps.size)
        assertEquals("SGk=", completed.steps[0].outputText)
        assertEquals(EncodingScheme.BASE64, completed.steps[0].scheme)
        assertEquals("4869", completed.steps[1].outputText)
        assertEquals("Hi", String(completed.output, Charsets.UTF_8))
    }

    @Test
    fun chainOperationReportsIntermediateResultsInDetails() {
        val result = provider.execute(
            request(
                EncodingToolProvider.CHAIN,
                OperationDirection.FORWARD,
                mapOf("steps" to ParameterValue.Text("encode:BASE64, decode:BASE64")),
                "Hi".toByteArray(Charsets.UTF_8)
            )
        )

        assertEquals(Outcome.SUCCEEDED, result.outcome)
        assertEquals("2", result.details["steps"])
        assertEquals("ENCODE Base64: SGk=", result.details["step.1"])
        assertEquals("DECODE Base64: 4869", result.details["step.2"])
        assertEquals("Hi", String(result.output, Charsets.UTF_8))
    }

    @Test
    fun autoDetectOrdersValidEncodingsByLikelihood() {
        val candidates = EncodingOperations.autoDetect("0100100001101001")

        assertTrue(candidates.isNotEmpty())
        assertEquals(EncodingScheme.BINARY_STRING, candidates.first().scheme)
        for (index in 1 until candidates.size) {
            assertTrue(candidates[index - 1].score >= candidates[index].score)
        }
        val hexRank = candidates.indexOfFirst { it.scheme == EncodingScheme.HEX }
        val utf8Rank = candidates.indexOfFirst { it.scheme == EncodingScheme.UTF_8 }
        assertTrue(hexRank in 0 until utf8Rank)
    }

    @Test
    fun autoDetectOperationListsBinaryStringFirst() {
        val result = provider.execute(
            request(
                EncodingToolProvider.AUTO_DETECT,
                OperationDirection.FORWARD,
                emptyMap(),
                "0100100001101001".toByteArray(Charsets.UTF_8)
            )
        )

        assertEquals(Outcome.SUCCEEDED, result.outcome)
        val firstLine = String(result.output, Charsets.UTF_8).lineSequence().first()
        assertTrue(firstLine.startsWith("1. Binary string"))
    }

    @Test
    fun decodeReportsFirstInvalidCharacterPosition() {
        val leading = provider.execute(
            request(
                EncodingToolProvider.CONVERT,
                OperationDirection.REVERSE,
                mapOf("scheme" to ParameterValue.Choice(EncodingScheme.HEX.name)),
                "zz".toByteArray(Charsets.UTF_8)
            )
        )

        assertEquals(Outcome.FAILED, leading.outcome)
        assertEquals("0", leading.details["invalidPosition"])
        assertEquals("character is not a hex digit", leading.details["reason"])

        val trailing = provider.execute(
            request(
                EncodingToolProvider.CONVERT,
                OperationDirection.REVERSE,
                mapOf("scheme" to ParameterValue.Choice(EncodingScheme.HEX.name)),
                "4g".toByteArray(Charsets.UTF_8)
            )
        )

        assertEquals(Outcome.FAILED, trailing.outcome)
        assertEquals("1", trailing.details["invalidPosition"])
    }

    @Test
    fun chainReportsFirstInvalidCharacterOfFailedStep() {
        val result = provider.execute(
            request(
                EncodingToolProvider.CHAIN,
                OperationDirection.FORWARD,
                mapOf("steps" to ParameterValue.Text("decode:HEX")),
                "zz".toByteArray(Charsets.UTF_8)
            )
        )

        assertEquals(Outcome.FAILED, result.outcome)
        assertEquals("1", result.details["failedStep"])
        assertEquals("Hex", result.details["failedEncoding"])
        assertEquals("0", result.details["invalidPosition"])
        assertEquals("character is not a hex digit", result.details["reason"])
    }
}
