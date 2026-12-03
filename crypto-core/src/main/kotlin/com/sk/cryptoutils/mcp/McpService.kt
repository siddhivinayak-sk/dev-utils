package com.sk.cryptoutils.mcp

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry

class McpService(
    operations: OperationRegistry = OperationRegistry.createDefault(),
    private val engine: ExecutionEngine = ExecutionEngine(operations),
    private val ownsEngine: Boolean = true,
    initialSettings: McpSettings = McpSettings(),
    serverInfo: McpServerInfo = McpServerInfo()
) : AutoCloseable {

    val toolRegistry: McpToolRegistry = McpToolRegistry(operations, engine)
    val activityLog: McpActivityLog = McpActivityLog()
    val sessionTracker: McpSessionTracker = McpSessionTracker()

    private val requestHandler =
        McpRequestHandler(toolRegistry, activityLog, sessionTracker, serverInfo)
    private val server = McpServer(initialSettings, requestHandler, sessionTracker)

    init {
        toolRegistry.addSelectionListener {
            requestHandler.notifyToolsListChanged(server.sessions())
        }
    }

    val state: McpServerState get() = server.state
    val status: McpServerStatus get() = server.currentStatus
    val currentSettings: McpSettings get() = server.currentSettings
    val endpointUrl: String? get() = server.endpointUrl

    fun start() {
        server.start()
    }

    fun stop() {
        server.stop()
    }

    fun restart() {
        server.restart()
    }

    fun applySettings(settings: McpSettings) {
        server.applySettings(settings)
    }

    fun addStateListener(listener: McpServerStateListener) {
        server.addStateListener(listener)
    }

    fun removeStateListener(listener: McpServerStateListener) {
        server.removeStateListener(listener)
    }

    fun sessions(): List<McpSessionInfo> = sessionTracker.sessions()

    fun activeSessionCount(): Int = sessionTracker.activeCount()

    fun tools(): List<McpTool> = toolRegistry.tools()

    fun listedTools(): List<McpTool> = toolRegistry.listedTools()

    fun setToolEnabled(name: String, enabled: Boolean) {
        toolRegistry.setEnabled(name, enabled)
    }

    override fun close() {
        server.stop()
        if (ownsEngine) {
            engine.close()
        }
    }
}
