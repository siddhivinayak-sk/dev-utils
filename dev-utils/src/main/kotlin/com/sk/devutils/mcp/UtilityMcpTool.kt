package com.sk.devutils.mcp

import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.mcp.McpTool
import com.sk.cryptoutils.mcp.McpToolAnnotations
import com.sk.devutils.util.spi.UtilityCategory
import tools.jackson.databind.node.ObjectNode

enum class UtilityMcpToolRole {
    RUN_UTILITY,
    CA_SIDE_EFFECT,
    LIST_TEXT_ACTIONS,
    HTTP_IMPORT_POSTMAN,
    HTTP_CAPTURE_START,
    HTTP_CAPTURE_STOP,
    HTTP_CAPTURE_LIST
}

data class UtilityMcpTool(
    val name: String,
    val title: String,
    val description: String,
    val utilityId: String,
    val category: UtilityCategory,
    val role: UtilityMcpToolRole,
    val fixedOptions: Map<String, String>,
    val inputSchema: ObjectNode,
    val annotations: McpToolAnnotations,
    val defaultEnabled: Boolean,
    val secretArguments: Set<String>,
    val acceptsFilePaths: Boolean,
    val writesFiles: Boolean,
    val requiresOutputPath: Boolean,
    val networkAccess: Boolean,
    val actionGroups: Map<String, List<String>> = emptyMap()
) {

    fun toMcpTool(): McpTool =
        McpTool(
            name = name,
            description = description,
            category = PLACEHOLDER_CATEGORY,
            fixedDirection = null,
            inputSchema = inputSchema,
            enabled = defaultEnabled,
            annotations = annotations,
            defaultEnabled = defaultEnabled
        )

    companion object {
        private val PLACEHOLDER_CATEGORY = OperationCategory.ENCODING
    }
}

data class UtilityMcpUnavailable(val utilityId: String, val reason: String)

data class UtilityMcpCatalogResult(
    val tools: List<UtilityMcpTool>,
    val unavailable: List<UtilityMcpUnavailable>
)

data class UtilityMcpLimits(
    val maxBinaryInputBytes: Long = DEFAULT_MAX_BINARY_INPUT_BYTES
) {

    init {
        require(maxBinaryInputBytes > 0) { "maxBinaryInputBytes must be positive" }
    }

    fun base64Length(): Long = (maxBinaryInputBytes + 2) / 3 * 4

    companion object {
        const val DEFAULT_MAX_BINARY_INPUT_BYTES: Long = 10L * 1024 * 1024
    }
}
