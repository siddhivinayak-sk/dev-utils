package com.sk.cryptoutils.mcp

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import java.util.concurrent.ConcurrentHashMap
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

class McpToolRegistry(
    operations: OperationRegistry,
    engine: ExecutionEngine,
    definitions: List<McpToolDefinition> = McpToolCatalog.defaults()
) {

    private val adapter = McpToolAdapter(operations, engine)
    private val registered: Map<String, RegisteredTool>
    private val enabledByName = ConcurrentHashMap<String, Boolean>()

    init {
        val available = operations.categories().toSet()
        val built = LinkedHashMap<String, RegisteredTool>()
        for (definition in definitions) {
            if (definition.category !in available) {
                continue
            }
            val algorithms = operations.algorithmsFor(definition.category)
            if (algorithms.isEmpty()) {
                continue
            }
            val schema = McpToolSchema.build(definition, algorithms)
            built[definition.name] = RegisteredTool(definition, schema)
            enabledByName[definition.name] = true
        }
        registered = built
    }

    fun tools(): List<McpTool> = registered.values.map { snapshot(it) }

    fun listedTools(): List<McpTool> =
        registered.values.filter { isEnabled(it.definition.name) }.map { snapshot(it) }

    fun tool(name: String): McpTool? = registered[name]?.let { snapshot(it) }

    fun isEnabled(name: String): Boolean = enabledByName[name] ?: false

    fun setEnabled(name: String, enabled: Boolean) {
        if (registered.containsKey(name)) {
            enabledByName[name] = enabled
        }
    }

    fun call(toolName: String, arguments: JsonNode, clientAddress: String): McpToolResult {
        val tool = registered[toolName]
            ?: throw McpToolCallException(unknownTool(toolName))
        if (!isEnabled(toolName)) {
            throw McpToolCallException(disabledTool(toolName))
        }
        return adapter.run(tool.definition, arguments)
    }

    private fun snapshot(tool: RegisteredTool): McpTool =
        McpTool(
            name = tool.definition.name,
            description = tool.definition.description,
            category = tool.definition.category,
            fixedDirection = tool.definition.fixedDirection,
            inputSchema = tool.schema,
            enabled = isEnabled(tool.definition.name)
        )

    private fun unknownTool(name: String): JsonRpcError =
        JsonRpcError(JsonRpcErrorCode.METHOD_NOT_FOUND, "no MCP tool named '$name'")

    private fun disabledTool(name: String): JsonRpcError =
        JsonRpcError(JsonRpcErrorCode.METHOD_NOT_FOUND, "MCP tool '$name' is disabled")

    private class RegisteredTool(
        val definition: McpToolDefinition,
        val schema: ObjectNode
    )
}
