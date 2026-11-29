package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.mcp.McpServerState
import com.sk.cryptoutils.mcp.McpServerStateListener
import com.sk.cryptoutils.mcp.McpServerStatus
import com.sk.cryptoutils.mcp.McpService
import com.sk.cryptoutils.mcp.McpSettings
import com.sk.cryptoutils.persist.store.McpPersistedState
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

enum class McpControlState { STOPPED, STARTING, RUNNING, STOPPING, FAILED }

data class McpControlStatus(
    val state: McpControlState,
    val enabled: Boolean,
    val bindAddress: String,
    val port: Int,
    val endpointUrl: String,
    val transport: String = McpServerController.TRANSPORT,
    val reason: String? = null
) {
    val active: Boolean get() = state == McpControlState.STARTING || state == McpControlState.RUNNING

    val loopbackOnly: Boolean get() = McpServerController.isLoopbackAddress(bindAddress)
}

fun interface McpStatusListener {
    fun statusChanged(status: McpControlStatus)
}

class McpServerController(
    private val service: McpService,
    private val store: McpControlStore = InMemoryMcpControlStore(),
    private val ownsService: Boolean = true
) : AutoCloseable {

    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, WORKER_THREAD).apply { isDaemon = true }
    }
    private val listeners = CopyOnWriteArrayList<McpStatusListener>()
    private val closed = AtomicBoolean(false)
    private val serverListener = McpServerStateListener { publish(describe(it)) }

    @Volatile
    private var enabledFlag = false

    @Volatile
    private var snapshot: McpControlStatus

    init {
        service.applySettings(loopbackOnly(service.currentSettings))
        snapshot = describe(service.status)
        service.addStateListener(serverListener)
    }

    val status: McpControlStatus get() = snapshot

    val enabled: Boolean get() = enabledFlag

    val isClosed: Boolean get() = closed.get()

    fun addStatusListener(listener: McpStatusListener): AutoCloseable {
        listeners.add(listener)
        notify(listener, snapshot)
        return AutoCloseable { listeners.remove(listener) }
    }

    fun restore(): CompletableFuture<McpControlStatus> = submit("restore") {
        val persisted = loadPersisted()
        enabledFlag = persisted.enabled
        applyToolStates(persisted.toolStates)
        val settings = persisted.settings
        if (settings != null && !snapshot.active) service.applySettings(loopbackOnly(settings))
        refresh()
        if (enabledFlag && !closed.get()) service.start()
    }

    fun start(): CompletableFuture<McpControlStatus> = submit("start") {
        if (!closed.get()) service.start()
    }

    fun stop(): CompletableFuture<McpControlStatus> = submit("stop") { service.stop() }

    fun setEnabled(enabled: Boolean): CompletableFuture<McpControlStatus> = submit("enable") {
        enabledFlag = enabled
        persist()
        refresh()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val shutdown = try {
            worker.submit { shutDownService() }
        } catch (rejected: RejectedExecutionException) {
            null
        }
        try {
            shutdown?.get(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (timeout: TimeoutException) {
            AppLogger.warn("component=mcp-control stage=close error=timeout")
        } catch (failure: ExecutionException) {
            AppLogger.warn("component=mcp-control stage=close error=${failure.cause?.javaClass?.name}")
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            worker.shutdownNow()
        }
    }

    private fun shutDownService() {
        service.stop()
        service.removeStateListener(serverListener)
        if (ownsService) service.close()
    }

    private fun submit(stage: String, block: () -> Unit): CompletableFuture<McpControlStatus> {
        if (closed.get()) return CompletableFuture.completedFuture(snapshot)
        return try {
            CompletableFuture.supplyAsync({
                runStage(stage, block)
                snapshot
            }, worker)
        } catch (rejected: RejectedExecutionException) {
            CompletableFuture.completedFuture(snapshot)
        }
    }

    private fun runStage(stage: String, block: () -> Unit) {
        try {
            block()
        } catch (failure: RuntimeException) {
            AppLogger.warn("component=mcp-control stage=$stage error=${failure.javaClass.name}")
        }
    }

    private fun loadPersisted(): McpPersistedState =
        try {
            store.load()
        } catch (failure: Exception) {
            AppLogger.warn("component=mcp-control stage=load error=${failure.javaClass.name}")
            McpPersistedState(null, false, emptyMap())
        }

    private fun persist() {
        try {
            store.save(service.currentSettings, enabledFlag)
        } catch (failure: Exception) {
            AppLogger.warn("component=mcp-control stage=save error=${failure.javaClass.name}")
        }
    }

    private fun applyToolStates(states: Map<String, Boolean>) {
        val known = service.tools().map { it.name }.toSet()
        states.filterKeys { it in known }.forEach { (name, on) -> service.setToolEnabled(name, on) }
    }

    private fun refresh() = publish(describe(service.status))

    private fun describe(status: McpServerStatus): McpControlStatus {
        val settings = service.currentSettings
        val state = when (status.state) {
            McpServerState.STOPPED -> McpControlState.STOPPED
            McpServerState.STARTING -> McpControlState.STARTING
            McpServerState.RUNNING -> McpControlState.RUNNING
            McpServerState.STOPPING -> McpControlState.STOPPING
            McpServerState.ERROR -> McpControlState.FAILED
        }
        return McpControlStatus(
            state = state,
            enabled = enabledFlag,
            bindAddress = settings.bindAddress,
            port = settings.port,
            endpointUrl = status.endpointUrl ?: settings.endpointUrl,
            reason = if (state == McpControlState.FAILED) status.message ?: UNKNOWN_FAILURE else null
        )
    }

    private fun publish(next: McpControlStatus) {
        snapshot = next
        listeners.forEach { notify(it, next) }
    }

    private fun notify(listener: McpStatusListener, status: McpControlStatus) {
        try {
            listener.statusChanged(status)
        } catch (failure: RuntimeException) {
            AppLogger.warn("component=mcp-control stage=listener error=${failure.javaClass.name}")
        }
    }

    companion object {
        const val TRANSPORT: String = "HTTP+SSE"
        const val LOOPBACK_ADDRESS: String = McpSettings.DEFAULT_BIND_ADDRESS
        private const val WORKER_THREAD = "mcp-control"
        private const val CLOSE_TIMEOUT_SECONDS = 5L
        private const val UNKNOWN_FAILURE = "The MCP server could not be started."
        private val IPV4_LOOPBACK = Regex("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}")

        fun isLoopbackAddress(address: String): Boolean = IPV4_LOOPBACK.matches(address.trim())

        fun loopbackOnly(settings: McpSettings): McpSettings =
            if (isLoopbackAddress(settings.bindAddress)) settings else settings.copy(bindAddress = LOOPBACK_ADDRESS)

        fun create(
            operations: OperationRegistry,
            engine: ExecutionEngine,
            store: McpControlStore = InMemoryMcpControlStore()
        ): McpServerController =
            McpServerController(McpService(operations, engine, ownsEngine = false), store)
    }
}
