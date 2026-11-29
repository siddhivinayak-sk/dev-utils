package com.sk.devutils.app

import com.sk.cryptoutils.mcp.McpService
import com.sk.cryptoutils.mcp.McpSettings
import com.sk.cryptoutils.persist.store.McpPersistedState
import com.sk.cryptoutils.persist.store.McpSettingsStore
import com.sk.devutils.persist.StoreTestDatabase
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpServerControllerTest {

    private val controllers = ArrayList<McpServerController>()

    @AfterTest
    fun tearDown() {
        controllers.forEach { runCatching { it.close() } }
    }

    @Test
    fun `server stays stopped and disabled by default`() {
        val port = freePort()
        val controller = controller(McpSettings(bindAddress = LOOPBACK, port = port))
        assertEquals(McpControlState.STOPPED, controller.status.state)
        assertFalse(controller.enabled)

        val restored = await(controller.restore())

        assertEquals(McpControlState.STOPPED, restored.state)
        assertFalse(restored.enabled)
        assertFalse(listening(port))
    }

    @Test
    fun `fresh configuration store keeps the server disabled`() {
        val location = StoreTestDatabase.newLocation()
        StoreTestDatabase.open(location).use { connection ->
            val service = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = freePort()))
            val controller = track(McpServerController(service, PersistentMcpControlStore(connection)))
            val restored = await(controller.restore())
            assertEquals(McpControlState.STOPPED, restored.state)
            assertFalse(restored.enabled)
            controller.close()
        }
    }

    @Test
    fun `start reports running on loopback and stop returns to stopped`() {
        val port = freePort()
        val controller = controller(McpSettings(bindAddress = LOOPBACK, port = port))
        val seen = CopyOnWriteArrayList<McpControlState>()
        controller.addStatusListener { seen.add(it.state) }

        val running = await(controller.start())

        assertEquals(McpControlState.RUNNING, running.state)
        assertEquals(LOOPBACK, running.bindAddress)
        assertEquals(port, running.port)
        assertEquals(McpServerController.TRANSPORT, running.transport)
        assertTrue(running.loopbackOnly)
        assertTrue(running.endpointUrl.contains(":$port/"), running.endpointUrl)
        assertNull(running.reason)
        assertTrue(listening(port))

        val stopped = await(controller.stop())

        assertEquals(McpControlState.STOPPED, stopped.state)
        assertFalse(listening(port))
        assertEquals(
            listOf(
                McpControlState.STOPPED,
                McpControlState.STARTING,
                McpControlState.RUNNING,
                McpControlState.STOPPING,
                McpControlState.STOPPED
            ),
            seen.toList()
        )
    }

    @Test
    fun `wildcard bind addresses are narrowed to loopback`() {
        val port = freePort()
        val controller = controller(McpSettings(bindAddress = "0.0.0.0", port = port))
        assertEquals(LOOPBACK, controller.status.bindAddress)

        val persisted = McpPersistedState(McpSettings(bindAddress = "192.168.1.20", port = port), false, emptyMap())
        val other = track(
            McpServerController(
                McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = freePort())),
                InMemoryMcpControlStore(persisted)
            )
        )
        val restored = await(other.restore())
        assertEquals(LOOPBACK, restored.bindAddress)
        assertEquals(port, restored.port)
        assertTrue(McpServerController.isLoopbackAddress("127.0.0.1"))
        assertFalse(McpServerController.isLoopbackAddress("::"))
        assertFalse(McpServerController.isLoopbackAddress("localhost"))
    }

    @Test
    fun `enable flag persists through the mcp settings store and auto-starts on restore`() {
        val location = StoreTestDatabase.newLocation()
        val port = freePort()
        StoreTestDatabase.open(location).use { connection ->
            val service = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = port))
            val controller = track(McpServerController(service, PersistentMcpControlStore(connection)))
            await(controller.restore())
            val enabled = await(controller.setEnabled(true))
            assertTrue(enabled.enabled)
            assertEquals(McpControlState.STOPPED, enabled.state)
            controller.close()
            val stored = McpSettingsStore(connection).load()
            assertTrue(stored.enabled)
            assertEquals(port, stored.settings?.port)
        }
        StoreTestDatabase.open(location).use { connection ->
            val service = McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = freePort()))
            val controller = track(McpServerController(service, PersistentMcpControlStore(connection)))
            val restored = await(controller.restore())
            assertTrue(restored.enabled)
            assertEquals(McpControlState.RUNNING, restored.state)
            assertEquals(port, restored.port)
            await(controller.setEnabled(false))
            controller.close()
            assertFalse(listening(port))
            assertFalse(McpSettingsStore(connection).load().enabled)
        }
    }

    @Test
    fun `busy port reports failure with a reason`() {
        ServerSocket(0, 0, java.net.InetAddress.getByName(LOOPBACK)).use { blocker ->
            val controller = controller(McpSettings(bindAddress = LOOPBACK, port = blocker.localPort))
            val failed = await(controller.start())
            assertEquals(McpControlState.FAILED, failed.state)
            assertNotNull(failed.reason)
            assertTrue(failed.reason!!.contains(blocker.localPort.toString()), failed.reason)
        }
    }

    @Test
    fun `close stops the server and later starts are ignored`() {
        val port = freePort()
        val controller = controller(McpSettings(bindAddress = LOOPBACK, port = port))
        assertEquals(McpControlState.RUNNING, await(controller.start()).state)

        controller.close()

        assertTrue(controller.isClosed)
        assertEquals(McpControlState.STOPPED, controller.status.state)
        assertFalse(listening(port))
        assertEquals(McpControlState.STOPPED, await(controller.start()).state)
        assertFalse(listening(port))
    }

    private fun controller(settings: McpSettings): McpServerController =
        track(McpServerController(McpService(initialSettings = settings)))

    private fun track(controller: McpServerController): McpServerController {
        controllers.add(controller)
        return controller
    }

    private fun await(future: CompletableFuture<McpControlStatus>): McpControlStatus =
        future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)

    private fun listening(port: Int): Boolean =
        try {
            Socket().use { it.connect(InetSocketAddress(LOOPBACK, port), CONNECT_TIMEOUT_MILLIS) }
            true
        } catch (refused: java.io.IOException) {
            false
        }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val TIMEOUT_SECONDS = 15L
        const val CONNECT_TIMEOUT_MILLIS = 1000
    }
}
