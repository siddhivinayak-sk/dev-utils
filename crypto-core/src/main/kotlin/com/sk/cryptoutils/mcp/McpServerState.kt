package com.sk.cryptoutils.mcp

enum class McpServerState {
    STOPPED,
    STARTING,
    RUNNING,
    STOPPING,
    ERROR
}

data class McpServerStatus(
    val state: McpServerState,
    val endpointUrl: String? = null,
    val message: String? = null
)

fun interface McpServerStateListener {
    fun onStateChanged(status: McpServerStatus)
}
