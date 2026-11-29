package com.sk.devutils.util.crypto
import com.sk.cryptoutils.app.Execution
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.ExecutionOutcome
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
class CryptoOperationUtility(
    val tool: CryptoToolSpec,
    private val registry: OperationRegistry,
    private val engine: ExecutionEngine,
    keyLoader: () -> KeyLoader = defaultKeyLoader
) : Utility, KeyFieldSource {
    val algorithms: List<AlgorithmDescriptor> = registry.algorithmsFor(tool.category)
    init {
        require(algorithms.isNotEmpty()) { "No algorithms are registered for ${tool.category}" }
    }
    private val mapper = CryptoRequestMapper(tool, algorithms, keyLoader)
    override val descriptor: UtilityDescriptor = CryptoDescriptorFactory.describe(tool, algorithms)
    override fun validate(request: UtilityRequest): List<UtilityFinding> =
        when (val mapping = mapper.map(request)) {
            is CryptoMapping.Invalid -> mapping.findings
            is CryptoMapping.Mapped -> registry.providerFor(mapping.algorithm.id)
                .validate(mapping.operation)
                .map(mapper::toFinding)
        }
    override fun run(request: UtilityRequest): UtilityResult {
        val mapped = when (val mapping = mapper.map(request)) {
            is CryptoMapping.Invalid -> throw IllegalArgumentException(mapping.findings.joinToString("; ") { it.reason })
            is CryptoMapping.Mapped -> mapping
        }
        val outcome = await(engine.submit(mapped.operation), request.cancellation, mapped.algorithm.id)
        return CryptoResultMapper.toResult(tool, mapped, outcome, request.charset)
    }
    override fun supportsStreaming(): Boolean =
        algorithms.any { registry.providerFor(it.id).streamingSupported(it.id) }
    override fun keyFieldContext(optionKey: String, values: Map<String, String>): KeyFieldContext {
        val id = values[CryptoOptionKeys.ALGORITHM]?.trim() ?: CryptoDescriptorFactory.defaultAlgorithm(tool, algorithms).id
        val algorithm = algorithms.firstOrNull { it.id == id }
        val direction = values[CryptoOptionKeys.DIRECTION]?.trim()
            ?.let { value -> OperationDirection.entries.firstOrNull { it.name == value } }
            ?: OperationDirection.FORWARD
        return KeyFieldContext.forAlgorithm(algorithm, direction)
    }
    private fun await(execution: Execution, cancellation: CancellationToken, algorithmId: String): ExecutionOutcome {
        var outcome: ExecutionOutcome? = null
        while (outcome == null) {
            if (cancellation.cancelled) {
                engine.cancel(execution.id)
                throw CryptoOperationCancelled(algorithmId)
            }
            outcome = try {
                execution.outcome.get(POLL_INTERVAL_MILLIS, TimeUnit.MILLISECONDS)
            } catch (pending: TimeoutException) {
                null
            } catch (interrupted: InterruptedException) {
                engine.cancel(execution.id)
                throw CryptoOperationCancelled(algorithmId)
            }
        }
        return outcome
    }
    private companion object {
        const val POLL_INTERVAL_MILLIS = 25L
        val defaultKeyLoader: () -> KeyLoader = { KeyLoader() }
    }
}
