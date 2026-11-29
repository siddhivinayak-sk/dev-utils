package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.analysis.HashIdentification
import com.sk.cryptoutils.crypto.analysis.HashIdentifier
import com.sk.cryptoutils.crypto.analysis.HashMatch
import com.sk.cryptoutils.crypto.hash.HashProvider
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.crypto.CryptoOperationCancelled
import com.sk.devutils.util.inspect.HashGeneratorTool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Base64
import java.util.Locale

class HashIdentifierTool(
    hashGeneratorAlgorithmIds: List<String> = defaultHashGeneratorIds()
) : Utility {

    enum class Encoding { HEX_LOWER, HEX_UPPER, HEX_MIXED, BASE64, BASE64URL, MODULAR_CRYPT, LDAP, UNKNOWN }

    private class LineReport(
        val number: Int,
        val identification: HashIdentification,
        val encoding: Encoding,
        val bitLength: Int?,
        val formatPrefix: String?,
        val generatorIds: List<String>
    ) {
        val digest: String get() = identification.input
        val candidates: List<HashMatch> get() = identification.candidates
        val identified: Boolean get() = candidates.isNotEmpty()
    }

    val hashGeneratorAlgorithmIds: List<String> = hashGeneratorAlgorithmIds.toList()

    private val generatorIdsByName: Map<String, String> = LinkedHashMap<String, String>().apply {
        hashGeneratorAlgorithmIds.forEach { putIfAbsent(compactName(it), it) }
    }

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = message("name"),
        category = UtilityCategory.SECURITY,
        summary = message("summary"),
        inputKind = InputKind.TEXT,
        options = emptyList(),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = true,
        autoRunDefault = true
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> =
        if (linesOf(request).isEmpty()) listOf(emptyFinding()) else emptyList()

    override fun run(request: UtilityRequest): UtilityResult {
        val lines = linesOf(request)
        require(lines.isNotEmpty()) { message("input.empty") }
        val reports = lines.mapIndexed { index, line ->
            if (request.cancellation.cancelled) throw CryptoOperationCancelled(ID)
            reportOf(index + 1, HashIdentifier.identify(line))
        }
        request.progress.report(COMPLETE)
        val multiple = reports.size > 1
        val output = reports.joinToString(BLOCK_SEPARATOR) { renderBlock(it, multiple) }
        val warnings = reports.filterNot { it.identified }.map {
            if (multiple) message("warning.noMatchLine", it.number.toString()) else message("warning.noMatch")
        }
        val preview = if (multiple) groupedPreview(reports) else tablePreview(reports.single())
        return UtilityResult(output.toByteArray(request.charset), SyntaxStyle.NONE, detailsOf(reports), warnings, preview)
    }

    override fun supportsStreaming(): Boolean = false

    private fun linesOf(request: UtilityRequest): List<String> =
        String(request.input, request.charset).lines().map { it.trim() }.filter { it.isNotEmpty() }

    private fun emptyFinding(): UtilityFinding = UtilityFinding(null, message("input.empty"), emptyList(), null)

    private fun reportOf(number: Int, identification: HashIdentification): LineReport {
        val value = identification.input
        val encoding = encodingOf(value, identification.charset)
        val generatorIds = identification.candidates.mapNotNull { generatorIdFor(it.name) }.distinct()
        return LineReport(number, identification, encoding, bitLengthOf(value, encoding), prefixOf(value, encoding), generatorIds)
    }

    private fun encodingOf(value: String, charset: String): Encoding = when (charset) {
        CHARSET_STRUCTURED -> if (value.startsWith(LDAP_OPEN)) Encoding.LDAP else Encoding.MODULAR_CRYPT
        CHARSET_HEX -> hexCaseOf(value)
        CHARSET_BASE64 -> base64VariantOf(value)
        else -> Encoding.UNKNOWN
    }

    private fun hexCaseOf(value: String): Encoding {
        val upper = value.any { it in 'A'..'F' }
        val lower = value.any { it in 'a'..'f' }
        return when {
            upper && lower -> Encoding.HEX_MIXED
            upper -> Encoding.HEX_UPPER
            else -> Encoding.HEX_LOWER
        }
    }

    private fun base64VariantOf(value: String): Encoding {
        val urlSafe = value.any { it == '-' || it == '_' }
        return when {
            decodedSize(value, urlSafe) == null -> Encoding.UNKNOWN
            urlSafe -> Encoding.BASE64URL
            else -> Encoding.BASE64
        }
    }

    private fun bitLengthOf(value: String, encoding: Encoding): Int? = when (encoding) {
        Encoding.HEX_LOWER, Encoding.HEX_UPPER, Encoding.HEX_MIXED -> value.length * HEX_BITS
        Encoding.BASE64 -> decodedSize(value, false)?.times(BYTE_BITS)
        Encoding.BASE64URL -> decodedSize(value, true)?.times(BYTE_BITS)
        Encoding.MODULAR_CRYPT, Encoding.LDAP, Encoding.UNKNOWN -> null
    }

    private fun decodedSize(value: String, urlSafe: Boolean): Int? {
        val decoder = if (urlSafe) Base64.getUrlDecoder() else Base64.getDecoder()
        return try {
            decoder.decode(value).size
        } catch (invalid: IllegalArgumentException) {
            null
        }
    }

    private fun prefixOf(value: String, encoding: Encoding): String? =
        if (encoding == Encoding.MODULAR_CRYPT || encoding == Encoding.LDAP) PREFIX_PATTERN.find(value)?.value else null

    private fun generatorIdFor(candidateName: String): String? {
        generatorIdsByName[compactName(candidateName)]?.let { return it }
        val base = SIZE_SUFFIX.replace(candidateName, "")
        return if (base != candidateName) generatorIdsByName[compactName(base)] else null
    }

    private fun renderBlock(report: LineReport, multiple: Boolean): String {
        val lines = mutableListOf<String>()
        lines += if (multiple) {
            message("line.label", report.number.toString(), report.digest)
        } else {
            "${message("row.input")}: ${report.digest}"
        }
        lines += "${message("row.encoding")}: ${encodingLabel(report.encoding)}"
        report.formatPrefix?.let { lines += "${message("row.format")}: $it" }
        lines += "${message("row.bitLength")}: ${bitLabel(report.bitLength)}"
        if (!report.identified) {
            lines += message("result.none")
            return lines.joinToString(LINE_FEED)
        }
        lines += message("line.candidates", report.candidates.size.toString())
        report.candidates.forEachIndexed { index, candidate ->
            lines += message(
                "line.candidate",
                (index + 1).toString(),
                candidate.name,
                candidate.group,
                candidate.confidence.toString(),
                candidate.matchingRule
            )
        }
        report.generatorIds.firstOrNull()?.let { lines += "${message("row.hashGenerator")}: $it" }
        return lines.joinToString(LINE_FEED)
    }

    private fun tablePreview(report: LineReport): PreviewModel.KeyValueTable {
        val rows = mutableListOf(
            message("row.input") to report.digest,
            message("row.encoding") to encodingLabel(report.encoding)
        )
        report.formatPrefix?.let { rows += message("row.format") to it }
        rows += message("row.bitLength") to bitLabel(report.bitLength)
        if (!report.identified) rows += message("row.result") to message("result.none")
        report.candidates.forEachIndexed { index, candidate ->
            rows += message("row.candidate", (index + 1).toString(), candidate.name) to candidateValue(candidate)
        }
        report.generatorIds.firstOrNull()?.let { rows += message("row.hashGenerator") to it }
        return PreviewModel.KeyValueTable(rows)
    }

    private fun groupedPreview(reports: List<LineReport>): PreviewModel.GroupedLists {
        val groups = LinkedHashMap<String, List<String>>()
        reports.forEach { report ->
            val label = message("line.label", report.number.toString(), abbreviate(report.digest))
            val items = mutableListOf(
                "${message("row.encoding")}: ${encodingLabel(report.encoding)}",
                "${message("row.bitLength")}: ${bitLabel(report.bitLength)}"
            )
            if (!report.identified) items += message("result.none")
            report.candidates.forEachIndexed { index, candidate ->
                items += "${message("row.candidate", (index + 1).toString(), candidate.name)}: ${candidateValue(candidate)}"
            }
            groups[label] = items
        }
        return PreviewModel.GroupedLists(groups)
    }

    private fun candidateValue(candidate: HashMatch): String =
        message("row.candidateValue", candidate.confidence.toString(), candidate.group, candidate.matchingRule)

    private fun detailsOf(reports: List<LineReport>): Map<String, String> {
        val details = linkedMapOf(
            DETAIL_LINE_COUNT to reports.size.toString(),
            DETAIL_IDENTIFIED_COUNT to reports.count { it.identified }.toString()
        )
        putLineDetails(details, "", reports.first())
        if (reports.size > 1) reports.forEach { putLineDetails(details, "$DETAIL_LINE_PREFIX${it.number}.", it) }
        return details
    }

    private fun putLineDetails(details: MutableMap<String, String>, prefix: String, report: LineReport) {
        details[prefix + DETAIL_DIGEST] = report.digest
        details[prefix + DETAIL_BIT_LENGTH] = report.bitLength?.toString() ?: NOT_APPLICABLE
        details[prefix + DETAIL_ENCODING] = report.encoding.name
        report.formatPrefix?.let { details[prefix + DETAIL_FORMAT_PREFIX] = it }
        details[prefix + DETAIL_TOP_CANDIDATE] = report.candidates.firstOrNull()?.name ?: NO_CANDIDATE
        details[prefix + DETAIL_CANDIDATE_COUNT] = report.candidates.size.toString()
        details[prefix + DETAIL_CANDIDATES] = report.candidates.joinToString(LIST_SEPARATOR) { it.name }
        report.generatorIds.firstOrNull()?.let { details[prefix + DETAIL_HASH_GENERATOR_ALGORITHM] = it }
        if (report.generatorIds.isNotEmpty()) {
            details[prefix + DETAIL_HASH_GENERATOR_ALGORITHMS] = report.generatorIds.joinToString(LIST_SEPARATOR)
        }
    }

    private fun encodingLabel(encoding: Encoding): String = message("encoding.${encoding.name}")

    private fun bitLabel(bits: Int?): String = bits?.toString() ?: message("value.notApplicable")

    private fun abbreviate(value: String): String =
        if (value.length <= LABEL_LIMIT) value else value.take(LABEL_LIMIT) + ELLIPSIS

    private fun message(suffix: String, vararg args: Any): String = Messages.text("$KEY_PREFIX.$suffix", *args)

    companion object {
        const val ID = "hash-identifier"
        const val DETAIL_LINE_COUNT = "lineCount"
        const val DETAIL_IDENTIFIED_COUNT = "identifiedCount"
        const val DETAIL_DIGEST = "digest"
        const val DETAIL_BIT_LENGTH = "bitLength"
        const val DETAIL_ENCODING = "encoding"
        const val DETAIL_FORMAT_PREFIX = "formatPrefix"
        const val DETAIL_TOP_CANDIDATE = "topCandidate"
        const val DETAIL_CANDIDATE_COUNT = "candidateCount"
        const val DETAIL_CANDIDATES = "candidates"
        const val DETAIL_HASH_GENERATOR_ALGORITHM = "hashGeneratorAlgorithm"
        const val DETAIL_HASH_GENERATOR_ALGORITHMS = "hashGeneratorAlgorithms"
        const val DETAIL_LINE_PREFIX = "line."
        const val NOT_APPLICABLE = "n/a"
        const val NO_CANDIDATE = "none"
        private const val KEY_PREFIX = "utility.$ID"
        private const val CHARSET_STRUCTURED = "structured"
        private const val CHARSET_HEX = "hexadecimal"
        private const val CHARSET_BASE64 = "base64"
        private const val LDAP_OPEN = "{"
        private const val LIST_SEPARATOR = ", "
        private const val LINE_FEED = "\n"
        private const val BLOCK_SEPARATOR = "\n\n"
        private const val ELLIPSIS = "..."
        private const val LABEL_LIMIT = 32
        private const val HEX_BITS = 4
        private const val BYTE_BITS = 8
        private const val COMPLETE = 100
        private val PREFIX_PATTERN = Regex("^(?:\\{[^}]*}|\\$[^$]*\\$|[A-Za-z0-9_]+\\$)")
        private val SIZE_SUFFIX = Regex("-\\d+$")

        fun defaultHashGeneratorIds(): List<String> =
            HashProvider().algorithms().filter { it.category == OperationCategory.HASH }.map { it.id }

        fun hashGeneratorOptions(details: Map<String, String>): Map<String, String> =
            details[DETAIL_HASH_GENERATOR_ALGORITHMS]?.let { mapOf(HashGeneratorTool.ALGORITHMS to it) } ?: emptyMap()

        private fun compactName(name: String): String =
            name.uppercase(Locale.ROOT).filter { it.isLetterOrDigit() || it == '/' }
    }
}
