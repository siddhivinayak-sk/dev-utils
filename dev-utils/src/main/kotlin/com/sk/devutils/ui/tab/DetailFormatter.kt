package com.sk.devutils.ui.tab

import com.fasterxml.jackson.core.util.DefaultIndenter
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter
import com.fasterxml.jackson.databind.ObjectMapper
import com.sk.devutils.i18n.Messages
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

data class DetailRow(val key: String, val label: String, val value: String, val rawValue: String)

object DetailFormatter {
    const val UTILITY_PREFIX = "utility."
    const val DETAIL_INFIX = ".detail."
    const val SHARED_PREFIX = "detail."

    private const val NUMBER_MARK = "#"
    private const val WILDCARD = "*"
    private const val SEPARATOR = "."
    private const val TRUE_VALUE = "true"
    private const val FALSE_VALUE = "false"
    private const val CONTINUATION_INDENT = "  "
    private const val TIME_SEPARATOR = " \u00b7 "
    private val BYTE_SUFFIXES = listOf("Bytes", "Size")
    private val COUNT_KEYS = setOf("characterSetSize", "wordlistSize", "poolSize")
    private val DIGITS = Regex("\\d+")
    private val INSTANT = Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z")
    private val CAMEL_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])")
    private val SEPARATORS = Regex("[._\\-\\s]+")
    private val TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z", Locale.ENGLISH)
    private val mapper = ObjectMapper()
    private val printer = DefaultPrettyPrinter().withObjectIndenter(DefaultIndenter("  ", "\n"))

    fun labelKey(utilityId: String, key: String): String = "$UTILITY_PREFIX$utilityId$DETAIL_INFIX$key"

    fun sharedKey(key: String): String = SHARED_PREFIX + key

    fun labelOrNull(utilityId: String, key: String, locale: Locale = Messages.activeLocale): String? {
        val scopes = listOf(UTILITY_PREFIX + utilityId + DETAIL_INFIX, SHARED_PREFIX)
        val candidates = candidatesOf(key)
        for (candidate in candidates) {
            for (scope in scopes) {
                val text = Messages.textOrNull(locale, scope + candidate.pattern, *candidate.arguments.toTypedArray())
                if (text != null) return text
            }
        }
        return null
    }

    fun label(utilityId: String, key: String, locale: Locale = Messages.activeLocale): String =
        labelOrNull(utilityId, key, locale) ?: humanizedKey(key)

    fun humanizedKey(key: String): String {
        val words = key.split(SEPARATORS)
            .filter { it.isNotEmpty() }
            .flatMap { it.split(CAMEL_BOUNDARY) }
            .map { it.lowercase(Locale.ROOT) }
        return words.joinToString(" ").replaceFirstChar { it.titlecase(Locale.ROOT) }
    }

    fun format(
        utilityId: String,
        key: String,
        value: String,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Messages.activeLocale
    ): DetailRow = DetailRow(key, label(utilityId, key, locale), display(key, value, zone, locale), value)

    fun rows(
        utilityId: String,
        details: Map<String, String>,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Messages.activeLocale
    ): List<DetailRow> = details.map { (key, value) -> format(utilityId, key, value, zone, locale) }

    fun display(key: String, value: String, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Messages.activeLocale): String {
        if (value == TRUE_VALUE) return Messages.text(locale, "detail.value.yes")
        if (value == FALSE_VALUE) return Messages.text(locale, "detail.value.no")
        if (value.isEmpty()) return Messages.text(locale, "detail.value.empty")
        if (isByteKey(key) && DIGITS.matches(value)) {
            val bytes = value.toLongOrNull()
            if (bytes != null) return ByteSizes.describe(bytes)
        }
        if (INSTANT.matches(value)) return instantText(value, zone) ?: value
        return value
    }

    fun asText(rows: List<DetailRow>): String =
        rows.joinToString("\n") { row ->
            val lines = row.value.split("\n")
            val head = "${row.label}: ${lines.first()}"
            if (lines.size == 1) head else head + "\n" + lines.drop(1).joinToString("\n") { CONTINUATION_INDENT + it }
        }

    fun asJson(details: Map<String, String>): String =
        mapper.writer(printer).writeValueAsString(LinkedHashMap(details))

    private fun isByteKey(key: String): Boolean =
        key !in COUNT_KEYS && BYTE_SUFFIXES.any { key.endsWith(it) && key.length > it.length }

    private fun instantText(value: String, zone: ZoneId): String? =
        try {
            val instant = Instant.parse(value)
            val utc = TIME_FORMAT.format(ZonedDateTime.ofInstant(instant, ZoneId.of("UTC")))
            val local = TIME_FORMAT.format(ZonedDateTime.ofInstant(instant, zone))
            utc + TIME_SEPARATOR + local
        } catch (failure: DateTimeParseException) {
            null
        }

    private class Candidate(val pattern: String, val arguments: List<String>)

    private fun candidatesOf(key: String): List<Candidate> {
        val result = ArrayList<Candidate>()
        result += Candidate(key, emptyList())
        val segments = key.split(SEPARATOR)
        val numbers = segments.filter { DIGITS.matches(it) }
        val normalized = segments.map { if (DIGITS.matches(it)) NUMBER_MARK else it }
        if (numbers.isNotEmpty()) result += Candidate(normalized.joinToString(SEPARATOR), numbers)
        normalized.forEachIndexed { index, segment ->
            if (segment != NUMBER_MARK) {
                val pattern = normalized.mapIndexed { at, text -> if (at == index) WILDCARD else text }
                result += Candidate(pattern.joinToString(SEPARATOR), numbers + segment)
            }
        }
        return result
    }
}
