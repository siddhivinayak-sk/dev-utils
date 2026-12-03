package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.mcp.McpServerState
import com.sk.cryptoutils.mcp.McpServerStateListener
import com.sk.cryptoutils.mcp.McpServerStatus
import com.sk.cryptoutils.mcp.McpService
import com.sk.cryptoutils.mcp.McpTool
import com.sk.cryptoutils.mcp.McpSettings
import com.sk.cryptoutils.mcp.McpActivityEntry
import com.sk.cryptoutils.mcp.McpActivityOutcome
import com.sk.cryptoutils.persist.store.McpPersistedState
import com.sk.devutils.mcp.McpAccessSettings
import com.sk.devutils.mcp.ToolProfile
import com.sk.devutils.mcp.UtilityMcpToolAdapter
import com.sk.devutils.util.spi.UtilityCategory
import java.time.Instant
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

typealias UtilityAdapterFactory = (settings: () -> McpAccessSettings) -> UtilityMcpToolAdapter

data class McpToolSelection(val name: String, val enabled: Boolean, val defaultEnabled: Boolean)

data class McpSelectionState(
    val profile: ToolProfile,
    val tools: List<McpToolSelection>,
    val access: McpAccessSettings,
    val saveError: String? = null
) {
    val enabledCount: Int get() = tools.count { it.enabled }
}

fun interface McpSelectionListener {
    fun selectionChanged(state: McpSelectionState)
}

class McpServerController(
    private val service: McpService,
    private val store: McpControlStore = InMemoryMcpControlStore(),
    private val ownsService: Boolean = true,
    private val selectionStore: McpSelectionStore = InMemoryMcpSelectionStore(),
    private val utilityAdapterFactory: UtilityAdapterFactory? = null,
    private val unavailableProvider: () -> Map<String, String> = { emptyMap() }
) : AutoCloseable {

    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, WORKER_THREAD).apply { isDaemon = true }
    }
    private val listeners = CopyOnWriteArrayList<McpStatusListener>()
    private val closed = AtomicBoolean(false)
    private val serverListener = McpServerStateListener { publish(describe(it)) }

    @Volatile
    private var enabledFlag = false

    private val selectionListeners = CopyOnWriteArrayList<McpSelectionListener>()

    @Volatile
    private var activeProfile = ToolProfile.CUSTOM

    @Volatile
    private var access = McpAccessSettings()

    @Volatile
    private var utilityCategories: Map<String, UtilityCategory> = emptyMap()

    private var utilityToolsRegistered = false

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
        val selected = loadSelection()
        access = McpAccessSettings.of(selected)
        activeProfile = ToolProfile.fromId(selected.activeProfile)
        registerUtilityTools()
        applyToolStates(persisted.toolStates + selected.toolStates)
        publishSelection(null)
        val settings = persisted.settings
        if (settings != null && !snapshot.active) service.applySettings(loopbackOnly(settings))
        refresh()
        if (enabledFlag && !closed.get()) service.start()
    }

    fun start(): CompletableFuture<McpControlStatus> = submit("start") {
        if (!closed.get()) {
            registerUtilityTools()
            service.start()
        }
    }

    val selection: McpSelectionState get() = describeSelection(null)

    fun toolCatalog(): List<McpTool> = service.tools()

    fun utilityCategory(toolName: String): UtilityCategory? = utilityCategories[toolName]

    fun unavailableTools(): Map<String, String> =
        try {
            unavailableProvider()
        } catch (failure: RuntimeException) {
            AppLogger.warn("component=mcp-control stage=unavailable error=${failure.javaClass.name}")
            emptyMap()
        }

    fun addSelectionListener(listener: McpSelectionListener): AutoCloseable {
        selectionListeners.add(listener)
        return AutoCloseable { selectionListeners.remove(listener) }
    }

    fun applyProfile(profile: ToolProfile): CompletableFuture<McpSelectionState> = submitSelection("profile") {
        registerUtilityTools()
        if (profile == ToolProfile.CUSTOM) {
            activeProfile = profile
            persistSelection(profile.id, emptyMap(), "profile=custom")
        } else {
            val members = profile.members(service.tools(), utilityCategories)
            val states = service.tools().associate { it.name to (it.name in members) }
            states.forEach { (name, on) -> service.setToolEnabled(name, on) }
            activeProfile = profile
            persistSelection(profile.id, states, "profile=${profile.id} enabled=${members.size}")
        }
    }

    fun setToolEnabled(name: String, enabled: Boolean): CompletableFuture<McpSelectionState> =
        setToolsEnabled(mapOf(name to enabled))

    fun setToolsEnabled(states: Map<String, Boolean>): CompletableFuture<McpSelectionState> =
        submitSelection("select") {
            val known = service.tools().map { it.name }.toSet()
            val applied = states.filterKeys { it in known }
            applied.forEach { (name, on) -> service.setToolEnabled(name, on) }
            activeProfile = ToolProfile.CUSTOM
            persistSelection(ToolProfile.CUSTOM.id, applied, "changed=${applied.size}")
        }

    fun selectAll(): CompletableFuture<McpSelectionState> =
        setToolsEnabled(service.tools().associate { it.name to true })

    fun selectNone(): CompletableFuture<McpSelectionState> =
        setToolsEnabled(service.tools().associate { it.name to false })

    fun resetToDefaults(): CompletableFuture<McpSelectionState> =
        setToolsEnabled(service.tools().associate { it.name to it.defaultEnabled })

    fun setFileAllowList(directories: List<String>): CompletableFuture<McpSelectionState> =
        submitSelection("file-allow-list") {
            val cleaned = cleanEntries(directories)
            access = access.copy(fileAllowList = cleaned)
            saveAccess("file allow list entries=${cleaned.size}") { selectionStore.saveFileAllowList(cleaned) }
        }

    fun setHostAllowList(patterns: List<String>): CompletableFuture<McpSelectionState> =
        submitSelection("host-allow-list") {
            val cleaned = cleanEntries(patterns)
            access = access.copy(hostAllowList = cleaned)
            saveAccess("host allow list entries=${cleaned.size}") { selectionStore.saveHostAllowList(cleaned) }
        }

    fun setMaxResultBytes(bytes: Long): CompletableFuture<McpSelectionState> = submitSelection("max-result") {
        if (bytes <= 0) {
            pendingError = "The maximum result size must be positive."
        } else {
            access = access.copy(maxResultBytes = bytes)
            saveAccess("max result bytes=$bytes") { selectionStore.saveMaxResultBytes(bytes) }
        }
    }

    fun setAllowPrivateAddresses(allowed: Boolean): CompletableFuture<McpSelectionState> =
        submitSelection("private-addresses") {
            access = access.copy(allowPrivateAddresses = allowed)
            saveAccess("allow private addresses=$allowed") { selectionStore.saveAllowPrivateAddresses(allowed) }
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

    private var pendingError: String? = null

    private fun submitSelection(stage: String, block: () -> Unit): CompletableFuture<McpSelectionState> {
        if (closed.get()) return CompletableFuture.completedFuture(selection)
        return try {
            CompletableFuture.supplyAsync({
                pendingError = null
                runStage(stage, block)
                publishSelection(pendingError)
            }, worker)
        } catch (rejected: RejectedExecutionException) {
            CompletableFuture.completedFuture(selection)
        }
    }

    private fun publishSelection(error: String?): McpSelectionState {
        val state = describeSelection(error)
        selectionListeners.forEach {
            try {
                it.selectionChanged(state)
            } catch (failure: RuntimeException) {
                AppLogger.warn("component=mcp-control stage=selection-listener error=${failure.javaClass.name}")
            }
        }
        return state
    }

    private fun describeSelection(error: String?): McpSelectionState =
        McpSelectionState(
            profile = activeProfile,
            tools = service.tools().map { McpToolSelection(it.name, it.enabled, it.defaultEnabled) },
            access = access,
            saveError = error
        )

    private fun loadSelection() =
        try {
            selectionStore.load()
        } catch (failure: Exception) {
            AppLogger.warn("component=mcp-control stage=load-selection error=${failure.javaClass.name}")
            InMemoryMcpSelectionStore().load()
        }

    private fun registerUtilityTools() {
        val factory = utilityAdapterFactory ?: return
        if (utilityToolsRegistered) return
        val adapter = factory { access }
        adapter.registerWith(service.toolRegistry)
        utilityCategories = adapter.tools().associate { it.name to it.category }
        utilityToolsRegistered = true
    }

    private fun persistSelection(profileId: String, states: Map<String, Boolean>, detail: String) {
        try {
            if (states.isNotEmpty()) selectionStore.saveToolStates(states)
            selectionStore.saveProfile(profileId)
            recordActivity("selection $detail", true)
        } catch (failure: Exception) {
            reportSaveFailure("save-selection", failure, "selection $detail")
        }
    }

    private fun saveAccess(detail: String, save: () -> Unit) {
        try {
            save()
            recordActivity(detail, true)
        } catch (failure: Exception) {
            reportSaveFailure("save-access", failure, detail)
        }
    }

    private fun reportSaveFailure(stage: String, failure: Exception, detail: String) {
        AppLogger.warn("component=mcp-control stage=$stage error=${failure.javaClass.name}")
        pendingError = "The MCP selection could not be saved (${failure.javaClass.simpleName})."
        recordActivity(detail, false)
    }

    private fun recordActivity(detail: String, succeeded: Boolean) {
        service.activityLog.record(
            McpActivityEntry(
                timestamp = Instant.now(),
                clientAddress = LOCAL_CLIENT,
                method = CONFIG_METHOD,
                toolName = null,
                elapsedMillis = 0,
                requestBytes = 0,
                responseBytes = 0,
                outcome = if (succeeded) McpActivityOutcome.SUCCEEDED else McpActivityOutcome.FAILED,
                detail = detail
            )
        )
    }

    private fun cleanEntries(values: List<String>): List<String> =
        values.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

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
        const val CONFIG_METHOD: String = "config/selection"
        private const val LOCAL_CLIENT = "local"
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
            store: McpControlStore = InMemoryMcpControlStore(),
            selectionStore: McpSelectionStore = InMemoryMcpSelectionStore(),
            utilityAdapterFactory: UtilityAdapterFactory? = null,
            unavailableProvider: () -> Map<String, String> = { emptyMap() }
        ): McpServerController =
            McpServerController(
                McpService(operations, engine, ownsEngine = false),
                store,
                true,
                selectionStore,
                utilityAdapterFactory,
                unavailableProvider
            )
    }
}
