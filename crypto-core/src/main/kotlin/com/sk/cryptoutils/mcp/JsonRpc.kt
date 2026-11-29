package com.sk.cryptoutils.mcp

import tools.jackson.databind.JsonNode

const val JSON_RPC_VERSION = "2.0"

sealed interface JsonRpcMessage

data class JsonRpcRequest(
    val id: JsonNode,
    val method: String,
    val params: JsonNode?
) : JsonRpcMessage

data class JsonRpcNotification(
    val method: String,
    val params: JsonNode?
) : JsonRpcMessage

data class JsonRpcSuccess(
    val id: JsonNode,
    val result: JsonNode
) : JsonRpcMessage

data class JsonRpcFailure(
    val id: JsonNode?,
    val error: JsonRpcError
) : JsonRpcMessage

data class JsonRpcError(
    val code: Int,
    val message: String,
    val data: JsonNode? = null
)

object JsonRpcErrorCode {
    const val PARSE_ERROR = -32700
    const val INVALID_REQUEST = -32600
    const val METHOD_NOT_FOUND = -32601
    const val INVALID_PARAMS = -32602
    const val INTERNAL_ERROR = -32603
}

class JsonRpcDecodeException(val error: JsonRpcError) : RuntimeException(error.message)

fun JsonRpcRequest.respondWith(result: JsonNode): JsonRpcSuccess = JsonRpcSuccess(id, result)

fun JsonRpcRequest.failWith(error: JsonRpcError): JsonRpcFailure = JsonRpcFailure(id, error)
