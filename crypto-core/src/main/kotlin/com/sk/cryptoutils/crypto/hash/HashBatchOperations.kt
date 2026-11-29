package com.sk.cryptoutils.crypto.hash

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import java.security.MessageDigest

data class HashComputation(
    val algorithmId: String,
    val displayName: String,
    val securityStatus: SecurityStatus,
    val digest: ByteArray,
    val outcome: Outcome,
    val warnings: List<String>
)

data class ComputeAllResult(
    val rows: List<HashComputation>,
    val outcome: Outcome
)

class HashBatchOperations(private val provider: HashProvider = HashProvider()) {

    fun computeAll(
        input: ByteArray,
        parameters: ParameterValues = ParameterValues.EMPTY,
        algorithmIds: Collection<String>? = null,
        progress: ProgressSink = ProgressSink.IGNORED,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): ComputeAllResult {
        val descriptors = selectedDescriptors(algorithmIds)
        if (descriptors.isEmpty()) {
            progress.report(100)
            return ComputeAllResult(emptyList(), Outcome.SUCCEEDED)
        }
        val rows = ArrayList<HashComputation>(descriptors.size)
        for ((index, descriptor) in descriptors.withIndex()) {
            if (cancellation.cancelled) {
                return ComputeAllResult(rows, Outcome.CANCELLED)
            }
            val result = provider.execute(requestFor(descriptor.id, input, parameters))
            rows.add(
                HashComputation(
                    algorithmId = descriptor.id,
                    displayName = descriptor.displayName,
                    securityStatus = descriptor.securityStatus,
                    digest = result.output,
                    outcome = result.outcome,
                    warnings = result.warnings
                )
            )
            progress.report((index + 1) * 100 / descriptors.size)
        }
        return ComputeAllResult(rows, Outcome.SUCCEEDED)
    }

    fun compare(
        algorithmId: String,
        input: ByteArray,
        expected: ByteArray,
        parameters: ParameterValues = ParameterValues.EMPTY,
        progress: ProgressSink = ProgressSink.IGNORED,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): OperationResult {
        val request = requestFor(algorithmId, input, parameters, expected, progress, cancellation)
        val result = provider.execute(request)
        if (result.outcome != Outcome.SUCCEEDED) {
            return result
        }
        val matched = MessageDigest.isEqual(result.output, expected)
        val outcome = if (matched) Outcome.SUCCEEDED else Outcome.INTEGRITY_FAILURE
        val label = if (matched) MATCH_LABEL else MISMATCH_LABEL
        val details = result.details + (COMPARISON_RESULT_KEY to label)
        return OperationResult(result.output, outcome, details, result.warnings)
    }

    private fun requestFor(
        algorithmId: String,
        input: ByteArray,
        parameters: ParameterValues,
        expected: ByteArray? = null,
        progress: ProgressSink = ProgressSink.IGNORED,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): OperationRequest = OperationRequest(
        algorithmId = algorithmId,
        direction = OperationDirection.FORWARD,
        parameters = parameters,
        keyMaterial = null,
        input = input,
        expectedValue = expected,
        progress = progress,
        cancellation = cancellation
    )

    private fun selectedDescriptors(algorithmIds: Collection<String>?): List<AlgorithmDescriptor> {
        val all = provider.algorithms()
        if (algorithmIds == null) return all
        val wanted = algorithmIds.toSet()
        return all.filter { wanted.contains(it.id) }
    }

    private companion object {
        const val COMPARISON_RESULT_KEY = "comparison"
        const val MATCH_LABEL = "Match"
        const val MISMATCH_LABEL = "Mismatch"
    }
}
