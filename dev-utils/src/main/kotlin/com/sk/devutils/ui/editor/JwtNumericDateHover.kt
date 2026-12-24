package com.sk.devutils.ui.editor

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.jose.JwtNumericDate
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.ToolTipManager
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import tools.jackson.core.JacksonException
import tools.jackson.core.JsonToken
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.json.JsonMapper

internal class JwtNumericDateHover(private val area: PlaceholderTextArea) : AutoCloseable {
    private var parsed = false
    private var spans = emptyList<Span>()
    private val listener = object : DocumentListener {
        override fun insertUpdate(event: DocumentEvent) = invalidate()
        override fun removeUpdate(event: DocumentEvent) = invalidate()
        override fun changedUpdate(event: DocumentEvent) = invalidate()
    }

    init {
        area.document.addDocumentListener(listener)
        area.hoverTextAt = ::tooltipAt
        ToolTipManager.sharedInstance().registerComponent(area)
    }

    private fun invalidate() {
        parsed = false
        spans = emptyList()
    }

    internal fun tooltipAt(offset: Int): String? {
        if (!parsed) {
            spans = if (area.document.length <= MAX_DOCUMENT_LENGTH) {
                findDates(area.document.getText(0, area.document.length))
            } else emptyList()
            parsed = true
        }
        val span = spans.firstOrNull { offset >= it.start && offset < it.end } ?: return null
        val local = try {
            DateTimeFormatter.ISO_ZONED_DATE_TIME.format(span.instant.atZone(ZoneId.systemDefault()))
        } catch (_: DateTimeException) {
            Messages.text("editor.jwt.localDateOutOfRange")
        }
        return Messages.text("editor.jwt.numericDateTooltip", span.claim, span.instant.toString(), local)
    }

    override fun close() {
        area.document.removeDocumentListener(listener)
        area.hoverTextAt = null
        invalidate()
    }

    private data class Span(val start: Int, val end: Int, val claim: String, val instant: Instant)

    private companion object {
        const val MAX_DOCUMENT_LENGTH = 65_536
        const val MAX_NUMBER_LENGTH = 128
        val CLAIMS = setOf("iat", "nbf", "exp")
        val mapper = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()

        fun findDates(text: String): List<Span> = try {
            mapper.createParser(text).use { parser ->
                if (parser.nextToken() != JsonToken.START_OBJECT) return emptyList()
                val found = mutableListOf<Span>()
                var token = parser.nextToken()
                while (token == JsonToken.PROPERTY_NAME) {
                    val name = parser.currentName()
                    val value = parser.nextToken() ?: return emptyList()
                    if (name in CLAIMS && (value == JsonToken.VALUE_NUMBER_INT || value == JsonToken.VALUE_NUMBER_FLOAT)) {
                        val number = parser.string
                        val start = parser.currentTokenLocation().charOffset
                        if (number.length <= MAX_NUMBER_LENGTH && start >= 0 && start <= Int.MAX_VALUE &&
                            text.startsWith(number, start.toInt())) {
                            val decimal = try {
                                BigDecimal(number)
                            } catch (_: NumberFormatException) {
                                null
                            }
                            decimal?.let(JwtNumericDate::toInstant)?.let { instant ->
                                found += Span(start.toInt(), start.toInt() + number.length, name, instant)
                            }
                        }
                    }
                    parser.skipChildren()
                    token = parser.nextToken()
                }
                if (token != JsonToken.END_OBJECT || parser.nextToken() != null) emptyList() else found
            }
        } catch (_: JacksonException) {
            emptyList()
        }
    }
}
