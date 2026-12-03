package com.sk.cryptoutils.mcp

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

class McpToolRegistry(
    operations: OperationRegistry,
    engine: ExecutionEngine,
    definitions: List<McpToolDefinition> = McpToolCatalog.defaults()
) {

    private val adapter = McpToolAdapter(operations, engine)
    private val registered: Map<String, RegisteredTool>
    private val external = LinkedHashMap<String, ExternalTool>()
    private val enabledByName = ConcurrentHashMap<String, Boolean>()
    private val selectionListeners = CopyOnWriteArrayList<() -> Unit>()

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

    fun registerExternal(tools: List<McpTool>, caller: McpExternalCaller) {
        synchronized(external) {
            for (tool in tools) {
                if (registered.containsKey(tool.name) || external.containsKey(tool.name)) {
                    continue
                }
                external[tool.name] = ExternalTool(tool, caller)
                enabledByName[tool.name] = tool.defaultEnabled
            }
        }
    }

    fun addSelectionListener(listener: () -> Unit) {
        selectionListeners.add(listener)
    }

    fun removeSelectionListener(listener: () -> Unit) {
        selectionListeners.remove(listener)
    }

    fun tools(): List<McpTool> =
        registered.values.map { snapshot(it) } + externalTools().map { snapshotExternal(it) }

    fun listedTools(): List<McpTool> = tools().filter { it.enabled }

    fun tool(name: String): McpTool? =
        registered[name]?.let { snapshot(it) }
            ?: externalTool(name)?.let { snapshotExternal(it) }

    fun isEnabled(name: String): Boolean = enabledByName[name] ?: false

    fun setEnabled(name: String, enabled: Boolean) {
        if (!registered.containsKey(name) && externalTool(name) == null) {
            return
        }
        val previous = enabledByName.put(name, enabled)
        if (previous != enabled) {
            selectionListeners.forEach { it() }
        }
    }

    fun call(toolName: String, arguments: JsonNode, clientAddress: String): McpToolResult {
        val internal = registered[toolName]
        val outside = if (internal == null) externalTool(toolName) else null
        if (internal == null && outside == null) {
            throw McpToolCallException(unknownTool(toolName))
        }
        if (!isEnabled(toolName)) {
            throw McpToolCallException(disabledTool(toolName))
        }
        if (internal != null) {
            return adapter.run(internal.definition, arguments)
        }
        return outside!!.caller(toolName, arguments, clientAddress)
    }

    private fun externalTools(): List<ExternalTool> =
        synchronized(external) { external.values.toList() }

    private fun externalTool(name: String): ExternalTool? =
        synchronized(external) { external[name] }

    private fun snapshot(tool: RegisteredTool): McpTool =
        McpTool(
            name = tool.definition.name,
            description = tool.definition.description,
            category = tool.definition.category,
            fixedDirection = tool.definition.fixedDirection,
            inputSchema = tool.schema,
            enabled = isEnabled(tool.definition.name),
            annotations = McpToolAnnotationCatalog.forCryptoTool(tool.definition.name),
            defaultEnabled = true
        )

    private fun snapshotExternal(tool: ExternalTool): McpTool =
        tool.tool.copy(enabled = isEnabled(tool.tool.name))

    private fun unknownTool(name: String): JsonRpcError =
        JsonRpcError(JsonRpcErrorCode.METHOD_NOT_FOUND, "no MCP tool named '$name'")

    private fun disabledTool(name: String): JsonRpcError =
        JsonRpcError(JsonRpcErrorCode.METHOD_NOT_FOUND, "MCP tool '$name' is disabled")

    private class RegisteredTool(
        val definition: McpToolDefinition,
        val schema: ObjectNode
    )

    private class ExternalTool(
        val tool: McpTool,
        val caller: McpExternalCaller
    )
}

object McpToolAnnotationCatalog {

    private val nonIdempotent = setOf(
        "password_hash",
        "symmetric_encrypt",
        "asymmetric_encrypt",
        "sign",
        "jwe_encrypt",
        "jws_sign",
        "jwt_create",
        "generate_key"
    )

    fun forCryptoTool(name: String): McpToolAnnotations =
        McpToolAnnotations(
            title = titleFor(name),
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = name !in nonIdempotent,
            openWorldHint = false
        )

    private fun titleFor(name: String): String =
        name.split('_').joinToString(" ") { part ->
            when (part) {
                "jwe", "jws", "jwt" -> part.uppercase()
                else -> part.replaceFirstChar { it.uppercase() }
            }
        }
}
