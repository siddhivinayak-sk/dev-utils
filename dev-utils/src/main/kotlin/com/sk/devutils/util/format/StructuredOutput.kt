package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.spi.SyntaxStyle
import tools.jackson.core.JacksonException
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.json.JsonFactory
import tools.jackson.core.util.DefaultIndenter
import tools.jackson.core.util.DefaultPrettyPrinter
import tools.jackson.core.util.Separators
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.cfg.JsonNodeFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.MissingNode

enum class StructuredFormat(val displayName: String) {
    JSON("JSON"),
    XML("XML"),
    YAML("YAML")
}

sealed interface StructuredOutcome {
    data class Formatted(val format: StructuredFormat, val text: String) : StructuredOutcome
    data class Invalid(val format: StructuredFormat) : StructuredOutcome
}

object StructuredOutput {
    private const val BYTE_ORDER_MARK = '\uFEFF'
    private const val LINE_FEED = "\n"
    private const val INDENT = "  "
    private const val DOCUMENT_START = "---"

    private val jsonMapper: JsonMapper = JsonMapper.builder(
        JsonFactory.builder().streamReadConstraints(
            StreamReadConstraints.builder()
                .maxNestingDepth(JsonYamlDocuments.MAX_NESTING_DEPTH)
                .maxDocumentLength(JsonYamlDocuments.MAX_CODE_POINTS.toLong())
                .maxTokenCount(JsonYamlDocuments.MAX_TOKEN_COUNT)
                .build()
        ).build()
    )
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
        .build()

    fun detect(text: String, style: SyntaxStyle): StructuredFormat? {
        when (style) {
            SyntaxStyle.JSON -> return StructuredFormat.JSON
            SyntaxStyle.XML -> return StructuredFormat.XML
            SyntaxStyle.YAML -> return StructuredFormat.YAML
            SyntaxStyle.NONE -> Unit
            else -> return null
        }
        return when (text.firstOrNull { !it.isWhitespace() && it != BYTE_ORDER_MARK }) {
            '{', '[' -> StructuredFormat.JSON
            '<' -> StructuredFormat.XML
            else -> null
        }
    }

    fun format(text: String, style: SyntaxStyle, cancellation: CancellationToken = CancellationToken.NEVER): StructuredOutcome? {
        val format = detect(text, style) ?: return null
        val formatted = try {
            when (format) {
                StructuredFormat.JSON -> formatJson(text)
                StructuredFormat.XML -> formatXml(text, cancellation)
                StructuredFormat.YAML -> formatYaml(text, cancellation)
            }
        } catch (invalid: JacksonException) {
            null
        } catch (invalid: XmlFormatterParseFailure) {
            null
        } catch (invalid: JsonYamlDocuments.SyntaxFailure) {
            null
        } catch (invalid: IllegalStateException) {
            null
        }
        return if (formatted == null) StructuredOutcome.Invalid(format) else StructuredOutcome.Formatted(format, formatted)
    }

    private fun formatJson(text: String): String? {
        val node: JsonNode = jsonMapper.readTree(text.trimStart(BYTE_ORDER_MARK))
        if (node is MissingNode) return null
        val indenter = DefaultIndenter(INDENT, LINE_FEED)
        val separators = Separators.createDefaultInstance()
            .withObjectNameValueSpacing(Separators.Spacing.AFTER)
            .withObjectEmptySeparator("")
            .withArrayEmptySeparator("")
        val printer = DefaultPrettyPrinter(separators).withObjectIndenter(indenter).withArrayIndenter(indenter)
        return jsonMapper.writer().with(printer).writeValueAsString(node)
    }

    private fun formatXml(text: String, cancellation: CancellationToken): String =
        XmlFormatterWriter(XmlFormatterSettings(), cancellation).write(XmlFormatterParsing.parse(text, cancellation))

    private fun formatYaml(text: String, cancellation: CancellationToken): String? {
        val documents = JsonYamlDocuments.readYaml(text.trimStart(BYTE_ORDER_MARK), cancellation)
        if (documents.none { it.isContainer }) return null
        val marked = text.trimStart(BYTE_ORDER_MARK).trimStart().startsWith(DOCUMENT_START)
        return JsonYamlDocuments.writeYaml(documents, marked, cancellation)
    }
}
