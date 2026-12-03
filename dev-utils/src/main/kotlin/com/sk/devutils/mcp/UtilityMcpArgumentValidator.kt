package com.sk.devutils.mcp

import com.sk.cryptoutils.mcp.JsonRpcError
import com.sk.cryptoutils.mcp.JsonRpcErrorCode
import com.sk.cryptoutils.mcp.McpToolCallException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode

object UtilityMcpArgumentValidator {

    fun invalidParams(tool: String, argument: String, reason: String): McpToolCallException =
        McpToolCallException(
            JsonRpcError(JsonRpcErrorCode.INVALID_PARAMS, "tool '$tool': argument '$argument' $reason")
        )

    fun validate(tool: UtilityMcpTool, arguments: JsonNode?): ObjectNode {
        val given: ObjectNode = when {
            arguments == null || arguments.isNull || arguments.isMissingNode -> JsonNodeFactory.instance.objectNode()
            arguments.isObject -> arguments as ObjectNode
            else -> throw invalidParams(tool.name, "arguments", "must be an object")
        }
        val schema = tool.inputSchema
        val properties = schema.get("properties")
        for ((key, value) in given.properties()) {
            val property = properties?.get(key) ?: throw invalidParams(tool.name, key, "is not an accepted argument")
            checkProperty(tool.name, key, property, value)
        }
        schema.get("required")?.forEach { required ->
            val key = required.asString()
            val value = given.get(key)
            if (value == null || value.isNull) throw invalidParams(tool.name, key, "is required")
        }
        val alternatives = schema.get("anyOf")
        if (alternatives != null && alternatives.size() > 0) {
            val keys = alternatives.mapNotNull { it.get("required")?.firstOrNull()?.asString() }
            if (keys.none { given.has(it) && !given.get(it).isNull }) {
                throw invalidParams(tool.name, keys.firstOrNull() ?: "input", "or one of ${keys.joinToString(", ")} is required")
            }
        }
        return given
    }

    private fun checkProperty(tool: String, key: String, property: JsonNode, value: JsonNode) {
        if (value.isNull) throw invalidParams(tool, key, "must not be null")
        when (property.get("type")?.asString()) {
            "string" -> checkString(tool, key, property, value)
            "integer" -> checkInteger(tool, key, property, value)
            "boolean" -> if (!value.isBoolean) throw invalidParams(tool, key, "must be a boolean")
            "array" -> checkArray(tool, key, property, value)
        }
    }

    private fun checkString(tool: String, key: String, property: JsonNode, value: JsonNode) {
        if (!value.isString) throw invalidParams(tool, key, "must be a string")
        val text = value.stringValue()
        val maxLength = property.get("maxLength")
        if (maxLength != null && text.length > maxLength.asLong()) {
            throw invalidParams(tool, key, "is longer than ${maxLength.asLong()} characters")
        }
        val allowed = property.get("enum")
        if (allowed != null && allowed.none { it.asString() == text }) {
            throw invalidParams(tool, key, "is not one of the allowed values")
        }
    }

    private fun checkInteger(tool: String, key: String, property: JsonNode, value: JsonNode) {
        if (!value.isIntegralNumber) throw invalidParams(tool, key, "must be an integer")
        val number = value.asLong()
        val min = property.get("minimum")
        val max = property.get("maximum")
        if (min != null && number < min.asLong()) throw invalidParams(tool, key, "must be at least ${min.asLong()}")
        if (max != null && number > max.asLong()) throw invalidParams(tool, key, "must be at most ${max.asLong()}")
    }

    private fun checkArray(tool: String, key: String, property: JsonNode, value: JsonNode) {
        if (!value.isArray) throw invalidParams(tool, key, "must be an array")
        val allowed = property.get("items")?.get("enum")
        for (item in value) {
            if (!item.isString) throw invalidParams(tool, key, "must contain only strings")
            if (allowed != null && allowed.none { it.asString() == item.stringValue() }) {
                throw invalidParams(tool, key, "contains a value that is not allowed")
            }
        }
    }
}
