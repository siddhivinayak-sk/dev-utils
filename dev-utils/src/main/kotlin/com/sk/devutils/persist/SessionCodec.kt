package com.sk.devutils.persist

import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.UUID
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.JsonNodeFactory

class SessionFormatException(message: String) : RuntimeException(message)

class SessionCodec(
    val maxTabContentBytes: Long,
    private val secretFields: (String) -> SecretFields = { SecretFields.NONE }
) {

    private val mapper: JsonMapper = JsonMapper.builder().build()
    private val nodes: JsonNodeFactory = JsonNodeFactory.instance

    init {
        require(maxTabContentBytes >= 0) { "The per-tab size cap must not be negative" }
    }

    fun capState(state: SessionState): SessionState = state.copy(tabs = state.tabs.map(::capTab))

    fun capTab(tab: PersistedTab): PersistedTab =
        tab.copy(inputContent = capContent(tab.inputContent), secondaryText = capSecondary(tab.secondaryText))

    fun capSecondary(text: String?): String? =
        text?.takeIf { it.toByteArray(Charsets.UTF_8).size.toLong() <= maxTabContentBytes }

    fun decodeUuid(text: String?): UUID? {
        if (text.isNullOrBlank()) return null
        return try {
            UUID.fromString(text.trim())
        } catch (invalid: IllegalArgumentException) {
            null
        }
    }

    fun withoutSecrets(state: SessionState): SessionState =
        state.copy(
            tabs = state.tabs.map(::withoutSecrets),
            recipes = state.recipes.map { recipe -> recipe.copy(steps = recipe.steps.map(::withoutSecrets)) }
        )

    fun withoutSecrets(tab: PersistedTab): PersistedTab {
        val fields = secretFields(tab.utilityId)
        if (fields.isEmpty) return tab
        val content = if (fields.sensitiveInput) TabContent.Stored("") else tab.inputContent
        val secondary = if (fields.sensitiveInput) null else tab.secondaryText
        return tab.copy(options = tab.options - fields.optionKeys, inputContent = content, secondaryText = secondary)
    }

    fun withoutSecrets(step: PipelineStep): PipelineStep {
        val keys = secretFields(step.utilityId).optionKeys
        return if (keys.isEmpty()) step else step.copy(options = step.options - keys)
    }

    fun capContent(content: TabContent): TabContent =
        when (content) {
            is TabContent.Truncated -> content
            is TabContent.Stored -> capStored(content)
        }

    fun encodeStringMap(values: Map<String, String>): String {
        val node = nodes.objectNode()
        values.forEach { (key, value) -> node.put(key, value) }
        return mapper.writeValueAsString(node)
    }

    fun decodeStringMap(text: String): Map<String, String> {
        val root = parseTree(text)
        if (root == null || !root.isObject) {
            throw SessionFormatException("Expected a JSON object")
        }
        val result = LinkedHashMap<String, String>()
        for ((key, value) in root.properties()) {
            if (!value.isString) {
                throw SessionFormatException("Value of '$key' is not a string")
            }
            result[key] = value.stringValue()
        }
        return result
    }

    fun contentKind(content: TabContent): String =
        when (content) {
            is TabContent.Stored -> KIND_STORED
            is TabContent.Truncated -> KIND_TRUNCATED
        }

    fun contentText(content: TabContent): String? = (content as? TabContent.Stored)?.text

    fun originalBytes(content: TabContent): Long? = (content as? TabContent.Truncated)?.originalBytes

    fun decodeContent(kind: String, text: String?, originalBytes: Long?): TabContent =
        when (kind) {
            KIND_STORED -> TabContent.Stored(text ?: throw SessionFormatException("Stored content is missing"))
            KIND_TRUNCATED -> TabContent.Truncated(validOriginalBytes(originalBytes))
            else -> throw SessionFormatException("Unknown tab content kind '$kind'")
        }

    fun decodeLineEnding(name: String): LineEnding =
        LineEnding.entries.firstOrNull { it.name == name }
            ?: throw SessionFormatException("Unknown line ending '$name'")

    fun encodeInstant(instant: Instant): String = instant.toString()

    fun decodeInstant(text: String): Instant =
        try {
            Instant.parse(text)
        } catch (failure: DateTimeParseException) {
            throw SessionFormatException("Invalid timestamp")
        }

    private fun capStored(content: TabContent.Stored): TabContent {
        if (content.text.length.toLong() * MAX_UTF8_BYTES_PER_CHAR <= maxTabContentBytes) {
            return content
        }
        val size = content.text.toByteArray(Charsets.UTF_8).size.toLong()
        return if (size <= maxTabContentBytes) content else TabContent.Truncated(size)
    }

    private fun validOriginalBytes(originalBytes: Long?): Long {
        if (originalBytes == null || originalBytes < 0) {
            throw SessionFormatException("Truncated content size is missing or negative")
        }
        return originalBytes
    }

    private fun parseTree(text: String): JsonNode? =
        try {
            mapper.readTree(text)
        } catch (failure: JacksonException) {
            throw SessionFormatException("Malformed JSON object")
        }

    companion object {
        const val KIND_STORED: String = "STORED"
        const val KIND_TRUNCATED: String = "TRUNCATED"
        private const val MAX_UTF8_BYTES_PER_CHAR: Long = 3
    }
}
