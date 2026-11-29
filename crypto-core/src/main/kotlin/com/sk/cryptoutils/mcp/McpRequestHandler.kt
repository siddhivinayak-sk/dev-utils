package com.sk.cryptoutils.mcp

import com.sk.cryptoutils.app.VersionInfo
import java.nio.charset.StandardCharsets
import java.time.Instant
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode

data class McpServerInfo(
    val name: String = DEFAULT_NAME,
    val version: String = VersionInfo.applicationVersion
) {
    companion object {
        const val DEFAULT_NAME = "crypto-utils"
    }
}

class McpRequestHandler(
    private val registry: McpToolRegistry,
    private val activityLog: McpActivityLog,
    private val sessionTracker: McpSessionTracker,
    private val serverInfo: McpServerInfo = McpServerInfo(),
    private val codec: JsonRpcCodec = JsonRpcCodec()
) : SseMessageHandler {

    override fun onMessage(session: SseSession, body: String) {
        val requestBytes = byteLength(body)
        val decoded = try {
            codec.decode(body)
        } catch (failure: JsonRpcDecodeException) {
            deliver(session, JsonRpcFailure(null, failure.error))
            return
        }
        when (decoded) {
            is JsonRpcRequest -> handleRequest(session, decoded, requestBytes)
            is JsonRpcNotification -> Unit
            else -> Unit
        }
    }

    private fun handleRequest(session: SseSession, request: JsonRpcRequest, requestBytes: Long) {
        val start = System.nanoTime()
        val response = dispatch(session, request)
        val elapsed = elapsedMillis(start)
        val payload = deliver(session, response)
        recordActivity(session, request, response, elapsed, requestBytes, byteLength(payload))
    }

    private fun dispatch(session: SseSession, request: JsonRpcRequest): JsonRpcMessage =
        when (request.method) {
            METHOD_INITIALIZE -> request.respondWith(initializeResult())
            METHOD_TOOLS_LIST -> request.respondWith(toolsListResult())
            METHOD_TOOLS_CALL -> handleToolsCall(session, request)
            else -> request.failWith(methodNotFound(request.method))
        }

    private fun handleToolsCall(session: SseSession, request: JsonRpcRequest): JsonRpcMessage {
        val params = request.params
        if (params == null || !params.isObject) {
            return request.failWith(invalidParams("params must be an object"))
        }
        val nameNode = params.get(FIELD_NAME)
        if (nameNode == null || !nameNode.isString || nameNode.stringValue().isEmpty()) {
            return request.failWith(invalidParams("name is required"))
        }
        val toolName = nameNode.stringValue()
        val arguments = resolveArguments(params)
        if (arguments == null) {
            return request.failWith(invalidParams("arguments must be an object"))
        }
        return try {
            val result = registry.call(toolName, arguments, session.clientAddress)
            sessionTracker.recordToolCall(session.sessionId)
            request.respondWith(toolResult(result))
        } catch (failure: McpToolCallException) {
            request.failWith(failure.error)
        }
    }

    private fun resolveArguments(params: JsonNode): JsonNode? {
        val node = params.get(FIELD_ARGUMENTS) ?: return codec.newObject()
        if (node.isNull) {
            return codec.newObject()
        }
        if (!node.isObject) {
            return null
        }
        return node
    }

    private fun initializeResult(): ObjectNode {
        val result = codec.newObject()
        result.put(FIELD_PROTOCOL_VERSION, PROTOCOL_VERSION)
        val info = codec.newObject()
        info.put(FIELD_NAME, serverInfo.name)
        info.put(FIELD_VERSION, serverInfo.version)
        result.set(FIELD_SERVER_INFO, info)
        val capabilities = codec.newObject()
        val tools = codec.newObject()
        tools.put(FIELD_LIST_CHANGED, false)
        capabilities.set(FIELD_TOOLS, tools)
        result.set(FIELD_CAPABILITIES, capabilities)
        return result
    }

    private fun toolsListResult(): ObjectNode {
        val result = codec.newObject()
        val array: ArrayNode = result.putArray(FIELD_TOOLS)
        for (tool in registry.listedTools()) {
            array.add(toolDescriptor(tool))
        }
        return result
    }

    private fun toolDescriptor(tool: McpTool): ObjectNode {
        val node = codec.newObject()
        node.put(FIELD_NAME, tool.name)
        node.put(FIELD_DESCRIPTION, tool.description)
        node.set(FIELD_INPUT_SCHEMA, tool.inputSchema)
        return node
    }

    private fun toolResult(result: McpToolResult): ObjectNode {
        val node = codec.newObject()
        val array: ArrayNode = node.putArray(FIELD_CONTENT)
        for (item in result.content) {
            val content = codec.newObject()
            content.put(FIELD_TYPE, item.type)
            content.put(FIELD_TEXT, item.text)
            array.add(content)
        }
        node.put(FIELD_IS_ERROR, result.isError)
        return node
    }

    private fun deliver(session: SseSession, message: JsonRpcMessage): String {
        val payload = codec.encode(message)
        session.deliver(payload)
        return payload
    }

    private fun recordActivity(
        session: SseSession,
        request: JsonRpcRequest,
        response: JsonRpcMessage,
        elapsed: Long,
        requestBytes: Long,
        responseBytes: Long
    ) {
        activityLog.record(
            McpActivityEntry(
                timestamp = Instant.now(),
                clientAddress = session.clientAddress,
                method = request.method,
                toolName = toolNameFor(request),
                elapsedMillis = elapsed,
                requestBytes = requestBytes,
                responseBytes = responseBytes,
                outcome = outcomeFor(response),
                detail = detailFor(response)
            )
        )
    }

    private fun toolNameFor(request: JsonRpcRequest): String? {
        if (request.method != METHOD_TOOLS_CALL) {
            return null
        }
        val name = request.params?.get(FIELD_NAME) ?: return null
        return if (name.isString) name.stringValue() else null
    }

    private fun outcomeFor(response: JsonRpcMessage): McpActivityOutcome =
        when (response) {
            is JsonRpcFailure -> McpActivityOutcome.FAILED
            is JsonRpcSuccess -> if (isToolError(response.result)) {
                McpActivityOutcome.FAILED
            } else {
                McpActivityOutcome.SUCCEEDED
            }
            else -> McpActivityOutcome.SUCCEEDED
        }

    private fun isToolError(result: JsonNode): Boolean {
        val flag = result.get(FIELD_IS_ERROR) ?: return false
        return flag.isBoolean && flag.booleanValue()
    }

    private fun detailFor(response: JsonRpcMessage): String? =
        when (response) {
            is JsonRpcFailure -> response.error.message
            else -> null
        }

    private fun methodNotFound(method: String): JsonRpcError =
        JsonRpcError(JsonRpcErrorCode.METHOD_NOT_FOUND, "method '$method' is not supported")

    private fun invalidParams(detail: String): JsonRpcError =
        JsonRpcError(JsonRpcErrorCode.INVALID_PARAMS, "tools/call: $detail")

    private fun byteLength(text: String): Long =
        text.toByteArray(StandardCharsets.UTF_8).size.toLong()

    private fun elapsedMillis(startNanos: Long): Long =
        (System.nanoTime() - startNanos) / NANOS_PER_MILLI

    private companion object {
        const val PROTOCOL_VERSION = "2024-11-05"
        const val METHOD_INITIALIZE = "initialize"
        const val METHOD_TOOLS_LIST = "tools/list"
        const val METHOD_TOOLS_CALL = "tools/call"
        const val FIELD_PROTOCOL_VERSION = "protocolVersion"
        const val FIELD_SERVER_INFO = "serverInfo"
        const val FIELD_CAPABILITIES = "capabilities"
        const val FIELD_LIST_CHANGED = "listChanged"
        const val FIELD_NAME = "name"
        const val FIELD_VERSION = "version"
        const val FIELD_DESCRIPTION = "description"
        const val FIELD_INPUT_SCHEMA = "inputSchema"
        const val FIELD_TOOLS = "tools"
        const val FIELD_ARGUMENTS = "arguments"
        const val FIELD_CONTENT = "content"
        const val FIELD_TYPE = "type"
        const val FIELD_TEXT = "text"
        const val FIELD_IS_ERROR = "isError"
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
