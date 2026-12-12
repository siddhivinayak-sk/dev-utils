package com.sk.devutils.util.crypto
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.jose.JwkProvider
import com.sk.devutils.util.spi.FileLoad
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityOption
internal object CryptoDescriptorFactory {
    const val ENCODING_LABEL_PREFIX = "crypto.encoding.value"
    const val KEY_ROWS = 6
    private val SECRET_KEY_KINDS = setOf(KeyKind.SYMMETRIC, KeyKind.PASSWORD)
    val SECRET_PARAMETERS: Set<String> = setOf("password", "outputPassword")
    fun describe(tool: CryptoToolSpec, algorithms: List<AlgorithmDescriptor>): UtilityDescriptor =
        UtilityDescriptor(
            id = tool.id,
            displayName = tool.displayName,
            category = UtilityCategory.CRYPTO,
            summary = tool.summary,
            inputKind = tool.inputKind,
            options = optionsFor(tool, algorithms),
            syntaxStyle = tool.textSyntax,
            isSecurityTool = tool.securityTool,
            sensitiveInput = tool.sensitiveInput,
            listed = tool.listed,
            actionOption = CryptoOptionKeys.DIRECTION.takeIf { algorithms.any { it.supportsDirection } },
            autoRunWhen = if (algorithms.any { it.id == JwkProvider.RSA_CHECK }) {
                OptionCondition.Not(OptionCondition.Equals(CryptoOptionKeys.ALGORITHM, JwkProvider.RSA_CHECK, JwkProvider.EC_CHECK, JwkProvider.DSA_CHECK))
            } else null
        )
    fun defaultAlgorithm(tool: CryptoToolSpec, algorithms: List<AlgorithmDescriptor>): AlgorithmDescriptor =
        algorithms.firstOrNull { it.id == tool.preferredAlgorithmId }
            ?: algorithms.firstOrNull { it.securityStatus == SecurityStatus.SECURE }
            ?: algorithms.first()
    fun mergedParameters(algorithms: List<AlgorithmDescriptor>): List<ParameterDefinition> {
        val merged = LinkedHashMap<String, ParameterDefinition>()
        for (algorithm in algorithms) {
            for (definition in algorithm.parameterSchema.definitions) {
                merged.putIfAbsent(definition.name, definition)
            }
        }
        return merged.values.toList()
    }
    fun algorithmCondition(
        algorithms: List<AlgorithmDescriptor>,
        predicate: (AlgorithmDescriptor) -> Boolean
    ): OptionCondition? {
        val ids = algorithms.filter(predicate).mapTo(LinkedHashSet()) { it.id }
        return if (ids.size == algorithms.size) null else OptionCondition.Equals(CryptoOptionKeys.ALGORITHM, ids)
    }
    fun usesKey(algorithm: AlgorithmDescriptor): Boolean =
        algorithm.keyRequirement.keyKind != KeyKind.NONE || algorithm.keyRequirement.keyRequired
    fun isKeyed(algorithms: List<AlgorithmDescriptor>, requestedId: String?): Boolean {
        val algorithm = algorithms.firstOrNull { it.id == requestedId?.trim() } ?: algorithms.firstOrNull() ?: return false
        val kind = algorithm.keyRequirement.keyKind
        return usesKey(algorithm) && (kind in SECRET_KEY_KINDS || kind == KeyKind.NONE)
    }
    fun usesKeyPassword(algorithm: AlgorithmDescriptor): Boolean =
        usesKey(algorithm) && algorithm.keyRequirement.keyKind !in SECRET_KEY_KINDS
    fun definesParameter(algorithm: AlgorithmDescriptor, name: String, kind: ParameterKind? = null): Boolean =
        algorithm.parameterSchema.definition(name)?.let { kind == null || it.kind == kind } ?: false
    private fun optionsFor(tool: CryptoToolSpec, algorithms: List<AlgorithmDescriptor>): List<UtilityOption> {
        val options = mutableListOf<UtilityOption>()
        options += UtilityOption.Choice(
            CryptoOptionKeys.ALGORITHM,
            "Algorithm",
            algorithms.map { it.id },
            defaultAlgorithm(tool, algorithms).id,
            rawLabels = true
        )
        if (algorithms.any { it.supportsDirection }) {
            options += UtilityOption.Choice(
                CryptoOptionKeys.DIRECTION,
                "Direction",
                OperationDirection.entries.map { it.name },
                OperationDirection.FORWARD.name,
                visibleWhen = algorithmCondition(algorithms) { it.supportsDirection },
                valueLabelPrefix = CryptoDirectionLabels.keyPrefix(tool.category)
            )
        }
        if (tool.inputKind != InputKind.NONE) {
            options += encodingChoice(CryptoOptionKeys.INPUT_ENCODING, "Input encoding", CryptoTextEncoding.AUTO)
        }
        options += encodingChoice(CryptoOptionKeys.OUTPUT_ENCODING, "Output encoding", CryptoTextEncoding.AUTO)
        options += keyOptions(algorithms)
        tool.additionalDataEncoding?.let {
            options += UtilityOption.TextField(CryptoOptionKeys.ADDITIONAL_DATA, "Additional data", "", false)
            options += encodingChoice(CryptoOptionKeys.ADDITIONAL_DATA_ENCODING, "Additional data encoding", it)
        }
        tool.expectedEncoding?.let {
            options += UtilityOption.TextField(CryptoOptionKeys.EXPECTED_VALUE, "Expected value", "", false)
            options += encodingChoice(CryptoOptionKeys.EXPECTED_ENCODING, "Expected value encoding", it)
        }
        val parameters = mergedParameters(algorithms)
        parameters.mapTo(options) { definition ->
            val algorithmCondition = algorithmCondition(algorithms) { definesParameter(it, definition.name) }
            parameterOption(definition, withDirection(algorithmCondition, definition.direction))
        }
        val bytesParameters = algorithms
            .flatMap { algorithm -> algorithm.parameterSchema.definitions.filter { it.kind == ParameterKind.BYTES } }
            .map { it.name }
            .distinct()
        if (bytesParameters.isNotEmpty()) {
            options += encodingChoice(
                CryptoOptionKeys.BYTES_ENCODING,
                "Byte parameter encoding",
                CryptoTextEncoding.HEX,
                bytesCondition(algorithms, bytesParameters)
            )
        }
        return options
    }
    private fun withDirection(condition: OptionCondition?, direction: OperationDirection?): OptionCondition? {
        val directionCondition = direction?.let { OptionCondition.Equals(CryptoOptionKeys.DIRECTION, it.name) } ?: return condition
        return if (condition == null) directionCondition else OptionCondition.All(condition, directionCondition)
    }

    private fun bytesCondition(algorithms: List<AlgorithmDescriptor>, names: List<String>): OptionCondition? {
        val conditions = names.map { name -> algorithmCondition(algorithms) { definesParameter(it, name, ParameterKind.BYTES) } }
        if (conditions.any { it == null }) {
            return null
        }
        val distinct = conditions.filterNotNull().distinct()
        return distinct.singleOrNull() ?: OptionCondition.Any(distinct)
    }
    private fun keyOptions(algorithms: List<AlgorithmDescriptor>): List<UtilityOption> {
        val keyed = algorithms.filter(::usesKey)
        if (keyed.isEmpty()) {
            return emptyList()
        }
        val keyCondition = algorithmCondition(algorithms, ::usesKey)
        val options = mutableListOf<UtilityOption>(
            UtilityOption.TextField(
                CryptoOptionKeys.KEY,
                "Key",
                "",
                keyed.all { it.keyRequirement.alwaysRequired },
                secret = true,
                rows = KEY_ROWS,
                fileLoad = FileLoad.KEY,
                visibleWhen = keyCondition
            ),
            encodingChoice(CryptoOptionKeys.KEY_ENCODING, "Key encoding", CryptoTextEncoding.AUTO, keyCondition)
        )
        if (algorithms.any(::usesKeyPassword)) {
            options += UtilityOption.TextField(
                CryptoOptionKeys.KEY_PASSWORD,
                "Key password",
                "",
                false,
                secret = true,
                visibleWhen = algorithmCondition(algorithms, ::usesKeyPassword)
            )
        }
        return options
    }
    private fun encodingChoice(
        key: String,
        label: String,
        default: CryptoTextEncoding,
        visibleWhen: OptionCondition? = null
    ): UtilityOption.Choice {
        val values = if (default == CryptoTextEncoding.AUTO) CryptoTextEncoding.names else CryptoTextEncoding.explicitNames
        return UtilityOption.Choice(
            key,
            label,
            values,
            default.name,
            visibleWhen = visibleWhen,
            valueLabelPrefix = ENCODING_LABEL_PREFIX
        )
    }
    private fun parameterOption(definition: ParameterDefinition, visibleWhen: OptionCondition?): UtilityOption {
        val key = CryptoOptionKeys.parameterKey(definition.name)
        val label = definition.displayName
        val fallback = definition.defaultValue
        return when (definition.kind) {
            ParameterKind.CHOICE -> choiceOption(key, label, definition, visibleWhen)
            ParameterKind.BOOLEAN ->
                UtilityOption.Toggle(key, label, (fallback as? ParameterValue.Bool)?.value ?: false, visibleWhen)
            ParameterKind.INTEGER -> integerOption(key, label, definition, visibleWhen)
            ParameterKind.TEXT, ParameterKind.BYTES -> UtilityOption.TextField(
                key,
                label,
                defaultText(fallback),
                false,
                secret = definition.kind == ParameterKind.TEXT && definition.name in SECRET_PARAMETERS,
                visibleWhen = visibleWhen
            )
        }
    }
    private fun choiceOption(
        key: String,
        label: String,
        definition: ParameterDefinition,
        visibleWhen: OptionCondition?
    ): UtilityOption {
        val fallback = definition.defaultValue
        val defaultChoice = defaultText(fallback).ifEmpty { null }
        if (definition.choices.isEmpty() || (defaultChoice == null && !definition.required)) {
            return UtilityOption.TextField(key, label, defaultChoice.orEmpty(), false, visibleWhen = visibleWhen)
        }
        return UtilityOption.Choice(
            key,
            label,
            definition.choices,
            defaultChoice ?: definition.choices.first(),
            visibleWhen = visibleWhen,
            rawLabels = true
        )
    }
    private fun integerOption(
        key: String,
        label: String,
        definition: ParameterDefinition,
        visibleWhen: OptionCondition?
    ): UtilityOption {
        val fallback = (definition.defaultValue as? ParameterValue.Integer)?.value
        val minimum = definition.minimum
        val maximum = definition.maximum
        val fitsIntRange = fallback != null && minimum != null && maximum != null &&
            minimum >= Int.MIN_VALUE && maximum <= Int.MAX_VALUE && fallback in minimum..maximum
        if (!fitsIntRange) {
            return UtilityOption.TextField(key, label, fallback?.toString().orEmpty(), false, visibleWhen = visibleWhen)
        }
        return UtilityOption.IntRange(key, label, minimum.toInt(), maximum.toInt(), fallback.toInt(), visibleWhen)
    }
    private fun defaultText(fallback: ParameterValue?): String = when (fallback) {
        is ParameterValue.Text -> fallback.value
        is ParameterValue.Choice -> fallback.value
        is ParameterValue.Integer -> fallback.value.toString()
        is ParameterValue.Bool -> fallback.value.toString()
        is ParameterValue.Bytes -> CryptoTextEncoding.HEX.encode(fallback.value, Charsets.US_ASCII).toString(Charsets.US_ASCII)
        null -> ""
    }
}
