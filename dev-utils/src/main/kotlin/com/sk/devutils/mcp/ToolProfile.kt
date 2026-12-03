package com.sk.devutils.mcp

import com.sk.cryptoutils.mcp.McpTool
import com.sk.devutils.util.spi.UtilityCategory

enum class ToolProfile(val id: String, val label: String) {
    MINIMAL("minimal", "Minimal"),
    CRYPTO("crypto", "Crypto"),
    PDF("pdf", "PDF"),
    TEXT("text", "Text"),
    ALL("all", "All"),
    CUSTOM("custom", "Custom");

    val preset: Boolean get() = this != CUSTOM

    fun members(tools: List<McpTool>, utilityCategories: Map<String, UtilityCategory>): Set<String> {
        if (this == CUSTOM) return emptySet()
        val candidates = tools.filter { it.defaultEnabled }
        return candidates.filter { includes(it.name, utilityCategories) }.map { it.name }.toSet()
    }

    private fun includes(name: String, utilityCategories: Map<String, UtilityCategory>): Boolean {
        val category = utilityCategories[name]
        return when (this) {
            MINIMAL -> name in MINIMAL_TOOLS
            CRYPTO -> category == null || category == UtilityCategory.CRYPTO || category == UtilityCategory.SECURITY
            PDF -> category == UtilityCategory.PDF
            TEXT -> category == UtilityCategory.TEXT || name in TEXT_CRYPTO_TOOLS
            ALL -> true
            CUSTOM -> false
        }
    }

    companion object {
        private val MINIMAL_TOOLS = setOf("hash", "encode", "decode", "text_transform", "text_list_actions")
        private val TEXT_CRYPTO_TOOLS = setOf("encode", "decode")

        fun fromId(id: String?): ToolProfile = entries.firstOrNull { it.id == id } ?: CUSTOM
    }
}
