package com.sk.cryptoutils.mcp

import java.net.ServerSocket
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue

class McpServiceLifecycleTest {

    private val guard: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mcp-lifecycle-guard").apply { isDaemon = true }
    }
    private var service: McpService? = null
    private var extra: McpService? = null

    @AfterEach
    fun tearDown() {
        runCatching { bounded { extra?.stop() } }
        runCatching { bounded { extra?.close() } }
        runCatching { bounded { service?.stop() } }
        runCatching { bounded { service?.close() } }
        guard.shutdownNow()
    }

    @Test
    fun startExposesRunningStateAndEndpoint() {
        val port = freePort()
        val started = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = port))
        service = started

        bounded { started.start() }

        assertEquals(McpServerState.RUNNING, started.state)
        val endpoint = started.endpointUrl
        assertNotNull(endpoint)
        assertTrue(endpoint!!.contains(port.toString()))
    }

    @Test
    fun applySettingsAndRestartBindsNewPort() {
        val first = freePort()
        val started = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = first))
        service = started
        bounded { started.start() }
        assertEquals(McpServerState.RUNNING, started.state)

        val second = freePort()
        started.applySettings(McpSettings(bindAddress = LOOPBACK, port = second))
        bounded { started.restart() }

        assertEquals(McpServerState.RUNNING, started.state)
        assertEquals(second, started.currentSettings.port)
        val endpoint = started.endpointUrl
        assertNotNull(endpoint)
        assertTrue(endpoint!!.contains(second.toString()))
    }

    @Test
    fun stopReturnsToStoppedState() {
        val started = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = freePort()))
        service = started
        bounded { started.start() }
        assertEquals(McpServerState.RUNNING, started.state)

        bounded { started.stop() }
        assertEquals(McpServerState.STOPPED, started.state)
    }

    @Test
    fun disablingToolRemovesItFromListedTools() {
        val started = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = freePort()))
        service = started

        started.setToolEnabled("mac", false)

        val listed = started.listedTools().map { it.name }
        val all = started.tools().map { it.name }
        assertFalse(listed.contains("mac"))
        assertTrue(all.contains("mac"))
    }

    @Test
    fun startTwiceKeepsRunningState() {
        val started = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = freePort()))
        service = started
        bounded { started.start() }
        bounded { started.start() }
        assertEquals(McpServerState.RUNNING, started.state)
    }

    @Test
    fun stopWhenAlreadyStoppedIsNoop() {
        val started = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = freePort()))
        service = started
        bounded { started.stop() }
        assertEquals(McpServerState.STOPPED, started.state)
    }

    @Test
    fun stateListenerObservesStartAndStop() {
        val started = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = freePort()))
        service = started
        val seen = CopyOnWriteArrayList<McpServerState>()
        val listener = McpServerStateListener { status -> seen.add(status.state) }
        started.addStateListener(listener)

        bounded { started.start() }
        bounded { started.stop() }
        started.removeStateListener(listener)

        assertTrue(seen.contains(McpServerState.RUNNING))
        assertTrue(seen.contains(McpServerState.STOPPED))
    }

    @Test
    fun startOnBusyPortReportsError() {
        val port = freePort()
        val first = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = port))
        service = first
        bounded { first.start() }
        assertEquals(McpServerState.RUNNING, first.state)

        val second = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = port))
        extra = second
        bounded { second.start() }

        assertEquals(McpServerState.ERROR, second.state)
        assertNotNull(second.status.message)
    }

    @Test
    fun runningServiceExposesSessionsToolsAndStatus() {
        val started = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = freePort()))
        service = started
        bounded { started.start() }

        assertEquals(0, started.activeSessionCount())
        assertTrue(started.sessions().isEmpty())
        assertTrue(started.tools().isNotEmpty())
        assertEquals(McpServerState.RUNNING, started.status.state)
        assertTrue(started.currentSettings.port > 0)
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private fun <T> bounded(work: Callable<T>): T {
        val future = guard.submit(work)
        return try {
            future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (failure: Exception) {
            future.cancel(true)
            throw IllegalStateException("lifecycle step timed out", failure)
        }
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val TIMEOUT_SECONDS = 10L
    }
}
