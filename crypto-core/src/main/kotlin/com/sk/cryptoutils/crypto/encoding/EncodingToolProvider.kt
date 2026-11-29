package com.sk.cryptoutils.crypto.encoding

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding

class EncodingToolProvider : OperationProvider {

    override val category: OperationCategory = OperationCategory.ENCODING

    override fun algorithms(): List<AlgorithmDescriptor> =
        listOf(convertDescriptor(), chainDescriptor(), autoDetectDescriptor())

    override fun validate(request: OperationRequest): List<ValidationFinding> =
        when (request.algorithmId) {
            CONVERT -> validateConvert(request)
            CHAIN -> validateChain(request)
            AUTO_DETECT -> emptyList()
            else -> listOf(ValidationFinding(ALGORITHM_FIELD, "unknown encoding operation ${request.algorithmId}"))
        }

    override fun execute(request: OperationRequest): OperationResult =
        when (request.algorithmId) {
            CONVERT -> executeConvert(request)
            CHAIN -> executeChain(request)
            AUTO_DETECT -> executeAutoDetect(request)
            else -> failure("unknown encoding operation ${request.algorithmId}")
        }

    override fun streamingSupported(algorithmId: String): Boolean = false

    private fun validateConvert(request: OperationRequest): List<ValidationFinding> {
        val schemeName = request.parameters.choiceValue(SCHEME_PARAM)
            ?: return listOf(ValidationFinding(SCHEME_PARAM, "an encoding must be selected", schemeNames()))
        if (EncodingOperations.schemeForName(schemeName) == null) {
            return listOf(ValidationFinding(SCHEME_PARAM, "unknown encoding $schemeName", schemeNames()))
        }
        return emptyList()
    }

    private fun validateChain(request: OperationRequest): List<ValidationFinding> {
        val specification = request.parameters.textValue(STEPS_PARAM)
            ?: return listOf(ValidationFinding(STEPS_PARAM, "at least one step is required"))
        return when (val parsed = EncodingOperations.parseChain(specification)) {
            is EncodingOperations.ChainParse.Parsed ->
                if (parsed.steps.isEmpty()) {
                    listOf(ValidationFinding(STEPS_PARAM, "at least one step is required"))
                } else {
                    emptyList()
                }

            is EncodingOperations.ChainParse.Invalid ->
                listOf(ValidationFinding(STEPS_PARAM, "${parsed.reason} at position ${parsed.position}"))
        }
    }

    private fun executeConvert(request: OperationRequest): OperationResult {
        val schemeName = request.parameters.choiceValue(SCHEME_PARAM)
            ?: return failure("an encoding must be selected")
        val scheme = EncodingOperations.schemeForName(schemeName)
            ?: return failure("unknown encoding $schemeName")
        return if (request.direction == OperationDirection.FORWARD) {
            val text = EncodingCodec.encode(request.input, scheme)
            OperationResult(
                output = text.toByteArray(Charsets.UTF_8),
                outcome = Outcome.SUCCEEDED,
                details = mapOf("operation" to "encode", "encoding" to scheme.displayName)
            )
        } else {
            val text = String(request.input, Charsets.UTF_8)
            when (val decoded = EncodingCodec.decode(text, scheme)) {
                is DecodeResult.Success ->
                    OperationResult(
                        output = decoded.bytes,
                        outcome = Outcome.SUCCEEDED,
                        details = mapOf("operation" to "decode", "encoding" to scheme.displayName)
                    )

                is DecodeResult.Failure -> decodeFailure(scheme, decoded.error)
            }
        }
    }

    private fun executeChain(request: OperationRequest): OperationResult {
        val specification = request.parameters.textValue(STEPS_PARAM)
            ?: return failure("at least one step is required")
        val steps = when (val parsed = EncodingOperations.parseChain(specification)) {
            is EncodingOperations.ChainParse.Parsed -> parsed.steps
            is EncodingOperations.ChainParse.Invalid ->
                return failure("${parsed.reason} at position ${parsed.position}")
        }
        if (steps.isEmpty()) {
            return failure("at least one step is required")
        }
        return when (val outcome = EncodingOperations.runChain(request.input, steps)) {
            is EncodingOperations.ChainOutcome.Completed ->
                OperationResult(
                    output = outcome.output,
                    outcome = Outcome.SUCCEEDED,
                    details = stepDetails(outcome.steps) + ("steps" to outcome.steps.size.toString())
                )

            is EncodingOperations.ChainOutcome.Failed ->
                OperationResult(
                    output = ByteArray(0),
                    outcome = Outcome.FAILED,
                    details = stepDetails(outcome.completedSteps) +
                        mapOf(
                            "failedStep" to (outcome.failedStepIndex + 1).toString(),
                            "failedEncoding" to outcome.scheme.displayName,
                            "invalidPosition" to outcome.error.position.toString(),
                            "reason" to outcome.error.reason
                        )
                )
        }
    }

    private fun executeAutoDetect(request: OperationRequest): OperationResult {
        val text = String(request.input, Charsets.UTF_8)
        val candidates = EncodingOperations.autoDetect(text)
        val listing = candidates.mapIndexed { index, candidate ->
            "${index + 1}. ${candidate.scheme.displayName} (${candidate.rule})"
        }
        val details = candidates.mapIndexed { index, candidate ->
            "candidate.${index + 1}" to "${candidate.scheme.displayName}: ${candidate.rule}"
        }.toMap() + ("matches" to candidates.size.toString())
        return OperationResult(
            output = listing.joinToString("\n").toByteArray(Charsets.UTF_8),
            outcome = Outcome.SUCCEEDED,
            details = details
        )
    }

    private fun stepDetails(steps: List<EncodingOperations.ChainStepResult>): Map<String, String> =
        steps.associate { step ->
            "step.${step.index + 1}" to
                "${step.direction} ${step.scheme.displayName}: ${step.outputText}"
        }

    private fun decodeFailure(scheme: EncodingScheme, error: InvalidCharacter): OperationResult =
        OperationResult(
            output = ByteArray(0),
            outcome = Outcome.FAILED,
            details = mapOf(
                "operation" to "decode",
                "encoding" to scheme.displayName,
                "invalidPosition" to error.position.toString(),
                "reason" to error.reason
            )
        )

    private fun failure(reason: String): OperationResult =
        OperationResult(ByteArray(0), Outcome.FAILED, mapOf("reason" to reason))

    private fun schemeNames(): List<String> = EncodingScheme.entries.map { it.name }

    private fun convertDescriptor(): AlgorithmDescriptor =
        AlgorithmDescriptor(
            id = CONVERT,
            displayName = "Convert",
            category = OperationCategory.ENCODING,
            standardReference = "RFC 4648, RFC 3986, RFC 2045",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema(
                listOf(
                    ParameterDefinition(
                        name = SCHEME_PARAM,
                        displayName = "Encoding",
                        kind = ParameterKind.CHOICE,
                        required = true,
                        defaultValue = ParameterValue.Choice(EncodingScheme.BASE64.name),
                        choices = schemeNames(),
                        description = "The encoding to apply when encoding or decoding"
                    )
                )
            ),
            supportsDirection = true
        )

    private fun chainDescriptor(): AlgorithmDescriptor =
        AlgorithmDescriptor(
            id = CHAIN,
            displayName = "Chain",
            category = OperationCategory.ENCODING,
            standardReference = "RFC 4648, RFC 3986, RFC 2045",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema(
                listOf(
                    ParameterDefinition(
                        name = STEPS_PARAM,
                        displayName = "Steps",
                        kind = ParameterKind.TEXT,
                        required = true,
                        description = "Ordered steps written as direction:encoding, for example encode:BASE64, decode:HEX"
                    )
                )
            ),
            supportsDirection = false
        )

    private fun autoDetectDescriptor(): AlgorithmDescriptor =
        AlgorithmDescriptor(
            id = AUTO_DETECT,
            displayName = "Auto Detect",
            category = OperationCategory.ENCODING,
            standardReference = "RFC 4648, RFC 3986, RFC 2045",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema.EMPTY,
            supportsDirection = false
        )

    companion object {
        const val CONVERT = "convert"
        const val CHAIN = "chain"
        const val AUTO_DETECT = "auto-detect"
        private const val SCHEME_PARAM = "scheme"
        private const val STEPS_PARAM = "steps"
        private const val ALGORITHM_FIELD = "algorithm"
    }
}
