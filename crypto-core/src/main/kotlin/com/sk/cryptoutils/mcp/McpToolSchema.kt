package com.sk.cryptoutils.mcp

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode

object McpToolSchema {

    private val nodes: JsonNodeFactory = JsonNodeFactory.instance

    fun build(definition: McpToolDefinition, algorithms: List<AlgorithmDescriptor>): ObjectNode {
        val schema = nodes.objectNode()
        schema.put("type", "object")
        val properties = nodes.objectNode()
        properties.set("algorithm", algorithmProperty(algorithms))
        if (definition.fixedDirection == null) {
            properties.set("direction", directionProperty())
        }
        if (McpToolCatalog.carriesInput(definition.category)) {
            properties.set("input", inputProperty())
            properties.set("inputEncoding", encodingProperty("utf-8"))
        }
        properties.set("outputEncoding", encodingProperty("base64"))
        properties.set("key", keyProperty())
        properties.set("additionalData", textProperty("Additional authenticated data"))
        properties.set("expectedValue", textProperty("Expected value for verification"))
        properties.set("expectedEncoding", encodingProperty("base64"))
        properties.set("parameters", parametersProperty(algorithms))
        schema.set("properties", properties)
        schema.set("required", requiredFields(definition))
        return schema
    }

    private fun algorithmProperty(algorithms: List<AlgorithmDescriptor>): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", "string")
        property.put("description", "Algorithm identifier")
        val choices = nodes.arrayNode()
        for (algorithm in algorithms) {
            choices.add(nodes.stringNode(algorithm.id))
        }
        property.set("enum", choices)
        return property
    }

    private fun directionProperty(): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", "string")
        property.put("description", "Operation direction")
        val choices = nodes.arrayNode()
        choices.add(nodes.stringNode(McpToolCatalog.directionToken(OperationDirection.FORWARD)))
        choices.add(nodes.stringNode(McpToolCatalog.directionToken(OperationDirection.REVERSE)))
        property.set("enum", choices)
        return property
    }

    private fun inputProperty(): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", "string")
        property.put("description", "Input data encoded with inputEncoding")
        return property
    }

    private fun encodingProperty(defaultToken: String): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", "string")
        property.put("default", defaultToken)
        val choices = nodes.arrayNode()
        for (encoding in DataEncoding.entries) {
            choices.add(nodes.stringNode(McpToolCatalog.encodingToken(encoding)))
        }
        property.set("enum", choices)
        return property
    }

    private fun keyProperty(): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", "object")
        property.put("description", "Key material required by the algorithm")
        val keyProperties = nodes.objectNode()
        keyProperties.set("data", textProperty("Key bytes encoded with the key encoding"))
        keyProperties.set("encoding", encodingProperty("base64"))
        keyProperties.set("format", keyFormatProperty())
        property.set("properties", keyProperties)
        return property
    }

    private fun keyFormatProperty(): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", "string")
        property.put("description", "Key format")
        val choices = nodes.arrayNode()
        for (format in keyFormatTokens) {
            choices.add(nodes.stringNode(format))
        }
        property.set("enum", choices)
        return property
    }

    private fun textProperty(description: String): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", "string")
        property.put("description", description)
        return property
    }

    private fun parametersProperty(algorithms: List<AlgorithmDescriptor>): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", "object")
        property.put("description", "Algorithm parameters keyed by name")
        val definitions = unionDefinitions(algorithms)
        val properties = nodes.objectNode()
        for (definition in definitions) {
            properties.set(definition.name, parameterProperty(definition))
        }
        property.set("properties", properties)
        property.put("additionalProperties", true)
        return property
    }

    private fun unionDefinitions(algorithms: List<AlgorithmDescriptor>): List<ParameterDefinition> {
        val merged = LinkedHashMap<String, ParameterDefinition>()
        for (algorithm in algorithms) {
            for (definition in algorithm.parameterSchema.definitions) {
                merged.putIfAbsent(definition.name, definition)
            }
        }
        return merged.values.toList()
    }

    private fun parameterProperty(definition: ParameterDefinition): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", jsonType(definition.kind))
        if (definition.description.isNotEmpty()) {
            property.put("description", definition.description)
        }
        if (definition.kind == ParameterKind.CHOICE && definition.choices.isNotEmpty()) {
            val choices = nodes.arrayNode()
            for (choice in definition.choices) {
                choices.add(nodes.stringNode(choice))
            }
            property.set("enum", choices)
        }
        if (definition.kind == ParameterKind.INTEGER) {
            definition.minimum?.let { property.put("minimum", it) }
            definition.maximum?.let { property.put("maximum", it) }
        }
        return property
    }

    private fun jsonType(kind: ParameterKind): String =
        when (kind) {
            ParameterKind.TEXT -> "string"
            ParameterKind.INTEGER -> "integer"
            ParameterKind.BOOLEAN -> "boolean"
            ParameterKind.BYTES -> "string"
            ParameterKind.CHOICE -> "string"
        }

    private fun requiredFields(definition: McpToolDefinition): ArrayNode {
        val required = nodes.arrayNode()
        required.add(nodes.stringNode("algorithm"))
        if (McpToolCatalog.carriesInput(definition.category)) {
            required.add(nodes.stringNode("input"))
        }
        return required
    }

    private val keyFormatTokens = listOf(
        "pem",
        "der",
        "jwk",
        "jwk_set",
        "pkcs12",
        "jks",
        "raw_hex",
        "raw_base64"
    )
}


