package com.sk.cryptoutils.mcp

import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import tools.jackson.databind.node.ObjectNode

data class McpToolDefinition(
    val name: String,
    val description: String,
    val category: OperationCategory,
    val fixedDirection: OperationDirection?
)

data class McpTool(
    val name: String,
    val description: String,
    val category: OperationCategory,
    val fixedDirection: OperationDirection?,
    val inputSchema: ObjectNode,
    val enabled: Boolean
)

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
