package com.sk.cryptoutils.crypto.mac

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding

class MacOperationProvider : OperationProvider {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    override val category: OperationCategory = OperationCategory.MAC

    override fun algorithms(): List<AlgorithmDescriptor> = MacAlgorithms.descriptors()

    override fun streamingSupported(algorithmId: String): Boolean =
        MacAlgorithms.find(algorithmId) != null

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        val algorithm = MacAlgorithms.find(request.algorithmId)
        if (algorithm == null) {
            findings.add(
                ValidationFinding("algorithmId", "Unknown MAC algorithm '${request.algorithmId}'")
            )
            return findings
        }
        val keyBytes = symmetricKeyBytes(request.keyMaterial)
        if (keyBytes == null) {
            findings.add(
                ValidationFinding(
                    "keyMaterial",
                    "A symmetric key is required for ${algorithm.displayName}"
                )
            )
        } else {
            validateKeyLength(algorithm, keyBytes, findings)
        }
        validateParameters(algorithm, request.parameters, findings)
        if (request.direction == OperationDirection.REVERSE && request.expectedValue == null) {
            findings.add(
                ValidationFinding("expectedValue", "An expected MAC is required to verify")
            )
        }
        return findings
    }

    override fun execute(request: OperationRequest): OperationResult {
        val findings = validate(request)
        if (findings.isNotEmpty()) {
            return OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                details = findings.associate { it.field to it.reason }
            )
        }
        val algorithm = MacAlgorithms.find(request.algorithmId)!!
        val keyBytes = (request.keyMaterial as KeyMaterial.Symmetric).secret.bytes
        val computation = try {
            algorithm.create(keyBytes, request.parameters)
        } catch (error: Exception) {
            return OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                details = mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
        if (!feedInput(computation, request)) {
            return OperationResult(ByteArray(0), Outcome.CANCELLED)
        }
        val computed = computation.finish()
        val warnings = warningsFor(algorithm)
        if (request.direction == OperationDirection.REVERSE) {
            val expected = request.expectedValue ?: ByteArray(0)
            val valid = constantTimeEquals(computed, expected)
            return OperationResult(
                computed,
                if (valid) Outcome.SUCCEEDED else Outcome.INTEGRITY_FAILURE,
                details = mapOf(
                    "algorithm" to algorithm.id,
                    "result" to if (valid) "Valid" else "Invalid",
                    "macBytes" to computed.size.toString()
                ),
                warnings = warnings
            )
        }
        return OperationResult(
            computed,
            Outcome.SUCCEEDED,
            details = mapOf(
                "algorithm" to algorithm.id,
                "macBytes" to computed.size.toString()
            ),
            warnings = warnings
        )
    }

    private fun symmetricKeyBytes(material: KeyMaterial?): ByteArray? =
        (material as? KeyMaterial.Symmetric)?.secret?.bytes

    private fun validateKeyLength(
        algorithm: MacAlgorithm,
        keyBytes: ByteArray,
        findings: MutableList<ValidationFinding>
    ) {
        val allowed = algorithm.keyRequirement.allowedBitLengths
        if (allowed.isNotEmpty()) {
            val bits = keyBytes.size * 8
            if (bits !in allowed) {
                findings.add(
                    ValidationFinding(
                        "keyMaterial",
                        "Key length $bits bits is not valid for ${algorithm.displayName}",
                        allowed.map { "$it bits" }
                    )
                )
            }
        }
        if (algorithm.id == MacAlgorithms.BLAKE2B_MAC_ID &&
            (keyBytes.isEmpty() || keyBytes.size > 64)
        ) {
            findings.add(
                ValidationFinding("keyMaterial", "Keyed BLAKE2b requires a key of 1 to 64 bytes")
            )
        }
    }

    private fun validateParameters(
        algorithm: MacAlgorithm,
        parameters: ParameterValues,
        findings: MutableList<ValidationFinding>
    ) {
        for (definition in algorithm.parameterSchema.definitions) {
            val value = parameters[definition.name]
            if (value == null) {
                if (definition.required) {
                    findings.add(
                        ValidationFinding(definition.name, "${definition.displayName} is required")
                    )
                }
                continue
            }
            if (definition.kind == ParameterKind.INTEGER) {
                val number = (value as? ParameterValue.Integer)?.value
                if (number == null) {
                    findings.add(
                        ValidationFinding(
                            definition.name,
                            "${definition.displayName} must be an integer"
                        )
                    )
                } else {
                    val minimum = definition.minimum
                    val maximum = definition.maximum
                    if ((minimum != null && number < minimum) ||
                        (maximum != null && number > maximum)
                    ) {
                        findings.add(
                            ValidationFinding(
                                definition.name,
                                "${definition.displayName} must be between $minimum and $maximum"
                            )
                        )
                    }
                }
            }
        }
    }

    private fun feedInput(computation: MacComputation, request: OperationRequest): Boolean {
        val input = request.input
        if (input.isEmpty()) {
            request.progress.report(100)
            return !request.cancellation.cancelled
        }
        var offset = 0
        while (offset < input.size) {
            if (request.cancellation.cancelled) {
                return false
            }
            val length = minOf(CHUNK_SIZE, input.size - offset)
            computation.update(input, offset, length)
            offset += length
            request.progress.report((offset.toLong() * 100 / input.size).toInt())
        }
        return !request.cancellation.cancelled
    }

    private fun warningsFor(algorithm: MacAlgorithm): List<String> =
        if (algorithm.securityStatus == SecurityStatus.SECURE) {
            emptyList()
        } else {
            listOf(
                "${algorithm.displayName} is ${algorithm.securityStatus.name.lowercase()} " +
                    "and should be avoided for new systems"
            )
        }

    private fun constantTimeEquals(left: ByteArray, right: ByteArray): Boolean {
        var difference = left.size xor right.size
        val length = maxOf(left.size, right.size)
        for (index in 0 until length) {
            val leftByte = if (index < left.size) left[index].toInt() else 0
            val rightByte = if (index < right.size) right[index].toInt() else 0
            difference = difference or (leftByte xor rightByte)
        }
        return difference == 0
    }

    private companion object {
        const val CHUNK_SIZE = 65536
    }
}
