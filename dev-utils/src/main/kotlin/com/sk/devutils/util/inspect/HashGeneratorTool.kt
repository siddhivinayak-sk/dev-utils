package com.sk.devutils.util.inspect

import com.sk.cryptoutils.app.Execution
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.ExecutionOutcome
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.encoding.DecodeResult
import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.crypto.CryptoIntegrityFailure
import com.sk.devutils.util.crypto.CryptoOperationCancelled
import com.sk.devutils.util.crypto.CryptoOperationFailure
import com.sk.devutils.util.crypto.KeyTextReadings
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.security.SignatureException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.crypto.AEADBadTagException

class HashGeneratorTool(
    private val registry: OperationRegistry,
    private val engine: ExecutionEngine,
    streamingThresholdBytes: Long = ExecutionEngine.STREAMING_THRESHOLD_BYTES
) : Utility {

    enum class KeyEncoding(val scheme: EncodingScheme, val format: KeyFormat) {
        UTF8(EncodingScheme.UTF_8, KeyFormat.RAW_BASE64),
        HEX(EncodingScheme.HEX, KeyFormat.RAW_HEX),
        BASE64(EncodingScheme.BASE64, KeyFormat.RAW_BASE64),
        BASE64URL(EncodingScheme.BASE64URL, KeyFormat.RAW_BASE64),
        BASE32(EncodingScheme.BASE32, KeyFormat.RAW_BASE64)
    }

    enum class Representation { HEX_LOWER, HEX_UPPER, BASE64 }

    enum class Mode { DIGEST, HMAC }

    private class Target(val label: String, val algorithm: AlgorithmDescriptor, val extendable: Boolean)

    private class Plan(
        val targets: List<Target>,
        val skipped: List<String>,
        val mode: Mode,
        val key: KeyMaterial.Symmetric?,
        val outputLength: Int,
        val representation: Representation,
        val notes: List<String> = emptyList()
    )

    private class Computed(val label: String, val value: String, val warnings: List<String>)

    init {
        require(streamingThresholdBytes >= 0) { "streamingThresholdBytes must not be negative" }
    }

    val streamingThreshold: Long = streamingThresholdBytes

    val algorithms: List<AlgorithmDescriptor> = registry.algorithmsFor(OperationCategory.HASH)

    init {
        require(algorithms.isNotEmpty()) { "No hash algorithms are registered" }
    }

    val algorithmIds: List<String> = algorithms.map { it.id }

    private val algorithmsByName: Map<String, AlgorithmDescriptor> =
        algorithms.associateBy { it.id.uppercase(Locale.ROOT) }

    private val hmacByDigest: Map<String, AlgorithmDescriptor> = hmacVariants()

    val hmacAlgorithmIds: List<String> = algorithmIds.filter { it in hmacByDigest }

    val extendableAlgorithmIds: List<String> = algorithms.filter { lengthParameterOf(it) != null }.map { it.id }

    private val lengthParameterNames: Set<String> = algorithms.mapNotNull { lengthParameterOf(it)?.name }.toSet()

    private val lengthRange: IntRange? = outputLengthRange()

    val defaultOutputLength: Int = defaultLength()

    val defaultAlgorithmId: String = algorithmsByName[DEFAULT_ALGORITHM]?.id ?: algorithms.first().id

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = message("name"),
        category = UtilityCategory.INSPECTION,
        summary = message("summary"),
        inputKind = InputKind.TEXT_OR_FILE,
        options = optionsOf(),
        syntaxStyle = SyntaxStyle.PLAIN_HEX,
        isSecurityTool = false
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = mutableListOf<UtilityFinding>()
        val plan = planOf(request.options, findings) ?: return findings
        return plan.targets.flatMap { target ->
            val operation = operationFor(target, plan, request, ProgressSink.IGNORED)
            registry.providerFor(target.algorithm.id).validate(operation).map(::findingOf)
        }.distinct()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = mutableListOf<UtilityFinding>()
        val plan = planOf(request.options, findings)
        if (plan == null || findings.isNotEmpty()) {
            throw IllegalArgumentException(findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" })
        }
        val streaming = request.input.size.toLong() > streamingThreshold
        val count = plan.targets.size
        val computed = plan.targets.mapIndexed { index, target ->
            val algorithmId = target.algorithm.id
            if (request.cancellation.cancelled) throw CryptoOperationCancelled(algorithmId)
            val sink = if (streaming) scaledProgress(request.progress, index, count) else ProgressSink.IGNORED
            val outcome = await(engine.submit(operationFor(target, plan, request, sink)), request.cancellation, algorithmId)
            val bytes = bytesOf(outcome, algorithmId)
            request.progress.report((index + 1) * COMPLETE / count)
            Computed(target.label, render(bytes, plan.representation), outcome.warnings)
        }
        return resultOf(plan, computed, request, streaming)
    }

    override fun supportsStreaming(): Boolean =
        algorithms.any { registry.providerFor(it.id).streamingSupported(it.id) }

    private fun resultOf(plan: Plan, computed: List<Computed>, request: UtilityRequest, streaming: Boolean): UtilityResult {
        val output = if (computed.size == 1) {
            computed.single().value
        } else {
            val width = computed.maxOf { it.label.length }
            computed.joinToString(LINE_FEED) { "${it.label.padEnd(width)}$LABEL_GAP${it.value}" }
        }
        val details = linkedMapOf(
            DETAIL_MODE to plan.mode.name,
            DETAIL_ALGORITHMS to computed.joinToString(LIST_SEPARATOR) { it.label },
            DETAIL_REPRESENTATION to plan.representation.name,
            DETAIL_INPUT_BYTES to request.input.size.toString(),
            DETAIL_STREAMING to streaming.toString(),
            DETAIL_STREAMING_THRESHOLD to streamingThreshold.toString()
        )
        if (plan.targets.any { it.extendable }) details[DETAIL_OUTPUT_LENGTH] = plan.outputLength.toString()
        if (plan.skipped.isNotEmpty()) details[DETAIL_SKIPPED] = plan.skipped.joinToString(LIST_SEPARATOR)
        computed.forEach { details[DETAIL_RESULT_PREFIX + it.label] = it.value }
        val warnings = mutableListOf<String>()
        plan.skipped.forEach { warnings += message("warning.hmacSkipped", it) }
        if (plan.key != null && plan.key.secret.bytes.isEmpty()) warnings += message("warning.emptyKey")
        warnings += plan.notes
        computed.flatMapTo(warnings) { it.warnings }
        val preview = PreviewModel.KeyValueTable(computed.map { it.label to it.value })
        return UtilityResult(
            output.toByteArray(request.charset),
            syntaxOf(computed.size, plan.representation),
            details,
            warnings.distinct(),
            preview
        )
    }

    private fun syntaxOf(count: Int, representation: Representation): SyntaxStyle = when {
        count > 1 -> SyntaxStyle.NONE
        representation == Representation.BASE64 -> SyntaxStyle.BASE64
        else -> SyntaxStyle.PLAIN_HEX
    }

    private fun planOf(options: Map<String, String>, findings: MutableList<UtilityFinding>): Plan? {
        val selected = selectedAlgorithms(options[ALGORITHMS], findings)
        val outputLength = outputLengthOf(options[OUTPUT_LENGTH], findings)
        val hmac = toggleOf(options[HMAC], findings)
        val keyEncoding = choiceOf(options, KEY_ENCODING, KeyEncoding.entries, KeyEncoding.UTF8, findings)
        val representation = choiceOf(options, REPRESENTATION, Representation.entries, Representation.HEX_LOWER, findings)
        val notes = mutableListOf<String>()
        val key = if (hmac == true && keyEncoding != null) keyOf(options[KEY].orEmpty(), keyEncoding, findings, notes) else null
        if (findings.isNotEmpty() || selected == null || outputLength == null || hmac == null || representation == null) {
            return null
        }
        if (!hmac) {
            val targets = selected.map { Target(it.id, it, lengthParameterOf(it) != null) }
            return Plan(targets, emptyList(), Mode.DIGEST, null, outputLength, representation)
        }
        val (keyed, unkeyed) = selected.partition { it.id in hmacByDigest }
        if (keyed.isEmpty()) {
            findings += UtilityFinding(ALGORITHMS, message("hmac.unavailable"), hmacAlgorithmIds, null)
            return null
        }
        val targets = keyed.map { digest -> hmacByDigest.getValue(digest.id).let { Target(it.id, it, false) } }
        return Plan(targets, unkeyed.map { it.id }, Mode.HMAC, key, outputLength, representation, notes)
    }

    private fun selectedAlgorithms(raw: String?, findings: MutableList<UtilityFinding>): List<AlgorithmDescriptor>? {
        val tokens = (raw ?: defaultAlgorithmId).split(ALGORITHM_SEPARATORS).map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) {
            findings += UtilityFinding(ALGORITHMS, Messages.text("option.invalid.required"), algorithmIds, null)
            return null
        }
        val unknown = tokens.filter { it.uppercase(Locale.ROOT) !in algorithmsByName }
        if (unknown.isNotEmpty()) {
            findings += UtilityFinding(
                ALGORITHMS,
                message("algorithms.unknown", unknown.joinToString(LIST_SEPARATOR)),
                algorithmIds,
                null
            )
            return null
        }
        return tokens.map { algorithmsByName.getValue(it.uppercase(Locale.ROOT)) }.distinct()
    }

    private fun outputLengthOf(raw: String?, findings: MutableList<UtilityFinding>): Int? {
        val range = lengthRange ?: return defaultOutputLength
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return defaultOutputLength
        val value = text.toIntOrNull()
        if (value != null && value in range) return value
        val min = range.first.toString()
        val max = range.last.toString()
        findings += UtilityFinding(
            OUTPUT_LENGTH,
            Messages.text("option.invalid.integer", min, max),
            listOf(Messages.text("option.allowed.range", min, max)),
            null
        )
        return null
    }

    private fun toggleOf(raw: String?, findings: MutableList<UtilityFinding>): Boolean? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return false
        val value = text.lowercase(Locale.ROOT).toBooleanStrictOrNull()
        if (value == null) {
            findings += UtilityFinding(HMAC, Messages.text("option.invalid.toggle"), TOGGLE_VALUES, null)
        }
        return value
    }

    private fun <E : Enum<E>> choiceOf(
        options: Map<String, String>,
        key: String,
        values: List<E>,
        default: E,
        findings: MutableList<UtilityFinding>
    ): E? {
        val raw = options[key]?.trim().orEmpty()
        if (raw.isEmpty()) return default
        val normalized = raw.uppercase(Locale.ROOT)
        val match = values.firstOrNull { it.name == normalized }
        if (match == null) {
            findings += UtilityFinding(key, Messages.text("option.invalid.choice"), values.map { it.name }, null)
        }
        return match
    }

    private fun keyOf(
        text: String,
        encoding: KeyEncoding,
        findings: MutableList<UtilityFinding>,
        notes: MutableList<String>
    ): KeyMaterial.Symmetric? {
        val bytes = when (val decoded = EncodingCodec.decode(text, encoding.scheme)) {
            is DecodeResult.Success -> decoded.bytes
            is DecodeResult.Failure -> {
                val reading = KeyTextReadings.of(text).firstOrNull()
                if (reading == null) {
                    val reason = message("key.invalid", encoding.name, decoded.error.reason)
                    findings += UtilityFinding(KEY, reason, emptyList(), positionOf(text, decoded.error.position))
                    return null
                }
                val used = KeyEncoding.entries.firstOrNull { it.name == reading.encoding.name }?.name ?: KeyEncoding.UTF8.name
                notes += message("warning.keyReadAs", message("option.$KEY_ENCODING.value.${encoding.name}"), message("option.$KEY_ENCODING.value.$used"))
                reading.bytes
            }
        }
        return KeyMaterial.Symmetric(SecretMaterial(bytes, encoding.format), bytes.size * BITS_PER_BYTE)
    }

    private fun operationFor(target: Target, plan: Plan, request: UtilityRequest, progress: ProgressSink): OperationRequest =
        OperationRequest(
            algorithmId = target.algorithm.id,
            direction = OperationDirection.FORWARD,
            parameters = parametersFor(target, plan.outputLength),
            keyMaterial = if (plan.mode == Mode.HMAC) plan.key else null,
            input = request.input,
            progress = progress,
            cancellation = request.cancellation
        )

    private fun parametersFor(target: Target, outputLength: Int): ParameterValues {
        val length = if (target.extendable) lengthParameterOf(target.algorithm) else null
        val values = LinkedHashMap<String, ParameterValue>()
        for (definition in target.algorithm.parameterSchema.definitions) {
            val value = if (definition == length) ParameterValue.Integer(outputLength.toLong()) else definition.defaultValue
            value?.let { values[definition.name] = it }
        }
        return if (values.isEmpty()) ParameterValues.EMPTY else ParameterValues(values)
    }

    private fun findingOf(finding: ValidationFinding): UtilityFinding {
        val optionKey = when (finding.field) {
            FIELD_ALGORITHM_ID -> ALGORITHMS
            FIELD_KEY_MATERIAL -> KEY
            in lengthParameterNames -> OUTPUT_LENGTH
            else -> null
        }
        val reason = if (optionKey == null) "${finding.field}: ${finding.reason}" else finding.reason
        return UtilityFinding(optionKey, reason, finding.allowedValues, null)
    }

    private fun await(execution: Execution, cancellation: CancellationToken, algorithmId: String): ExecutionOutcome {
        while (true) {
            if (cancellation.cancelled) {
                engine.cancel(execution.id)
                throw CryptoOperationCancelled(algorithmId)
            }
            try {
                return execution.outcome.get(POLL_INTERVAL_MILLIS, TimeUnit.MILLISECONDS)
            } catch (pending: TimeoutException) {
                continue
            } catch (interrupted: InterruptedException) {
                engine.cancel(execution.id)
                throw CryptoOperationCancelled(algorithmId)
            }
        }
    }

    private fun bytesOf(outcome: ExecutionOutcome, algorithmId: String): ByteArray = when (outcome.outcome) {
        Outcome.SUCCEEDED -> outcome.output
        Outcome.CANCELLED -> throw CryptoOperationCancelled(algorithmId)
        Outcome.INTEGRITY_FAILURE -> throw CryptoIntegrityFailure(algorithmId, outcome.details)
        Outcome.FAILED -> throw failureOf(outcome, algorithmId)
    }

    private fun failureOf(outcome: ExecutionOutcome, algorithmId: String): Exception {
        if (outcome.exceptionType in INTEGRITY_EXCEPTION_TYPES) return CryptoIntegrityFailure(algorithmId, outcome.details)
        val reason = outcome.failureReason
            ?: outcome.details[DETAIL_ERROR]
            ?: outcome.details.entries.firstOrNull()?.let { "${it.key}: ${it.value}" }
            ?: message("failure", algorithmId)
        return CryptoOperationFailure(algorithmId, reason, outcome.exceptionType, outcome.details)
    }

    private fun scaledProgress(progress: ProgressSink, index: Int, count: Int): ProgressSink = ProgressSink { percent ->
        progress.report((index * COMPLETE + percent.coerceIn(0, COMPLETE)) / count)
    }

    private fun render(bytes: ByteArray, representation: Representation): String = when (representation) {
        Representation.HEX_LOWER -> EncodingCodec.encode(bytes, EncodingScheme.HEX)
        Representation.HEX_UPPER -> EncodingCodec.encode(bytes, EncodingScheme.HEX).uppercase(Locale.ROOT)
        Representation.BASE64 -> EncodingCodec.encode(bytes, EncodingScheme.BASE64)
    }

    private fun optionsOf(): List<UtilityOption> = buildList {
        val keyed = OptionCondition.IsTrue(HMAC)
        add(UtilityOption.MultiChoice(ALGORITHMS, message("option.$ALGORITHMS"), algorithmIds, listOf(defaultAlgorithmId), rawLabels = true))
        lengthRange?.let {
            val extendable = OptionCondition.All(
                OptionCondition.Contains(ALGORITHMS, extendableAlgorithmIds.toSet()),
                OptionCondition.Not(keyed)
            )
            add(UtilityOption.IntRange(OUTPUT_LENGTH, message("option.$OUTPUT_LENGTH"), it.first, it.last, defaultOutputLength, extendable))
        }
        add(UtilityOption.Toggle(HMAC, message("option.$HMAC"), false))
        add(UtilityOption.TextField(KEY, message("option.$KEY"), "", false, secret = true, visibleWhen = keyed))
        add(choice(KEY_ENCODING, KeyEncoding.entries, KeyEncoding.UTF8, keyed))
        add(choice(REPRESENTATION, Representation.entries, Representation.HEX_LOWER))
    }

    private fun <E : Enum<E>> choice(
        key: String,
        values: List<E>,
        default: E,
        visibleWhen: OptionCondition? = null
    ): UtilityOption.Choice = UtilityOption.Choice(key, message("option.$key"), values.map { it.name }, default.name, visibleWhen)

    private fun hmacVariants(): Map<String, AlgorithmDescriptor> {
        val macs = registry.algorithmsFor(OperationCategory.MAC)
            .filter { isPlainHmac(it) }
            .associateBy { compactName(it.id.substring(HMAC_PREFIX.length)) }
        val variants = LinkedHashMap<String, AlgorithmDescriptor>()
        for (digest in algorithms) {
            macs[compactName(digest.id)]?.let { variants[digest.id] = it }
        }
        return variants
    }

    private fun isPlainHmac(mac: AlgorithmDescriptor): Boolean =
        mac.id.startsWith(HMAC_PREFIX, ignoreCase = true) &&
            mac.keyRequirement.keyKind == KeyKind.SYMMETRIC &&
            mac.parameterSchema.definitions.none { it.required }

    private fun compactName(id: String): String =
        id.uppercase(Locale.ROOT).filter { it.isLetterOrDigit() || it == '/' }

    private fun lengthParameterOf(algorithm: AlgorithmDescriptor): ParameterDefinition? =
        algorithm.parameterSchema.definitions.firstOrNull { it.kind == ParameterKind.INTEGER }

    private fun outputLengthRange(): IntRange? {
        val definitions = algorithms.mapNotNull { lengthParameterOf(it) }
        if (definitions.isEmpty()) return null
        val minimum = definitions.maxOf { it.minimum ?: 1L }.coerceIn(1L, Int.MAX_VALUE.toLong())
        val maximum = definitions.minOf { it.maximum ?: Int.MAX_VALUE.toLong() }.coerceIn(minimum, Int.MAX_VALUE.toLong())
        return minimum.toInt()..maximum.toInt()
    }

    private fun defaultLength(): Int {
        val range = lengthRange ?: return 0
        val declared = algorithms.firstNotNullOfOrNull { lengthParameterOf(it)?.defaultValue as? ParameterValue.Integer }
        return declared?.value?.coerceIn(range.first.toLong(), range.last.toLong())?.toInt() ?: range.first
    }

    private fun positionOf(text: String, index: Int): TextPosition {
        val end = index.coerceIn(0, text.length)
        val line = 1 + text.take(end).count { it == '\n' }
        val lineStart = text.lastIndexOf('\n', end - 1) + 1
        return TextPosition(line, end - lineStart + 1)
    }

    private fun message(suffix: String, vararg args: Any): String = Messages.text("$KEY_PREFIX.$suffix", *args)

    companion object {
        const val ID = "hash-generator"
        const val ALGORITHMS = "algorithms"
        const val OUTPUT_LENGTH = "outputLength"
        const val HMAC = "hmac"
        const val KEY = "key"
        const val KEY_ENCODING = "keyEncoding"
        const val REPRESENTATION = "representation"
        const val DEFAULT_ALGORITHM = "SHA-256"
        const val DETAIL_MODE = "mode"
        const val DETAIL_ALGORITHMS = "algorithms"
        const val DETAIL_REPRESENTATION = "representation"
        const val DETAIL_INPUT_BYTES = "inputBytes"
        const val DETAIL_STREAMING = "streaming"
        const val DETAIL_STREAMING_THRESHOLD = "streamingThresholdBytes"
        const val DETAIL_OUTPUT_LENGTH = "outputLength"
        const val DETAIL_SKIPPED = "skipped"
        const val DETAIL_RESULT_PREFIX = "result."
        const val LABEL_GAP = "  "
        private const val KEY_PREFIX = "utility.$ID"
        private const val HMAC_PREFIX = "Hmac"
        private const val FIELD_ALGORITHM_ID = "algorithmId"
        private const val FIELD_KEY_MATERIAL = "keyMaterial"
        private const val DETAIL_ERROR = "error"
        private const val LIST_SEPARATOR = ", "
        private const val LINE_FEED = "\n"
        private const val COMPLETE = 100
        private const val BITS_PER_BYTE = 8
        private const val POLL_INTERVAL_MILLIS = 25L
        private val ALGORITHM_SEPARATORS = Regex("[,;\\s]+")
        private val TOGGLE_VALUES = listOf("true", "false")
        private val INTEGRITY_EXCEPTION_TYPES = setOf(AEADBadTagException::class.java.name, SignatureException::class.java.name)
    }
}
