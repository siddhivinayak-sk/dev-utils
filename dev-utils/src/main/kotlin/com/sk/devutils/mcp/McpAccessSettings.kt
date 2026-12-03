package com.sk.devutils.mcp

import com.sk.cryptoutils.persist.store.McpSelectorState
import com.sk.cryptoutils.persist.store.McpToolSelectorStore

data class McpAccessSettings(
    val fileAllowList: List<String> = emptyList(),
    val hostAllowList: List<String> = emptyList(),
    val maxResultBytes: Long = McpToolSelectorStore.DEFAULT_MAX_RESULT_BYTES,
    val allowPrivateAddresses: Boolean = false
) {

    companion object {
        fun of(state: McpSelectorState): McpAccessSettings =
            McpAccessSettings(
                fileAllowList = state.fileAllowList,
                hostAllowList = state.hostAllowList,
                maxResultBytes = state.maxResultBytes,
                allowPrivateAddresses = state.allowPrivateAddresses
            )

        fun of(store: McpToolSelectorStore): McpAccessSettings =
            McpAccessSettings(
                fileAllowList = store.loadFileAllowList(),
                hostAllowList = store.loadHostAllowList(),
                maxResultBytes = store.loadMaxResultBytes(),
                allowPrivateAddresses = store.loadAllowPrivateAddresses()
            )

        fun provider(store: McpToolSelectorStore): () -> McpAccessSettings = { of(store) }
    }
}
