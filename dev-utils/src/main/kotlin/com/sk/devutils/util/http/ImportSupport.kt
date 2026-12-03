package com.sk.devutils.util.http

import com.sk.devutils.util.format.JsonYamlDocuments
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import tools.jackson.core.JacksonException
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.json.JsonFactory
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.MissingNode

data class ImportReport(
    val imported: List<String> = emptyList(),
    val ignored: List<Pair<String, String>> = emptyList(),
    val notes: List<String> = emptyList()
) {
    fun render(): String = buildString {
        appendLine("Imported (${imported.size}):")
        imported.forEach { appendLine("  $it") }
        appendLine("Ignored (${ignored.size}):")
        ignored.forEach { (item, reason) -> appendLine("  $item: $reason") }
        notes.forEach { appendLine(it) }
    }.trimEnd()
}

class ImportException(message: String, val line: Int? = null, val column: Int? = null) : RuntimeException(message)

object ImportLimits {
    const val DEFAULT_MAX_BYTES: Long = 50L * 1024 * 1024
}

internal class ReportBuilder {
    private val imported = mutableListOf<String>()
    private val ignored = linkedSetOf<Pair<String, String>>()
    private val notes = linkedSetOf<String>()

    fun imported(item: String) {
        imported += item
    }

    fun ignored(item: String, reason: String) {
        ignored += item to reason
    }

    fun note(text: String) {
        notes += text
    }

    fun build(): ImportReport = ImportReport(imported.toList(), ignored.toList(), notes.toList())
}

internal object ImportSupport {
    private val nodes: JsonNodeFactory = JsonNodeFactory.instance

    fun readFile(path: Path, maxBytes: Long): String {
        val size = Files.size(path)
        if (size > maxBytes) throw tooLarge(maxBytes)
        return Files.readString(path, StandardCharsets.UTF_8)
    }

    fun checkSize(text: String, maxBytes: Long) {
        if (text.length.toLong() > maxBytes) throw tooLarge(maxBytes)
        if (text.length.toLong() * 3 > maxBytes && text.toByteArray(StandardCharsets.UTF_8).size > maxBytes) {
            throw tooLarge(maxBytes)
        }
    }

    private fun tooLarge(maxBytes: Long) =
        ImportException("The file exceeds the maximum import size of $maxBytes bytes")

    fun parseJson(text: String, maxBytes: Long): JsonNode {
        checkSize(text, maxBytes)
        val constraints = StreamReadConstraints.builder()
            .maxNestingDepth(JsonYamlDocuments.MAX_NESTING_DEPTH)
            .maxDocumentLength(maxBytes)
            .maxStringLength(Int.MAX_VALUE)
            .build()
        val mapper = JsonMapper.builder(JsonFactory.builder().streamReadConstraints(constraints).build()).build()
        return try {
            val node = mapper.readTree(text.removePrefix("\uFEFF"))
            if (node == null || node is MissingNode) throw ImportException("The file is empty", 1, 1)
            node
        } catch (failure: JacksonException) {
            throw syntax(failure)
        }
    }

    fun parseYamlOrJson(text: String, maxBytes: Long): JsonNode {
        checkSize(text, maxBytes)
        val trimmed = text.removePrefix("\uFEFF").trimStart()
        if (trimmed.startsWith("{")) return parseJson(text, maxBytes)
        return try {
            val documents = JsonYamlDocuments.readYaml(text.removePrefix("\uFEFF"))
            if (documents.size != 1) {
                throw ImportException("The file must hold exactly one YAML document, found ${documents.size}")
            }
            documents[0]
        } catch (failure: JsonYamlDocuments.SyntaxFailure) {
            throw syntax(failure)
        }
    }

    private fun syntax(failure: Throwable): ImportException {
        val error = JsonYamlDocuments.syntaxErrorOf(failure)
        val where = error.position?.let { " at line ${it.line}, column ${it.column}" }.orEmpty()
        return ImportException("Invalid document$where: ${error.detail}", error.position?.line, error.position?.column)
    }

    fun text(node: JsonNode?, key: String): String? = scalar(node?.get(key))

    fun scalar(node: JsonNode?): String? = when {
        node == null -> null
        node.isString -> node.stringValue()
        node.isNumber || node.isBoolean -> node.asString()
        else -> null
    }

    fun flag(node: JsonNode?, key: String): Boolean = node?.get(key)?.let { it.isBoolean && it.booleanValue() } ?: false

    fun elements(node: JsonNode?): List<JsonNode> = if (node != null && node.isArray) node.toList() else emptyList()

    fun typeName(node: JsonNode): String = when {
        node.isObject -> "an object"
        node.isArray -> "an array"
        node.isString -> "a string"
        else -> "a scalar value"
    }

    fun objectNode() = nodes.objectNode()

    fun arrayNode() = nodes.arrayNode()
}
