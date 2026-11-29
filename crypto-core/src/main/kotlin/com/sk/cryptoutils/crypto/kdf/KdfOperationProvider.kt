package com.sk.cryptoutils.crypto.kdf

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding

class KdfOperationProvider : OperationProvider {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    override val category: OperationCategory = OperationCategory.KDF

    override fun algorithms(): List<AlgorithmDescriptor> = KdfAlgorithms.descriptors()

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        val algorithm = KdfAlgorithms.find(request.algorithmId)
        if (algorithm == null) {
            findings.add(
                ValidationFinding("algorithmId", "Unknown KDF algorithm '${request.algorithmId}'")
            )
            return findings
        }
        validateParameters(algorithm, request.parameters, findings)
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
        val algorithm = KdfAlgorithms.find(request.algorithmId)!!
        if (request.cancellation.cancelled) {
            return OperationResult(ByteArray(0), Outcome.CANCELLED)
        }
        val suppliedSalt = request.parameters.bytesValue(KdfAlgorithms.PARAM_SALT)?.value
        val generatedSalt = if (algorithm.saltRequired && suppliedSalt == null) {
            ByteArray(KdfAlgorithms.GENERATED_SALT_BYTES).also { SecureRandomFactory.shared().nextBytes(it) }
        } else {
            null
        }
        val parameters = generatedSalt?.let { withSalt(request.parameters, it) } ?: request.parameters
        val derived = try {
            algorithm.derive(request.input, parameters)
        } catch (error: Exception) {
            return OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                details = mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
        request.progress.report(100)
        val details = linkedMapOf(
            "algorithm" to algorithm.id,
            "outputBytes" to derived.size.toString()
        )
        val salt = generatedSalt ?: suppliedSalt
        if (salt != null) {
            details[DETAIL_SALT] = toHex(salt)
            details[DETAIL_LAYOUT] = SALT_LAYOUT
        }
        if (generatedSalt != null) details[DETAIL_GENERATED] = DETAIL_SALT
        return OperationResult(derived, Outcome.SUCCEEDED, details, warningsFor(algorithm))
    }

    private fun withSalt(parameters: ParameterValues, salt: ByteArray): ParameterValues =
        ParameterValues(parameters.values + (KdfAlgorithms.PARAM_SALT to ParameterValue.Bytes(salt, DataEncoding.HEX)))

    private fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun validateParameters(
        algorithm: KdfAlgorithm,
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
                    continue
                }
                val minimum = definition.minimum
                val maximum = definition.maximum
                if ((minimum != null && number < minimum) ||
                    (maximum != null && number > maximum)
                ) {
                    findings.add(
                        ValidationFinding(
                            definition.name,
                            "${definition.displayName} must be between " +
                                "${minimum ?: 1} and ${maximum ?: algorithm.maxOutputBytes}"
                        )
                    )
                }
            }
        }
    }

    private fun warningsFor(algorithm: KdfAlgorithm): List<String> =
        if (algorithm.securityStatus == SecurityStatus.SECURE) {
            emptyList()
        } else {
            listOf(
                "${algorithm.displayName} is ${algorithm.securityStatus.name.lowercase()} " +
                    "and should be avoided for new systems"
            )
        }

    companion object {
        const val DETAIL_SALT = "salt"
        const val DETAIL_GENERATED = "generated"
        const val DETAIL_LAYOUT = "layout"
        const val SALT_LAYOUT = "derived key only; the salt is shown in Details and is needed to derive the same key again"
    }
}
