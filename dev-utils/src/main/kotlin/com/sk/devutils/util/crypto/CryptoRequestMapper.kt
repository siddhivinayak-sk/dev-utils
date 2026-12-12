package com.sk.devutils.util.crypto
import com.sk.cryptoutils.crypto.key.FormatAttempt
import com.sk.cryptoutils.crypto.key.InteractionKind
import com.sk.cryptoutils.crypto.key.KeyLoadHints
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.key.PemBlockType
import com.sk.cryptoutils.crypto.jose.JwkProvider
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.charset.Charset
import java.util.Locale
internal sealed interface CryptoMapping {
    data class Mapped(
        val operation: OperationRequest,
        val algorithm: AlgorithmDescriptor,
        val outputEncoding: CryptoTextEncoding
    ) : CryptoMapping
    data class Invalid(val findings: List<UtilityFinding>) : CryptoMapping
}
internal class CryptoRequestMapper(
    private val tool: CryptoToolSpec,
    private val algorithms: List<AlgorithmDescriptor>,
    private val keyLoader: () -> KeyLoader
) {
    private val algorithmsById = algorithms.associateBy { it.id }
    private val defaultAlgorithm = CryptoDescriptorFactory.defaultAlgorithm(tool, algorithms)
    private val parameterNames = CryptoDescriptorFactory.mergedParameters(algorithms).map { it.name }.toSet()
    fun map(request: UtilityRequest): CryptoMapping {
        val findings = mutableListOf<UtilityFinding>()
        val options = request.options
        val algorithm = resolveAlgorithm(options, findings) ?: return CryptoMapping.Invalid(findings)
        val direction = resolveDirection(algorithm, options, findings)
        val outputEncoding = encodingOption(options, CryptoOptionKeys.OUTPUT_ENCODING, CryptoTextEncoding.AUTO, findings)
        val input = resolveInput(request, direction, findings)
        val additionalData = tool.additionalDataEncoding?.let {
            optionalBytes(request, CryptoOptionKeys.ADDITIONAL_DATA, CryptoOptionKeys.ADDITIONAL_DATA_ENCODING, it, findings)
        }
        val expectedValue = tool.expectedEncoding?.let {
            optionalBytes(request, CryptoOptionKeys.EXPECTED_VALUE, CryptoOptionKeys.EXPECTED_ENCODING, it, findings)
        }
        val parameters = resolveParameters(algorithm, request, findings)
        val keyMaterial = resolveKey(algorithm, direction, request, findings)
        if (findings.isNotEmpty() || input == null || outputEncoding == null) {
            return CryptoMapping.Invalid(findings)
        }
        val operation = OperationRequest(
            algorithmId = algorithm.id,
            direction = direction,
            parameters = parameters,
            keyMaterial = keyMaterial,
            input = input,
            additionalData = additionalData,
            expectedValue = expectedValue,
            progress = request.progress,
            cancellation = request.cancellation
        )
        return CryptoMapping.Mapped(operation, algorithm, outputEncoding)
    }
    fun toFinding(finding: ValidationFinding): UtilityFinding {
        val optionKey = optionKeyFor(finding.field)
        val reason = if (optionKey == null && finding.field != INPUT_FIELD) "${finding.field}: ${finding.reason}" else finding.reason
        return UtilityFinding(optionKey, reason, finding.allowedValues, null)
    }
    private fun optionKeyFor(field: String): String? = when (field) {
        "algorithmId", CryptoOptionKeys.ALGORITHM -> CryptoOptionKeys.ALGORITHM
        "keyMaterial", CryptoOptionKeys.KEY -> CryptoOptionKeys.KEY
        CryptoOptionKeys.DIRECTION, CryptoOptionKeys.KEY_PASSWORD -> field
        CryptoOptionKeys.EXPECTED_VALUE -> CryptoOptionKeys.EXPECTED_VALUE.takeIf { tool.expectedEncoding != null }
        CryptoOptionKeys.ADDITIONAL_DATA -> CryptoOptionKeys.ADDITIONAL_DATA.takeIf { tool.additionalDataEncoding != null }
        else -> if (field in parameterNames) CryptoOptionKeys.parameterKey(field) else null
    }
    private fun resolveAlgorithm(options: Map<String, String>, findings: MutableList<UtilityFinding>): AlgorithmDescriptor? {
        val requested = options[CryptoOptionKeys.ALGORITHM]?.trim().orEmpty()
        if (requested.isEmpty()) {
            return defaultAlgorithm
        }
        val algorithm = algorithmsById[requested]
        if (algorithm == null) {
            findings += finding(CryptoOptionKeys.ALGORITHM, "Unknown algorithm '$requested'", algorithmsById.keys.toList())
        }
        return algorithm
    }
    private fun resolveDirection(
        algorithm: AlgorithmDescriptor,
        options: Map<String, String>,
        findings: MutableList<UtilityFinding>
    ): OperationDirection {
        val requested = options[CryptoOptionKeys.DIRECTION]?.trim().orEmpty()
        if (!algorithm.supportsDirection || requested.isEmpty()) {
            return OperationDirection.FORWARD
        }
        val normalized = requested.uppercase(Locale.ROOT)
        val direction = OperationDirection.entries.firstOrNull { it.name == normalized }
        if (direction == null) {
            findings += finding(CryptoOptionKeys.DIRECTION, "Unknown direction '$requested'", OperationDirection.entries.map { it.name })
            return OperationDirection.FORWARD
        }
        return direction
    }
    private fun encodingOption(
        options: Map<String, String>,
        key: String,
        default: CryptoTextEncoding,
        findings: MutableList<UtilityFinding>
    ): CryptoTextEncoding? {
        val requested = options[key]?.trim().orEmpty()
        if (requested.isEmpty()) {
            return default
        }
        val allowed = if (default == CryptoTextEncoding.AUTO) CryptoTextEncoding.entries else CryptoTextEncoding.explicit
        val encoding = CryptoTextEncoding.parse(requested)?.takeIf { it in allowed }
        if (encoding == null) {
            findings += finding(key, "Unsupported encoding '$requested'", allowed.map { it.name })
        }
        return encoding
    }
    private fun resolveInput(
        request: UtilityRequest,
        direction: OperationDirection,
        findings: MutableList<UtilityFinding>
    ): ByteArray? {
        if (tool.inputKind == InputKind.NONE) {
            return EMPTY_BYTES
        }
        val requested = encodingOption(request.options, CryptoOptionKeys.INPUT_ENCODING, CryptoTextEncoding.AUTO, findings)
            ?: return null
        val encoding = if (requested == CryptoTextEncoding.AUTO) {
            CryptoInputDetection.detect(tool, direction, request.input, request.charset)
        } else {
            requested
        }
        if (encoding == CryptoTextEncoding.RAW) {
            return request.input
        }
        val decoded = encoding.decode(String(request.input, request.charset), request.charset)
        if (decoded == null) {
            findings += finding(null, "The input is not valid ${encoding.name} text")
        }
        return decoded
    }
    private fun optionalBytes(
        request: UtilityRequest,
        valueKey: String,
        encodingKey: String,
        default: CryptoTextEncoding,
        findings: MutableList<UtilityFinding>
    ): ByteArray? {
        val text = request.options[valueKey]?.takeIf { it.isNotEmpty() } ?: return null
        val encoding = encodingOption(request.options, encodingKey, default, findings) ?: return null
        val decoded = encoding.decode(text, request.charset)
        if (decoded == null) {
            findings += finding(valueKey, "The value is not valid ${encoding.name} text")
        }
        return decoded
    }
    private fun resolveParameters(
        algorithm: AlgorithmDescriptor,
        request: UtilityRequest,
        findings: MutableList<UtilityFinding>
    ): ParameterValues {
        val definitions = algorithm.parameterSchema.definitions
        if (definitions.isEmpty()) {
            return ParameterValues.EMPTY
        }
        val bytesEncoding = if (definitions.any { it.kind == ParameterKind.BYTES }) {
            encodingOption(request.options, CryptoOptionKeys.BYTES_ENCODING, CryptoTextEncoding.HEX, findings)
        } else {
            CryptoTextEncoding.HEX
        }
        val resolved = LinkedHashMap<String, ParameterValue>()
        for (definition in definitions) {
            val key = CryptoOptionKeys.parameterKey(definition.name)
            val raw = request.options[key]
                ?.takeIf { if (definition.name == JwkProvider.OUTPUT_PASSWORD) it.isNotEmpty() else it.isNotBlank() }
                ?.takeUnless { untouchedSharedDefault(definition, it) }
            val value = if (raw == null) {
                definition.defaultValue ?: missingParameter(definition, key, findings)
            } else {
                convertParameter(definition, key, raw, bytesEncoding ?: CryptoTextEncoding.HEX, request.charset, findings)
            }
            value?.let { resolved[definition.name] = it }
        }
        return ParameterValues(resolved)
    }
    private fun untouchedSharedDefault(definition: ParameterDefinition, raw: String): Boolean {
        val own = definition.defaultValue ?: return false
        val shared = sharedDefaults[definition.name] ?: return false
        if (raw.trim() != shared || defaultText(own) == shared) return false
        val trimmed = raw.trim()
        val acceptable = when (definition.kind) {
            ParameterKind.INTEGER -> trimmed.toLongOrNull()?.let { inBounds(definition, it) } ?: false
            ParameterKind.CHOICE -> definition.choices.isEmpty() || trimmed in definition.choices
            else -> true
        }
        return !acceptable
    }

    private val sharedDefaults: Map<String, String> by lazy {
        CryptoDescriptorFactory.mergedParameters(algorithms)
            .mapNotNull { definition -> definition.defaultValue?.let { definition.name to defaultText(it) } }
            .toMap()
    }

    private fun defaultText(value: ParameterValue): String = when (value) {
        is ParameterValue.Text -> value.value
        is ParameterValue.Choice -> value.value
        is ParameterValue.Integer -> value.value.toString()
        is ParameterValue.Bool -> value.value.toString()
        is ParameterValue.Bytes -> CryptoTextEncoding.HEX.encode(value.value, Charsets.US_ASCII).toString(Charsets.US_ASCII)
    }

    private fun missingParameter(
        definition: ParameterDefinition,
        key: String,
        findings: MutableList<UtilityFinding>
    ): ParameterValue? {
        if (definition.required) {
            findings += finding(key, "${definition.displayName} is required", definition.choices)
        }
        return null
    }
    private fun convertParameter(
        definition: ParameterDefinition,
        key: String,
        raw: String,
        bytesEncoding: CryptoTextEncoding,
        charset: Charset,
        findings: MutableList<UtilityFinding>
    ): ParameterValue? {
        val trimmed = raw.trim()
        val converted: ParameterValue? = when (definition.kind) {
            ParameterKind.TEXT -> ParameterValue.Text(raw)
            ParameterKind.CHOICE -> trimmed.takeIf { definition.choices.isEmpty() || it in definition.choices }
                ?.let { ParameterValue.Choice(it) }
            ParameterKind.BOOLEAN -> trimmed.lowercase(Locale.ROOT).toBooleanStrictOrNull()?.let { ParameterValue.Bool(it) }
            ParameterKind.INTEGER -> trimmed.toLongOrNull()?.takeIf { inBounds(definition, it) }
                ?.let { ParameterValue.Integer(it) }
            ParameterKind.BYTES -> keyBytes(definition, raw, bytesEncoding, charset)
                ?.let { ParameterValue.Bytes(it, bytesEncoding.dataEncoding ?: DataEncoding.UTF_8) }
        }
        if (converted == null) {
            findings += finding(key, invalidReason(definition), allowedValues(definition))
        }
        return converted
    }
    private fun keyBytes(definition: ParameterDefinition, raw: String, encoding: CryptoTextEncoding, charset: Charset): ByteArray? {
        val keyLike = definition.name.endsWith(KEY_PARAMETER_SUFFIX, ignoreCase = true)
        if (!keyLike) return encoding.decode(raw, charset)
        if (!raw.contains(PEM_MARKER)) encoding.decode(raw, charset)?.takeIf { it.firstOrNull() == DER_SEQUENCE }?.let { return it }
        return KeyTextReadings.derCandidates(raw, charset).firstOrNull() ?: encoding.decode(raw, charset)
    }

    private fun inBounds(definition: ParameterDefinition, value: Long): Boolean =
        (definition.minimum == null || value >= definition.minimum!!) &&
            (definition.maximum == null || value <= definition.maximum!!)
    private fun invalidReason(definition: ParameterDefinition): String = when (definition.kind) {
        ParameterKind.CHOICE -> "${definition.displayName} must be one of the listed values"
        ParameterKind.BOOLEAN -> "${definition.displayName} must be true or false"
        ParameterKind.INTEGER -> "${definition.displayName} must be an integer${boundsText(definition)}"
        ParameterKind.BYTES -> "${definition.displayName} is not valid in the selected byte encoding"
        ParameterKind.TEXT -> "${definition.displayName} is invalid"
    }
    private fun boundsText(definition: ParameterDefinition): String {
        val minimum = definition.minimum
        val maximum = definition.maximum
        return when {
            minimum != null && maximum != null -> " between $minimum and $maximum"
            minimum != null -> " of at least $minimum"
            maximum != null -> " of at most $maximum"
            else -> ""
        }
    }
    private fun allowedValues(definition: ParameterDefinition): List<String> = when (definition.kind) {
        ParameterKind.CHOICE -> definition.choices
        ParameterKind.BOOLEAN -> listOf("true", "false")
        else -> emptyList()
    }
    private fun resolveKey(
        algorithm: AlgorithmDescriptor,
        direction: OperationDirection,
        request: UtilityRequest,
        findings: MutableList<UtilityFinding>
    ): KeyMaterial? {
        val requirement = algorithm.keyRequirement
        val text = request.options[CryptoOptionKeys.KEY]?.takeIf { it.isNotBlank() }
        if (text == null) {
            if (requirement.requiredFor(direction)) {
                findings += finding(CryptoOptionKeys.KEY, "A key is required for ${algorithm.displayName}")
            }
            return null
        }
        if (!CryptoDescriptorFactory.usesKey(algorithm)) {
            return null
        }
        val encoding = encodingOption(request.options, CryptoOptionKeys.KEY_ENCODING, CryptoTextEncoding.AUTO, findings)
            ?: return null
        val preservePrivateEncoding = algorithm.id in setOf(JwkProvider.EC_CHECK, JwkProvider.DSA_CHECK) ||
            (algorithm.id == JwkProvider.CONVERT &&
                request.options[CryptoOptionKeys.parameterKey(JwkProvider.PRIVATE_FORMAT)] == PemBlockType.DSA_TRADITIONAL.name)
        return when {
            requirement.keyKind == KeyKind.PASSWORD && encoding == CryptoTextEncoding.AUTO ->
                KeyMaterial.Password(SecretMaterial(text.toByteArray(request.charset), KeyFormat.RAW_BASE64))
            encoding == CryptoTextEncoding.AUTO -> loadKey(text, request.options[CryptoOptionKeys.KEY_PASSWORD], findings, preservePrivateEncoding)
                ?: textSecretFallback(requirement.keyKind, text, request.charset, findings)
            requirement.keyKind == KeyKind.SYMMETRIC || requirement.keyKind == KeyKind.PASSWORD ->
                decodeSecretKey(requirement.keyKind, text, encoding, request.charset, findings)
            requirement.keyKind == KeyKind.NONE -> decodeSecretKey(KeyKind.SYMMETRIC, text, encoding, request.charset, findings)
            else -> loadKey(text, request.options[CryptoOptionKeys.KEY_PASSWORD], findings, preservePrivateEncoding)
        }
    }
    private fun decodeSecretKey(
        keyKind: KeyKind,
        text: String,
        encoding: CryptoTextEncoding,
        charset: Charset,
        findings: MutableList<UtilityFinding>
    ): KeyMaterial? {
        val bytes = encoding.decode(text, charset)
        if (bytes == null) {
            val fits = KEY_ENCODING_CANDIDATES.firstOrNull { it != encoding && it.decode(text, charset) != null }
            val hint = fits?.let { " It looks like ${it.name}; set Key encoding to Automatic or ${it.name}." }.orEmpty()
            findings += finding(CryptoOptionKeys.KEY, "The key is not valid ${encoding.name} text.$hint")
            return null
        }
        val format = if (encoding == CryptoTextEncoding.HEX) KeyFormat.RAW_HEX else KeyFormat.RAW_BASE64
        val secret = SecretMaterial(bytes, format)
        return if (keyKind == KeyKind.PASSWORD) KeyMaterial.Password(secret) else KeyMaterial.Symmetric(secret, bytes.size * BITS_PER_BYTE)
    }
    private fun textSecretFallback(
        keyKind: KeyKind,
        text: String,
        charset: Charset,
        findings: MutableList<UtilityFinding>
    ): KeyMaterial? {
        if (keyKind != KeyKind.SYMMETRIC && keyKind != KeyKind.NONE) return null
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.contains('\n') || trimmed.contains("-----BEGIN") || trimmed.startsWith("{")) return null
        val failure = findings.lastOrNull()?.takeIf { it.optionKey == CryptoOptionKeys.KEY } ?: return null
        findings.remove(failure)
        val bytes = trimmed.toByteArray(charset)
        return KeyMaterial.Symmetric(SecretMaterial(bytes, KeyFormat.RAW_BASE64), bytes.size * BITS_PER_BYTE)
    }

    private fun loadKey(text: String, password: String?, findings: MutableList<UtilityFinding>, preservePrivateEncoding: Boolean): KeyMaterial? {
        val passwordChars = password?.takeIf { it.isNotEmpty() }?.toCharArray()
        val result = try {
            keyLoader().load(KeySource.Text(text), KeyLoadHints(password = passwordChars, preservePrivateEncoding = preservePrivateEncoding))
        } finally {
            passwordChars?.fill(Char.MIN_VALUE)
        }
        result.material?.let { return it }
        val interaction = result.requiredInteraction
        findings += when {
            interaction?.kind == InteractionKind.PASSWORD ->
                finding(CryptoOptionKeys.KEY_PASSWORD, "The key is protected; enter its password")
            interaction != null ->
                finding(CryptoOptionKeys.KEY, "The key requires selecting a ${interaction.kind.name.lowercase(Locale.ROOT)}", interaction.choices)
            else -> finding(CryptoOptionKeys.KEY, loadFailureReason(result.attemptsOnFailure))
        }
        return null
    }
    private fun loadFailureReason(attempts: List<FormatAttempt>): String {
        if (attempts.isEmpty()) {
            return "The key could not be loaded"
        }
        return "The key could not be loaded: " + attempts.joinToString("; ") { "${it.format}: ${it.reason}" }
    }
    private fun finding(optionKey: String?, reason: String, allowedValues: List<String> = emptyList()): UtilityFinding =
        UtilityFinding(optionKey, reason, allowedValues, null)
    private companion object {
        const val INPUT_FIELD = "input"
        const val BITS_PER_BYTE = 8
        val EMPTY_BYTES = ByteArray(0)
        const val KEY_PARAMETER_SUFFIX = "PublicKey"
        const val PEM_MARKER = "-----BEGIN"
        const val DER_SEQUENCE: Byte = 0x30
        val KEY_ENCODING_CANDIDATES = KeyTextReadings.DECODED
    }
}
