package com.sk.devutils.util.format

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

internal object JsonSchemaGenerator {
    private const val MAX_OUTPUT_BYTES = 4 * 1024 * 1024
    private const val DRAFT = "https://json-schema.org/draft/2020-12/schema"
    private val mapper = JsonMapper()

    fun validate(text: String, request: UtilityRequest): List<UtilityFinding> =
        try {
            BoundedJsonDocument.parse(text, request)
            emptyList()
        } catch (failure: BoundedJsonDocument.Failure) {
            listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), failure.position))
        }

    fun run(text: String, request: UtilityRequest): UtilityResult {
        val root = try {
            BoundedJsonDocument.parse(text, request)
        } catch (failure: BoundedJsonDocument.Failure) {
            throw IllegalArgumentException(failure.message, failure)
        }
        val schema = linkedMapOf<String, Any>("\$schema" to DRAFT)
        schema.putAll(infer(listOf(root), request))
        val output = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(schema)
        val encoded = request.charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(output))
        require(encoded.remaining() <= MAX_OUTPUT_BYTES) { text("error.size") }
        BoundedJsonDocument.checkCancelled(request)
        val loaded = when (val result = JsonFormatterSchema.load(output)) {
            is JsonFormatterSchemaLoad.Loaded -> result
            is JsonFormatterSchemaLoad.Invalid -> throw IllegalStateException(text("error.validation", result.reason))
        }
        val errors = JsonFormatterSchema.validate(loaded.schema, JsonFormatterSchema.readDocument(text))
        check(errors.isEmpty()) { text("error.validation", errors.first().message) }
        BoundedJsonDocument.checkCancelled(request)
        val bytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
        return UtilityResult(bytes, SyntaxStyle.JSON, mapOf("mode" to JsonFormatterTool.MODE_GENERATE_SCHEMA),
            listOf(text("warning")), null, fileExtension = "json", mediaType = "application/schema+json")
    }

    private fun infer(samples: List<JsonNode>, request: UtilityRequest): Map<String, Any> {
        BoundedJsonDocument.checkCancelled(request)
        val groups = samples.groupBy(::type)
        if (groups.size > 1) return mapOf("anyOf" to groups.values.map { infer(it, request) })
        val (type, values) = groups.entries.single()
        val result = linkedMapOf<String, Any>("type" to type)
        when (type) {
            "object" -> {
                val properties = linkedMapOf<String, MutableList<JsonNode>>()
                values.forEach { node ->
                    BoundedJsonDocument.checkCancelled(request)
                    node.properties().forEach { (key, value) -> properties.getOrPut(key) { mutableListOf() }.add(value) }
                }
                if (properties.isNotEmpty()) {
                    result["properties"] = properties.mapValues { (_, entries) -> infer(entries, request) }
                }
            }
            "array" -> {
                val items = values.flatMap { it.toList() }
                if (items.isNotEmpty()) result["items"] = infer(items, request)
            }
        }
        return result
    }

    private fun type(node: JsonNode): String = when {
        node.isObject -> "object"
        node.isArray -> "array"
        node.isString -> "string"
        node.isNumber -> "number"
        node.isBoolean -> "boolean"
        node.isNull -> "null"
        else -> throw IllegalArgumentException(text("error.type"))
    }

    private fun text(key: String, vararg args: String) = Messages.text("utility.json-format.schemaGenerator.$key", *args)
}
