package com.sk.cryptoutils.mcp

import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode

class JsonRpcCodec(private val mapper: JsonMapper = JsonMapper.builder().build()) {

    private val nodes: JsonNodeFactory = JsonNodeFactory.instance

    fun decode(text: String): JsonRpcMessage {
        val root = parse(text)
        if (!root.isObject) {
            throw JsonRpcDecodeException(invalidRequest("message must be a JSON object"))
        }
        requireVersion(root)
        val method = requireMethod(root)
        val params = root.get(FIELD_PARAMS)
        if (!root.has(FIELD_ID)) {
            return JsonRpcNotification(method, params)
        }
        return JsonRpcRequest(root.get(FIELD_ID), method, params)
    }

    fun encode(message: JsonRpcMessage): String = mapper.writeValueAsString(render(message))

    fun newObject(): ObjectNode = nodes.objectNode()

    private fun render(message: JsonRpcMessage): ObjectNode {
        val node = nodes.objectNode()
        node.put(FIELD_VERSION, JSON_RPC_VERSION)
        when (message) {
            is JsonRpcRequest -> {
                node.set(FIELD_ID, message.id)
                node.put(FIELD_METHOD, message.method)
                message.params?.let { node.set(FIELD_PARAMS, it) }
            }
            is JsonRpcNotification -> {
                node.put(FIELD_METHOD, message.method)
                message.params?.let { node.set(FIELD_PARAMS, it) }
            }
            is JsonRpcSuccess -> {
                node.set(FIELD_ID, message.id)
                node.set(FIELD_RESULT, message.result)
            }
            is JsonRpcFailure -> {
                node.set(FIELD_ID, message.id ?: nodes.nullNode())
                node.set(FIELD_ERROR, renderError(message.error))
            }
        }
        return node
    }

    private fun renderError(error: JsonRpcError): ObjectNode {
        val node = nodes.objectNode()
        node.put(FIELD_CODE, error.code)
        node.put(FIELD_MESSAGE, error.message)
        error.data?.let { node.set(FIELD_DATA, it) }
        return node
    }

    private fun parse(text: String): JsonNode = try {
        mapper.readTree(text)
    } catch (cause: Exception) {
        throw JsonRpcDecodeException(JsonRpcError(JsonRpcErrorCode.PARSE_ERROR, "malformed JSON payload"))
    }

    private fun requireVersion(root: JsonNode) {
        val version = root.get(FIELD_VERSION)
        if (version == null || !version.isString || version.stringValue() != JSON_RPC_VERSION) {
            throw JsonRpcDecodeException(invalidRequest("jsonrpc must be \"2.0\""))
        }
    }

    private fun requireMethod(root: JsonNode): String {
        val method = root.get(FIELD_METHOD)
        if (method == null || !method.isString || method.stringValue().isEmpty()) {
            throw JsonRpcDecodeException(invalidRequest("method is required"))
        }
        return method.stringValue()
    }

    private fun invalidRequest(detail: String): JsonRpcError =
        JsonRpcError(JsonRpcErrorCode.INVALID_REQUEST, detail)

    private companion object {
        const val FIELD_VERSION = "jsonrpc"
        const val FIELD_ID = "id"
        const val FIELD_METHOD = "method"
        const val FIELD_PARAMS = "params"
        const val FIELD_RESULT = "result"
        const val FIELD_ERROR = "error"
        const val FIELD_CODE = "code"
        const val FIELD_MESSAGE = "message"
        const val FIELD_DATA = "data"
    }
}
