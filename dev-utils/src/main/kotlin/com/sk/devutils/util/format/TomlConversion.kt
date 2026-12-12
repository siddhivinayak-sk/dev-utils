package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import tools.jackson.core.JacksonException
import tools.jackson.core.StreamReadConstraints
import tools.jackson.databind.JsonNode
import tools.jackson.dataformat.toml.TomlFactory
import tools.jackson.dataformat.toml.TomlMapper
import tools.jackson.dataformat.toml.TomlReadFeature
import java.math.BigDecimal
import java.util.concurrent.CancellationException

internal object TomlConversion {
    private const val MAX_DEPTH = 64
    private val mapper = TomlMapper.builder(
        TomlFactory.builder()
            .streamReadConstraints(
                StreamReadConstraints.builder()
                    .maxDocumentLength(JsonYamlDocuments.MAX_CODE_POINTS.toLong())
                    .maxNestingDepth(MAX_DEPTH)
                    .maxTokenCount(JsonYamlDocuments.MAX_TOKEN_COUNT)
                    .build()
            )
            .enable(TomlReadFeature.VALIDATE_DATE_TIME)
            .build()
    ).build()

    fun convert(
        text: String,
        direction: JsonYamlTool.Direction,
        jsonIndent: Int,
        cancellation: CancellationToken
    ): String {
        require(text.codePointCount(0, text.length) <= JsonYamlDocuments.MAX_CODE_POINTS) { "Input exceeds the size limit" }
        checkCancelled(cancellation)
        val source = when (direction) {
            JsonYamlTool.Direction.JSON_TO_TOML -> JsonYamlDocuments.readJsonExact(text)
            JsonYamlTool.Direction.YAML_TO_TOML -> {
                val documents = JsonYamlDocuments.readYamlExact(text, cancellation)
                require(documents.size == 1) { "TOML conversion requires exactly one YAML document" }
                documents.single()
            }
            JsonYamlTool.Direction.TOML_TO_JSON, JsonYamlTool.Direction.TOML_TO_YAML -> readToml(text)
            else -> throw IllegalArgumentException("Not a TOML conversion direction")
        }
        require(source.isObject) { "TOML conversion requires an object or mapping at the root" }
        validateNode(source, 0, cancellation)
        checkCancelled(cancellation)
        return when (direction) {
            JsonYamlTool.Direction.JSON_TO_TOML, JsonYamlTool.Direction.YAML_TO_TOML -> {
                val output = try {
                    mapper.writeValueAsString(source)
                } catch (failure: JacksonException) {
                    throw IllegalArgumentException("Cannot write TOML: ${failure.originalMessage}", failure)
                }
                val restored = readToml(output)
                require(equivalent(source, restored, cancellation)) { "The generated TOML would change the input data" }
                output
            }
            JsonYamlTool.Direction.TOML_TO_JSON -> JsonYamlDocuments.writeJson(source, jsonIndent)
            JsonYamlTool.Direction.TOML_TO_YAML -> JsonYamlDocuments.writeYaml(listOf(source), false, cancellation)
        }
    }

    private fun readToml(text: String): JsonNode = try {
        mapper.readTree(text) ?: throw IllegalArgumentException("No TOML content")
    } catch (failure: JacksonException) {
        throw IllegalArgumentException("Invalid TOML: ${JsonYamlDocuments.syntaxErrorOf(failure).detail}", failure)
    }

    private fun validateNode(node: JsonNode, depth: Int, cancellation: CancellationToken) {
        checkCancelled(cancellation)
        require(depth <= MAX_DEPTH) { "TOML conversion exceeds the nesting limit of $MAX_DEPTH" }
        when {
            node.isObject -> node.properties().forEach { (key, value) ->
                validateUnicode(key)
                validateNode(value, depth + 1, cancellation)
            }
            node.isArray -> node.forEach { validateNode(it, depth + 1, cancellation) }
            node.isNull -> throw IllegalArgumentException("TOML cannot represent null values")
            node.isIntegralNumber -> require(node.canConvertToLong()) { "TOML integers must fit in 64 bits" }
            node.isFloatingPointNumber -> {
                val value = node.doubleValue()
                require(value.isFinite()) { "Non-finite or out-of-range numbers cannot be converted" }
                require(node.decimalValue().compareTo(BigDecimal.valueOf(value)) == 0) {
                    "A floating-point value cannot be represented without changing its decimal value"
                }
            }
            node.isString -> validateUnicode(node.stringValue())
            else -> require(node.isBoolean) { "Unsupported value in TOML conversion" }
        }
    }

    private fun validateUnicode(value: String) {
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (Character.isHighSurrogate(char)) {
                require(index + 1 < value.length && Character.isLowSurrogate(value[index + 1])) {
                    "Unpaired Unicode surrogate cannot be converted"
                }
                index++
            } else {
                require(!Character.isLowSurrogate(char)) { "Unpaired Unicode surrogate cannot be converted" }
            }
            index++
        }
    }

    private fun equivalent(a: JsonNode, b: JsonNode, cancellation: CancellationToken): Boolean {
        checkCancelled(cancellation)
        return when {
            a.isObject && b.isObject ->
                a.size() == b.size() && a.properties().all { (key, value) ->
                    b.has(key) && equivalent(value, b.get(key), cancellation)
                }
            a.isArray && b.isArray ->
                a.size() == b.size() && (0 until a.size()).all { equivalent(a.get(it), b.get(it), cancellation) }
            a.isIntegralNumber && b.isIntegralNumber -> a.bigIntegerValue() == b.bigIntegerValue()
            a.isFloatingPointNumber && b.isFloatingPointNumber -> a.decimalValue().compareTo(b.decimalValue()) == 0
            else -> a == b
        }
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException("TOML conversion cancelled")
    }
}
