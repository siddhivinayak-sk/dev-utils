package com.sk.cryptoutils.crypto.password

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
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

class PasswordHashOperationProvider : OperationProvider {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    override val category: OperationCategory = OperationCategory.PASSWORD_HASH

    override fun algorithms(): List<AlgorithmDescriptor> = PasswordHashAlgorithms.descriptors()

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        if (request.direction == OperationDirection.REVERSE) {
            if (request.expectedValue == null) {
                findings.add(
                    ValidationFinding("expectedValue", "An encoded password hash is required to verify")
                )
            }
            return findings
        }
        val algorithm = PasswordHashAlgorithms.find(request.algorithmId)
        if (algorithm == null) {
            findings.add(
                ValidationFinding(
                    "algorithmId",
                    "Unknown password hash algorithm '${request.algorithmId}'"
                )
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
        if (request.cancellation.cancelled) {
            return OperationResult(ByteArray(0), Outcome.CANCELLED)
        }
        return if (request.direction == OperationDirection.REVERSE) {
            executeVerify(request)
        } else {
            executeHash(request)
        }
    }

    private fun executeHash(request: OperationRequest): OperationResult {
        val algorithm = PasswordHashAlgorithms.find(request.algorithmId)!!
        val encoded = try {
            algorithm.hash(request.input, request.parameters, SecureRandomFactory.shared())
        } catch (error: Exception) {
            return OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                details = mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
        request.progress.report(100)
        val output = encoded.toByteArray(Charsets.UTF_8)
        return OperationResult(
            output,
            Outcome.SUCCEEDED,
            details = mapOf(
                "algorithm" to algorithm.id,
                "outputBytes" to output.size.toString()
            ),
            warnings = legacyWarnings(algorithm) + algorithm.owaspWarnings(request.parameters)
        )
    }

    private fun executeVerify(request: OperationRequest): OperationResult {
        val encoded = String(request.expectedValue!!, Charsets.UTF_8).trim()
        val algorithm = PasswordHashAlgorithms.detect(encoded)
            ?: return OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                details = mapOf("error" to "Unrecognised password hash format")
            )
        val matched = try {
            algorithm.verify(request.input, encoded)
        } catch (error: Exception) {
            return OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                details = mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
        request.progress.report(100)
        return OperationResult(
            ByteArray(0),
            if (matched) Outcome.SUCCEEDED else Outcome.INTEGRITY_FAILURE,
            details = mapOf(
                "algorithm" to algorithm.id,
                "result" to if (matched) "Match" else "Mismatch"
            ),
            warnings = legacyWarnings(algorithm)
        )
    }

    private fun validateParameters(
        algorithm: PasswordHashAlgorithm,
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
            when (definition.kind) {
                ParameterKind.INTEGER -> validateInteger(definition.name, value, definition.minimum, definition.maximum, definition.displayName, findings)
                ParameterKind.CHOICE -> validateChoice(definition.name, value, definition.choices, definition.displayName, findings)
                else -> Unit
            }
        }
        if (algorithm.id == PasswordHashAlgorithms.SCRYPT_ID) {
            validateScryptCost(parameters, findings)
        }
    }

    private fun validateInteger(
        name: String,
        value: ParameterValue,
        minimum: Long?,
        maximum: Long?,
        displayName: String,
        findings: MutableList<ValidationFinding>
    ) {
        val number = (value as? ParameterValue.Integer)?.value
        if (number == null) {
            findings.add(ValidationFinding(name, "$displayName must be an integer"))
            return
        }
        if ((minimum != null && number < minimum) || (maximum != null && number > maximum)) {
            findings.add(
                ValidationFinding(name, "$displayName must be between ${minimum ?: 0} and ${maximum ?: Long.MAX_VALUE}")
            )
        }
    }

    private fun validateChoice(
        name: String,
        value: ParameterValue,
        choices: List<String>,
        displayName: String,
        findings: MutableList<ValidationFinding>
    ) {
        val choice = (value as? ParameterValue.Choice)?.value
        if (choice == null || (choices.isNotEmpty() && choice !in choices)) {
            findings.add(ValidationFinding(name, "$displayName must be one of $choices", choices))
        }
    }

    private fun validateScryptCost(
        parameters: ParameterValues,
        findings: MutableList<ValidationFinding>
    ) {
        val costN = parameters.integerValue(PasswordHashAlgorithms.PARAM_SCRYPT_N) ?: return
        if (costN <= 1 || (costN and (costN - 1)) != 0L) {
            findings.add(
                ValidationFinding(
                    PasswordHashAlgorithms.PARAM_SCRYPT_N,
                    "scrypt cost (N) must be a power of two greater than one"
                )
            )
        }
    }

    private fun legacyWarnings(algorithm: PasswordHashAlgorithm): List<String> =
        if (algorithm.securityStatus == SecurityStatus.SECURE) {
            emptyList()
        } else {
            listOf(
                "${algorithm.displayName} is ${algorithm.securityStatus.name.lowercase()} " +
                    "and should be avoided for new systems"
            )
        }
}
