package com.sk.cryptoutils.mcp

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.BindException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory

class McpServer(
    initialSettings: McpSettings,
    private val messageHandler: SseMessageHandler,
    private val connectionListener: SseConnectionListener = NoopListener
) {

    private val lifecycleLock = Any()
    private val listeners = CopyOnWriteArrayList<McpServerStateListener>()

    @Volatile
    private var settings: McpSettings = initialSettings

    @Volatile
    private var status = McpServerStatus(McpServerState.STOPPED)

    private var httpServer: HttpServer? = null
    private var transport: SseTransport? = null
    private var executor: ExecutorService? = null

    val currentSettings: McpSettings get() = settings

    val currentStatus: McpServerStatus get() = status

    val state: McpServerState get() = status.state

    val endpointUrl: String? get() = status.endpointUrl

    fun applySettings(newSettings: McpSettings) {
        settings = newSettings
    }

    fun addStateListener(listener: McpServerStateListener) {
        listeners.add(listener)
        listener.onStateChanged(status)
    }

    fun removeStateListener(listener: McpServerStateListener) {
        listeners.remove(listener)
    }

    fun sessions(): List<SseSession> = transport?.sessions() ?: emptyList()

    fun start() {
        synchronized(lifecycleLock) {
            if (state == McpServerState.RUNNING || state == McpServerState.STARTING) return
            val target = settings
            publish(McpServerStatus(McpServerState.STARTING, endpointUrl = target.endpointUrl))
            try {
                launch(target)
                publish(McpServerStatus(McpServerState.RUNNING, endpointUrl = target.endpointUrl))
            } catch (cause: Exception) {
                cleanup()
                publish(McpServerStatus(McpServerState.ERROR, message = describeFailure(target, cause)))
            }
        }
    }

    fun stop() {
        synchronized(lifecycleLock) {
            if (state == McpServerState.STOPPED) return
            publish(McpServerStatus(McpServerState.STOPPING))
            cleanup()
            publish(McpServerStatus(McpServerState.STOPPED))
        }
    }

    fun restart() {
        synchronized(lifecycleLock) {
            stop()
            start()
        }
    }

    private fun launch(target: McpSettings) {
        val address = InetSocketAddress(target.bindAddress, target.port)
        val server = HttpServer.create(address, SOCKET_BACKLOG)
        httpServer = server
        val sseTransport = SseTransport(transportConfig(target), messageHandler, connectionListener)
        transport = sseTransport
        val pool = Executors.newCachedThreadPool(daemonFactory("mcp-http"))
        executor = pool
        server.createContext(target.normalisedPath(), sseTransport.handler())
        server.executor = pool
        server.start()
    }

    private fun cleanup() {
        transport?.shutdown()
        httpServer?.stop(STOP_GRACE_SECONDS)
        executor?.shutdownNow()
        transport = null
        httpServer = null
        executor = null
    }

    private fun transportConfig(target: McpSettings): SseTransportConfig = SseTransportConfig(
        advertisedHost = target.advertisedHost,
        port = target.port,
        endpointPath = target.normalisedPath(),
        scheme = target.scheme,
        keepAliveSeconds = target.keepAliveSeconds
    )

    private fun describeFailure(target: McpSettings, cause: Exception): String = when {
        isPortInUse(cause) -> "Port ${target.port} on ${target.bindAddress} is already in use."
        cause is BindException -> "Cannot bind ${target.bindAddress}:${target.port}: ${reason(cause)}"
        cause is SecurityException -> "Not permitted to bind ${target.bindAddress}:${target.port}."
        else -> "Failed to start on ${target.bindAddress}:${target.port}: ${reason(cause)}"
    }

    private fun isPortInUse(cause: Exception): Boolean {
        if (cause !is BindException) return false
        val text = cause.message?.lowercase() ?: return false
        return text.contains("in use") || text.contains("already")
    }

    private fun reason(cause: Exception): String = cause.message ?: cause.javaClass.simpleName

    private fun publish(next: McpServerStatus) {
        status = next
        listeners.forEach { it.onStateChanged(next) }
    }

    private fun daemonFactory(name: String): ThreadFactory = ThreadFactory { runnable ->
        Thread(runnable, name).apply { isDaemon = true }
    }

    private object NoopListener : SseConnectionListener

    private companion object {
        const val SOCKET_BACKLOG = 0
        const val STOP_GRACE_SECONDS = 1
    }
}
