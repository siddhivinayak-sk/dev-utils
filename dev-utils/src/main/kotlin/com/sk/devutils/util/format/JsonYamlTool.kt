package com.sk.devutils.util.format
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.ReverseRule
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory
class JsonYamlTool : Utility {
    enum class Direction { JSON_TO_YAML, YAML_TO_JSON }
    private data class Settings(
        val direction: Direction,
        val jsonIndent: Int,
        val multiDocument: Boolean,
        val documentStartMarker: Boolean
    )
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.json-yaml.name"),
        category = UtilityCategory.FORMATTING,
        summary = Messages.text("utility.json-yaml.summary"),
        inputKind = InputKind.TEXT_OR_FILE,
        options = listOf(
            UtilityOption.Choice(
                DIRECTION,
                Messages.text("utility.json-yaml.option.direction"),
                Direction.entries.map { it.name },
                Direction.JSON_TO_YAML.name
            ),
            UtilityOption.IntRange(
                JSON_INDENT,
                Messages.text("utility.json-yaml.option.jsonIndent"),
                MIN_JSON_INDENT,
                MAX_JSON_INDENT,
                DEFAULT_JSON_INDENT,
                OptionCondition.Equals(DIRECTION, Direction.YAML_TO_JSON.name)
            ),
            UtilityOption.Toggle(MULTI_DOCUMENT, Messages.text("utility.json-yaml.option.multiDocument"), false),
            UtilityOption.Toggle(
                DOCUMENT_START_MARKER,
                Messages.text("utility.json-yaml.option.documentStartMarker"),
                false,
                OptionCondition.Equals(DIRECTION, Direction.JSON_TO_YAML.name)
            )
        ),
        syntaxStyle = SyntaxStyle.JSON,
        isSecurityTool = false,
        autoRunDefault = true,
        reverse = ReverseRule(DIRECTION, mapOf(Direction.JSON_TO_YAML.name to Direction.YAML_TO_JSON.name, Direction.YAML_TO_JSON.name to Direction.JSON_TO_YAML.name))
    )
    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        val text = String(request.input, request.charset)
        return try {
            readSource(settings, text, request.cancellation)
            emptyList()
        } catch (failure: JsonYamlDocuments.SyntaxFailure) {
            listOf(syntaxFinding(settings.direction, failure.error))
        }
    }
    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        val text = String(request.input, request.charset)
        val documents = try {
            readSource(settings, text, request.cancellation)
        } catch (failure: JsonYamlDocuments.SyntaxFailure) {
            throw JsonYamlFormatFailure(sourceName(settings.direction), failure.error.position, failure.error.detail, failure)
        }
        checkCancelled(request.cancellation)
        return when (settings.direction) {
            Direction.JSON_TO_YAML -> toYaml(documents.single(), settings, request)
            Direction.YAML_TO_JSON -> toJson(documents, settings, request)
        }
    }
    override fun supportsStreaming(): Boolean = false
    private fun readSource(settings: Settings, text: String, cancellation: CancellationToken): List<JsonNode> =
        when (settings.direction) {
            Direction.JSON_TO_YAML -> listOf(JsonYamlDocuments.readJson(text))
            Direction.YAML_TO_JSON -> JsonYamlDocuments.readYaml(text, cancellation)
        }
    private fun toYaml(root: JsonNode, settings: Settings, request: UtilityRequest): UtilityResult {
        val documents = jsonToYamlDocuments(root, settings.multiDocument)
        val yaml = JsonYamlDocuments.writeYaml(documents, settings.documentStartMarker, request.cancellation)
        val details = linkedMapOf(
            DETAIL_DIRECTION to settings.direction.name,
            DETAIL_DOCUMENTS to documents.size.toString()
        )
        return UtilityResult(yaml.toByteArray(request.charset), SyntaxStyle.YAML, details, emptyList(), null)
    }
    private fun toJson(documents: List<JsonNode>, settings: Settings, request: UtilityRequest): UtilityResult {
        val root = yamlDocumentsToJson(documents, settings.multiDocument)
        val json = JsonYamlDocuments.writeJson(root, settings.jsonIndent)
        val details = linkedMapOf(
            DETAIL_DIRECTION to settings.direction.name,
            DETAIL_DOCUMENTS to documents.size.toString(),
            DETAIL_JSON_INDENT to settings.jsonIndent.toString()
        )
        return UtilityResult(json.toByteArray(request.charset), SyntaxStyle.JSON, details, emptyList(), null)
    }
    private fun syntaxFinding(direction: Direction, error: JsonYamlDocuments.SyntaxError): UtilityFinding {
        val key = if (direction == Direction.JSON_TO_YAML) "utility.json-yaml.reason.json" else "utility.json-yaml.reason.yaml"
        return UtilityFinding(null, Messages.text(key, error.detail), emptyList(), error.position)
    }
    private fun sourceName(direction: Direction): String = if (direction == Direction.JSON_TO_YAML) "JSON" else "YAML"
    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { option -> options[option.key]?.let { checkOption(option, it) } }
    private fun checkOption(option: UtilityOption, value: String): UtilityFinding? = when (option) {
        is UtilityOption.Choice ->
            if (value in option.values) null else UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
        is UtilityOption.Toggle ->
            if (value == TRUE_VALUE || value == FALSE_VALUE) {
                null
            } else {
                UtilityFinding(option.key, Messages.text("option.invalid.toggle"), listOf(TRUE_VALUE, FALSE_VALUE), null)
            }
        is UtilityOption.IntRange -> indentFinding(option, value)
        else -> null
    }
    private fun indentFinding(option: UtilityOption.IntRange, value: String): UtilityFinding? {
        val number = value.trim().toIntOrNull()
        if (number != null && number in option.min..option.max) return null
        val min = option.min.toString()
        val max = option.max.toString()
        val allowed = listOf(Messages.text("option.allowed.range", min, max))
        return UtilityFinding(option.key, Messages.text("option.invalid.integer", min, max), allowed, null)
    }
    private fun settingsOf(options: Map<String, String>): Settings = Settings(
        direction = Direction.valueOf(options[DIRECTION] ?: Direction.JSON_TO_YAML.name),
        jsonIndent = options[JSON_INDENT]?.trim()?.toInt() ?: DEFAULT_JSON_INDENT,
        multiDocument = options[MULTI_DOCUMENT] == TRUE_VALUE,
        documentStartMarker = options[DOCUMENT_START_MARKER] == TRUE_VALUE
    )
    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw JsonYamlDocuments.Cancelled()
    }
    companion object {
        const val ID = "json-yaml"
        const val DIRECTION = "direction"
        const val JSON_INDENT = "jsonIndent"
        const val MULTI_DOCUMENT = "multiDocument"
        const val DOCUMENT_START_MARKER = "documentStartMarker"
        const val DETAIL_DIRECTION = "direction"
        const val DETAIL_DOCUMENTS = "documents"
        const val DETAIL_JSON_INDENT = "jsonIndent"
        const val MIN_JSON_INDENT = 0
        const val MAX_JSON_INDENT = 8
        const val DEFAULT_JSON_INDENT = 2
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        fun jsonToYamlDocuments(root: JsonNode, multiDocument: Boolean): List<JsonNode> =
            if (multiDocument && root.isArray) root.toList() else listOf(root)
        fun yamlDocumentsToJson(documents: List<JsonNode>, multiDocument: Boolean): JsonNode =
            if (!multiDocument && documents.size == 1) {
                documents.single()
            } else {
                JsonNodeFactory.instance.arrayNode().addAll(documents)
            }
        fun jsonToYaml(json: String, multiDocument: Boolean = false, documentStartMarker: Boolean = false): String =
            JsonYamlDocuments.writeYaml(jsonToYamlDocuments(JsonYamlDocuments.readJson(json), multiDocument), documentStartMarker)
        fun yamlToJson(yaml: String, jsonIndent: Int = DEFAULT_JSON_INDENT, multiDocument: Boolean = false): String =
            JsonYamlDocuments.writeJson(yamlDocumentsToJson(JsonYamlDocuments.readYaml(yaml), multiDocument), jsonIndent)
    }
}
