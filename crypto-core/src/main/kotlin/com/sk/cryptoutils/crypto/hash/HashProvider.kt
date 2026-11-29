package com.sk.cryptoutils.crypto.hash

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding

class HashProvider : OperationProvider {

    private val specsById = HashCatalog.specs.associateBy { it.descriptor.id }

    override val category: OperationCategory = OperationCategory.HASH

    override fun algorithms(): List<AlgorithmDescriptor> =
        HashCatalog.specs.map { it.descriptor }

    override fun streamingSupported(algorithmId: String): Boolean =
        specsById.containsKey(algorithmId)

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val spec = specsById[request.algorithmId]
            ?: return listOf(
                ValidationFinding(
                    field = "algorithmId",
                    reason = "Unknown hash algorithm '${request.algorithmId}'",
                    allowedValues = specsById.keys.toList()
                )
            )
        if (!spec.extendableOutput) return emptyList()
        val requested = request.parameters.integerValue(OUTPUT_LENGTH_PARAMETER) ?: return emptyList()
        if (requested < MIN_XOF_OUTPUT_BYTES || requested > MAX_XOF_OUTPUT_BYTES) {
            return listOf(
                ValidationFinding(
                    field = OUTPUT_LENGTH_PARAMETER,
                    reason = "Output length must be between $MIN_XOF_OUTPUT_BYTES and $MAX_XOF_OUTPUT_BYTES bytes",
                    allowedValues = listOf(MIN_XOF_OUTPUT_BYTES.toString(), MAX_XOF_OUTPUT_BYTES.toString())
                )
            )
        }
        return emptyList()
    }

    override fun execute(request: OperationRequest): OperationResult {
        val spec = specsById[request.algorithmId]
            ?: return failure("Unknown hash algorithm '${request.algorithmId}'")
        val findings = validate(request)
        if (findings.isNotEmpty()) {
            return failure(findings.first().reason)
        }
        val outputLength = resolveOutputLength(spec, request.parameters)
        val engine = spec.engineFactory(outputLength)
        val digest = hashInChunks(engine, request.input, request.progress, request.cancellation)
            ?: return OperationResult(ByteArray(0), Outcome.CANCELLED)
        val details = mapOf(
            "algorithm" to spec.descriptor.displayName,
            "outputBytes" to digest.size.toString(),
            "outputBits" to (digest.size * 8).toString()
        )
        return OperationResult(digest, Outcome.SUCCEEDED, details, warningsFor(spec.descriptor))
    }

    private fun resolveOutputLength(spec: HashSpec, parameters: ParameterValues): Int {
        if (!spec.extendableOutput) return 0
        val requested = parameters.integerValue(OUTPUT_LENGTH_PARAMETER) ?: DEFAULT_XOF_OUTPUT_BYTES.toLong()
        return requested.toInt()
    }

    private fun hashInChunks(
        engine: HashEngine,
        input: ByteArray,
        progress: ProgressSink,
        cancellation: CancellationToken
    ): ByteArray? {
        if (cancellation.cancelled) return null
        if (input.isEmpty()) {
            progress.report(100)
            return engine.finish()
        }
        var offset = 0
        while (offset < input.size) {
            if (cancellation.cancelled) return null
            val length = minOf(CHUNK_SIZE, input.size - offset)
            engine.update(input, offset, length)
            offset += length
            progress.report((offset.toLong() * 100 / input.size).toInt())
        }
        return engine.finish()
    }

    private fun warningsFor(descriptor: AlgorithmDescriptor): List<String> =
        if (descriptor.securityStatus == SecurityStatus.INSECURE) {
            listOf("${descriptor.displayName} is cryptographically broken and must not be used for security")
        } else {
            emptyList()
        }

    private fun failure(reason: String): OperationResult =
        OperationResult(ByteArray(0), Outcome.FAILED, mapOf("error" to reason))

    private companion object {
        const val CHUNK_SIZE = 1 shl 20
    }
}
