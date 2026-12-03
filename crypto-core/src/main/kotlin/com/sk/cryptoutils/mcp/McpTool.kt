package com.sk.cryptoutils.mcp

import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

data class McpToolDefinition(
    val name: String,
    val description: String,
    val category: OperationCategory,
    val fixedDirection: OperationDirection?
)

data class McpToolAnnotations(
    val title: String,
    val readOnlyHint: Boolean,
    val destructiveHint: Boolean,
    val idempotentHint: Boolean,
    val openWorldHint: Boolean
)

data class McpTool(
    val name: String,
    val description: String,
    val category: OperationCategory,
    val fixedDirection: OperationDirection?,
    val inputSchema: ObjectNode,
    val enabled: Boolean,
    val annotations: McpToolAnnotations,
    val defaultEnabled: Boolean = true
)

typealias McpExternalCaller = (name: String, arguments: JsonNode, clientAddress: String) -> McpToolResult

data class McpToolContent(val type: String, val text: String) {

    companion object {
        fun text(value: String): McpToolContent = McpToolContent("text", value)
    }
}

data class McpToolResult(
    val content: List<McpToolContent>,
    val isError: Boolean
)

class McpToolCallException(val error: JsonRpcError) : RuntimeException(error.message)
