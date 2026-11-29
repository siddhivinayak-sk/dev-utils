package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.hash.HashProvider
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Locale

class ChecksumOperationCancelled(
    val algorithmId: String
) : InterruptedException("The $algorithmId checksum was cancelled")

class ChecksumTool(
    private val hashProvider: OperationProvider = HashProvider(),
    val progressThresholdBytes: Long = DEFAULT_PROGRESS_THRESHOLD_BYTES
) : Utility {

    enum class Algorithm(val coreId: String, val optionKey: String, val digestBytes: Int) {
        CRC_32("CRC-32", OPTION_CRC32, 4),
        CRC_32C("CRC-32C", OPTION_CRC32C, 4),
        MD5("MD5", OPTION_MD5, 16),
        SHA_1("SHA-1", OPTION_SHA1, 20),
        SHA_224("SHA-224", OPTION_SHA224, 28),
        SHA_256("SHA-256", OPTION_SHA256, 32),
        SHA_384("SHA-384", OPTION_SHA384, 48),
        SHA_512("SHA-512", OPTION_SHA512, 64);

        val hexLength: Int get() = digestBytes * 2

        val base64Length: Int get() = (digestBytes + 2) / 3 * 4
    }

    enum class Representation { HEX_LOWER, HEX_UPPER, BASE64 }

    private data class ChecksumSettings(
        val algorithms: List<Algorithm>,
        val representation: Representation,
        val expected: String
    )

    private class ChecksumRow(val algorithm: Algorithm, val digest: ByteArray, val warnings: List<String>)

    init {
        require(progressThresholdBytes >= 0) { "progressThresholdBytes must not be negative" }
    }

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.checksum.name"),
        category = UtilityCategory.INSPECTION,
        summary = Messages.text("utility.checksum.summary"),
        inputKind = InputKind.TEXT_OR_FILE,
        options = Algorithm.entries.map { algorithm ->
            UtilityOption.Toggle(
                algorithm.optionKey,
                Messages.text("utility.checksum.option.algorithm", algorithm.coreId),
                algorithm == DEFAULT_ALGORITHM
            )
        } + listOf(
            UtilityOption.Choice(
                OPTION_REPRESENTATION,
                Messages.text("utility.checksum.option.representation"),
                Representation.entries.map { it.name },
                Representation.HEX_LOWER.name
            ),
            UtilityOption.TextField(OPTION_EXPECTED, Messages.text("utility.checksum.option.expected"), "", false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        return listOfNotNull(selectionFinding(settings), expectedFinding(settings.expected))
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        val rows = computeRows(request.input, settings.algorithms, request.progress, request.cancellation)
        val lines = rows.map { "${it.algorithm.coreId}: ${render(it.digest, settings.representation)}" }
        val details = linkedMapOf(
            DETAIL_INPUT_SIZE to request.input.size.toString(),
            DETAIL_REPRESENTATION to settings.representation.name,
            DETAIL_ALGORITHMS to rows.joinToString(", ") { it.algorithm.coreId }
        )
        rows.forEach { details[it.algorithm.coreId] = render(it.digest, settings.representation) }
        val warnings = rows.flatMap { it.warnings }.distinct().toMutableList()
        val outputLines = lines.toMutableList()
        if (settings.expected.isNotBlank()) {
            outputLines += verify(settings, rows, details, warnings)
        }
        val preview = PreviewModel.KeyValueTable(previewRows(details, rows))
        return UtilityResult(
            output = outputLines.joinToString("\n").toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = details,
            warnings = warnings,
            preview = preview
        )
    }

    override fun supportsStreaming(): Boolean = Algorithm.entries.all { hashProvider.streamingSupported(it.coreId) }

    fun checksum(input: ByteArray, algorithm: Algorithm): ByteArray =
        digestOf(input, algorithm, ProgressSink.IGNORED, CancellationToken.NEVER).output

    private fun computeRows(
        input: ByteArray,
        algorithms: List<Algorithm>,
        progress: ProgressSink,
        cancellation: CancellationToken
    ): List<ChecksumRow> {
        val reportsProgress = input.size >= progressThresholdBytes
        val rows = algorithms.mapIndexed { index, algorithm ->
            if (cancellation.cancelled) throw ChecksumOperationCancelled(algorithm.coreId)
            val sink = if (reportsProgress) scaledSink(progress, index, algorithms.size) else ProgressSink.IGNORED
            val result = digestOf(input, algorithm, sink, cancellation)
            ChecksumRow(algorithm, result.output, result.warnings)
        }
        progress.report(PERCENT)
        return rows
    }

    private fun digestOf(
        input: ByteArray,
        algorithm: Algorithm,
        progress: ProgressSink,
        cancellation: CancellationToken
    ) = hashProvider.execute(
        OperationRequest(
            algorithmId = algorithm.coreId,
            direction = OperationDirection.FORWARD,
            parameters = ParameterValues.EMPTY,
            keyMaterial = null,
            input = input,
            progress = progress,
            cancellation = cancellation
        )
    ).also { result ->
        when (result.outcome) {
            Outcome.SUCCEEDED -> Unit
            Outcome.CANCELLED -> throw ChecksumOperationCancelled(algorithm.coreId)
            Outcome.FAILED, Outcome.INTEGRITY_FAILURE ->
                throw IllegalStateException(result.details[ERROR_DETAIL] ?: "${algorithm.coreId} checksum failed")
        }
    }

    private fun scaledSink(progress: ProgressSink, index: Int, count: Int): ProgressSink =
        ProgressSink { percent -> progress.report((index * PERCENT + percent.coerceIn(0, PERCENT)) / count) }

    private fun verify(
        settings: ChecksumSettings,
        rows: List<ChecksumRow>,
        details: MutableMap<String, String>,
        warnings: MutableList<String>
    ): String {
        val expected = settings.expected.trim()
        val matched = rows.filter { matchesExpected(expected, it.digest) }.map { it.algorithm }
        rows.forEach { row ->
            details[verificationKey(row.algorithm)] = if (row.algorithm in matched) MATCH else MISMATCH
        }
        val identified = identifyAlgorithms(expected)
        details[DETAIL_EXPECTED] = expected
        details[DETAIL_EXPECTED_LENGTH_MATCHES] = identified.joinToString(", ") { it.coreId }
        details[DETAIL_VERIFICATION] = if (matched.isEmpty()) MISMATCH else MATCH
        if (matched.isNotEmpty()) {
            val names = matched.joinToString(", ") { it.coreId }
            details[DETAIL_MATCHED_ALGORITHMS] = names
            return Messages.text("utility.checksum.line.match", names)
        }
        warnings += Messages.text("utility.checksum.warning.mismatch")
        if (identified.isNotEmpty() && identified.none { it in settings.algorithms }) {
            warnings += Messages.text("utility.checksum.warning.unselected", identified.joinToString(", ") { it.coreId })
        }
        return Messages.text("utility.checksum.line.mismatch")
    }

    private fun previewRows(details: Map<String, String>, rows: List<ChecksumRow>): List<Pair<String, String>> {
        val table = mutableListOf(
            Messages.text("utility.checksum.row.inputSize") to details.getValue(DETAIL_INPUT_SIZE),
            Messages.text("utility.checksum.row.representation") to details.getValue(DETAIL_REPRESENTATION)
        )
        rows.forEach { row ->
            table += row.algorithm.coreId to details.getValue(row.algorithm.coreId)
            details[verificationKey(row.algorithm)]?.let {
                table += Messages.text("utility.checksum.row.comparison", row.algorithm.coreId) to it
            }
        }
        details[DETAIL_VERIFICATION]?.let { table += Messages.text("utility.checksum.row.verification") to it }
        return table
    }

    private fun selectionFinding(settings: ChecksumSettings): UtilityFinding? =
        if (settings.algorithms.isEmpty()) {
            UtilityFinding(DEFAULT_ALGORITHM.optionKey, Messages.text("utility.checksum.selection.empty"), emptyList(), null)
        } else {
            null
        }

    private fun expectedFinding(expected: String): UtilityFinding? {
        val value = expected.trim()
        if (value.isEmpty() || isHexShaped(value) || isBase64Shaped(value)) return null
        return UtilityFinding(OPTION_EXPECTED, Messages.text("utility.checksum.expected.invalid"), emptyList(), null)
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { option -> options[option.key]?.let { checkOption(option, it) } }

    private fun checkOption(option: UtilityOption, value: String): UtilityFinding? = when (option) {
        is UtilityOption.Choice ->
            if (value.trim() in option.values) {
                null
            } else {
                UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
            }
        is UtilityOption.Toggle ->
            if (value == TRUE_VALUE || value == FALSE_VALUE) {
                null
            } else {
                UtilityFinding(option.key, Messages.text("option.invalid.toggle"), listOf(TRUE_VALUE, FALSE_VALUE), null)
            }
        is UtilityOption.IntRange, is UtilityOption.TextField, is UtilityOption.Charset, is UtilityOption.MultiChoice -> null
    }

    private fun settingsOf(options: Map<String, String>): ChecksumSettings = ChecksumSettings(
        algorithms = Algorithm.entries.filter { algorithm ->
            val default = if (algorithm == DEFAULT_ALGORITHM) TRUE_VALUE else FALSE_VALUE
            (options[algorithm.optionKey] ?: default) == TRUE_VALUE
        },
        representation = Representation.valueOf(options[OPTION_REPRESENTATION]?.trim() ?: Representation.HEX_LOWER.name),
        expected = options[OPTION_EXPECTED].orEmpty()
    )

    companion object {
        const val ID = "checksum"
        const val OPTION_CRC32 = "crc32"
        const val OPTION_CRC32C = "crc32c"
        const val OPTION_MD5 = "md5"
        const val OPTION_SHA1 = "sha1"
        const val OPTION_SHA224 = "sha224"
        const val OPTION_SHA256 = "sha256"
        const val OPTION_SHA384 = "sha384"
        const val OPTION_SHA512 = "sha512"
        const val OPTION_REPRESENTATION = "representation"
        const val OPTION_EXPECTED = "expected"
        const val DETAIL_INPUT_SIZE = "inputSize"
        const val DETAIL_REPRESENTATION = "representation"
        const val DETAIL_ALGORITHMS = "algorithms"
        const val DETAIL_EXPECTED = "expected"
        const val DETAIL_VERIFICATION = "verification"
        const val DETAIL_MATCHED_ALGORITHMS = "matchedAlgorithms"
        const val DETAIL_EXPECTED_LENGTH_MATCHES = "expectedLengthMatches"
        const val VERIFICATION_SUFFIX = ".verification"
        const val MATCH = "MATCH"
        const val MISMATCH = "MISMATCH"
        const val DEFAULT_PROGRESS_THRESHOLD_BYTES: Long = 1024L * 1024
        val DEFAULT_ALGORITHM: Algorithm = Algorithm.SHA_256
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private const val PERCENT = 100
        private const val ERROR_DETAIL = "error"
        private val HEX_SHAPE = Regex("[0-9A-Fa-f]+")
        private val BASE64_SHAPE = Regex("(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?")

        fun verificationKey(algorithm: Algorithm): String = algorithm.coreId + VERIFICATION_SUFFIX

        fun render(digest: ByteArray, representation: Representation): String = when (representation) {
            Representation.HEX_LOWER -> EncodingCodec.encode(digest, EncodingScheme.HEX)
            Representation.HEX_UPPER -> EncodingCodec.encode(digest, EncodingScheme.HEX).uppercase(Locale.ROOT)
            Representation.BASE64 -> EncodingCodec.encode(digest, EncodingScheme.BASE64)
        }

        fun matchesExpected(expected: String, digest: ByteArray): Boolean {
            val value = expected.trim()
            if (value.isEmpty()) return false
            return value.equals(render(digest, Representation.HEX_LOWER), ignoreCase = true) ||
                value == render(digest, Representation.BASE64)
        }

        fun identifyAlgorithms(expected: String): List<Algorithm> {
            val value = expected.trim()
            return when {
                isHexShaped(value) -> Algorithm.entries.filter { it.hexLength == value.length }
                isBase64Shaped(value) -> Algorithm.entries.filter { it.base64Length == value.length }
                else -> emptyList()
            }
        }

        private fun isHexShaped(value: String): Boolean = value.length % 2 == 0 && HEX_SHAPE.matches(value)

        private fun isBase64Shaped(value: String): Boolean = value.isNotEmpty() && BASE64_SHAPE.matches(value)
    }
}
