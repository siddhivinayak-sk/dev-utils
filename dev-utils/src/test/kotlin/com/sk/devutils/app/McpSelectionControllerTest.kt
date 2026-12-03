package com.sk.devutils.app

import com.sk.cryptoutils.mcp.McpActivityOutcome
import com.sk.cryptoutils.mcp.McpService
import com.sk.cryptoutils.mcp.McpSettings
import com.sk.cryptoutils.persist.store.McpToolSelectorStore
import com.sk.devutils.mcp.McpAccessSettings
import com.sk.devutils.mcp.ToolProfile
import com.sk.devutils.mcp.UtilityMcpToolAdapter
import com.sk.devutils.mcp.UtilityMcpToolCatalog
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.text.TextSuiteUtility
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpSelectionControllerTest {

    private val controllers = ArrayList<McpServerController>()
    private val executors = ArrayList<UtilityExecutor>()

    @AfterTest
    fun tearDown() {
        controllers.forEach { runCatching { it.close() } }
        executors.forEach { runCatching { it.close() } }
    }

    private class FakeUtility(id: String, category: UtilityCategory) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = "Fake $id",
            category = category,
            summary = "summary of $id",
            inputKind = InputKind.BINARY,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false,
            sensitiveInput = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(ByteArray(0), SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false

        override fun readiness(): UtilityReadiness = UtilityReadiness.Ready
    }

    private fun factory(): UtilityAdapterFactory = { settings ->
        val registry = UtilityRegistry(
            listOf(
                TextSuiteUtility(),
                FakeUtility("pdf.creator", UtilityCategory.PDF),
                FakeUtility("pdf.redactor", UtilityCategory.PDF),
                FakeUtility("http-client", UtilityCategory.NETWORK)
            )
        )
        val executor = UtilityExecutor(workerCount = 1).also { executors += it }
        UtilityMcpToolAdapter(registry, executor, UtilityMcpToolCatalog.build(registry), settings)
    }

    private fun controller(store: McpSelectionStore, control: McpControlStore = InMemoryMcpControlStore()): McpServerController {
        val service = McpService(initialSettings = McpSettings(bindAddress = "127.0.0.1", port = 0))
        return McpServerController(service, control, true, store, factory()).also {
            controllers += it
            services[it] = service
        }
    }

    private val services = HashMap<McpServerController, McpService>()

    private fun <T> await(future: CompletableFuture<T>): T = future.get(15, TimeUnit.SECONDS)

    private fun McpSelectionState.enabledNames(): Set<String> = tools.filter { it.enabled }.map { it.name }.toSet()

    @Test
    fun `restore registers utility tools with their default states`() {
        val controller = controller(InMemoryMcpSelectionStore())
        await(controller.restore())
        val state = controller.selection
        val enabled = state.enabledNames()
        assertTrue("pdf_create" in enabled)
        assertTrue("text_transform" in enabled)
        assertTrue("hash" in enabled)
        assertFalse("pdf_redact" in enabled)
        assertFalse("http_client" in enabled)
        assertTrue(state.tools.any { it.name == "pdf_redact" })
        assertEquals(ToolProfile.CUSTOM, state.profile)
    }

    @Test
    fun `applying a profile sets members only and keeps default-disabled tools off`() {
        val controller = controller(InMemoryMcpSelectionStore())
        await(controller.restore())

        val pdf = await(controller.applyProfile(ToolProfile.PDF))
        assertEquals(ToolProfile.PDF, pdf.profile)
        assertEquals(setOf("pdf_create"), pdf.enabledNames())

        val text = await(controller.applyProfile(ToolProfile.TEXT))
        assertTrue(text.enabledNames().containsAll(setOf("text_transform", "text_list_actions", "encode", "decode")))
        assertFalse("pdf_create" in text.enabledNames())

        val minimal = await(controller.applyProfile(ToolProfile.MINIMAL))
        assertEquals(setOf("hash", "encode", "decode", "text_transform", "text_list_actions"), minimal.enabledNames())

        val crypto = await(controller.applyProfile(ToolProfile.CRYPTO))
        assertTrue("hash" in crypto.enabledNames())
        assertFalse("pdf_create" in crypto.enabledNames())

        val all = await(controller.applyProfile(ToolProfile.ALL))
        assertEquals(all.tools.filter { it.defaultEnabled }.map { it.name }.toSet(), all.enabledNames())
        assertFalse("pdf_redact" in all.enabledNames())
    }

    @Test
    fun `manual change switches the profile to custom and bulk actions work`() {
        val store = InMemoryMcpSelectionStore()
        val controller = controller(store)
        await(controller.restore())
        await(controller.applyProfile(ToolProfile.PDF))

        val changed = await(controller.setToolEnabled("hash", true))
        assertEquals(ToolProfile.CUSTOM, changed.profile)
        assertTrue("hash" in changed.enabledNames())
        assertEquals("custom", store.load().activeProfile)

        assertTrue(await(controller.selectNone()).enabledNames().isEmpty())
        val all = await(controller.selectAll())
        assertEquals(all.tools.size, all.enabledCount)
        val reset = await(controller.resetToDefaults())
        assertEquals(reset.tools.filter { it.defaultEnabled }.map { it.name }.toSet(), reset.enabledNames())
    }

    @Test
    fun `selection persists and is restored in a later session`() {
        val location = StoreTestDatabase.newLocation()
        StoreTestDatabase.open(location).use { connection ->
            val controller = controller(PersistentMcpSelectionStore(McpToolSelectorStore(connection)))
            await(controller.restore())
            await(controller.applyProfile(ToolProfile.PDF))
            await(controller.setToolEnabled("pdf_redact", true))
            await(controller.setFileAllowList(listOf(" C:\\work ", "", "C:\\work")))
            await(controller.setHostAllowList(listOf("example.com")))
            await(controller.setMaxResultBytes(2048))
            await(controller.setAllowPrivateAddresses(true))
            controller.close()
        }
        StoreTestDatabase.open(location).use { connection ->
            val controller = controller(PersistentMcpSelectionStore(McpToolSelectorStore(connection)))
            await(controller.restore())
            val state = controller.selection
            assertEquals(setOf("pdf_create", "pdf_redact"), state.enabledNames())
            assertEquals(ToolProfile.CUSTOM, state.profile)
            assertEquals(
                McpAccessSettings(listOf("C:\\work"), listOf("example.com"), 2048, true),
                state.access
            )
        }
    }

    @Test
    fun `selection changes notify the registry listeners that drive list_changed`() {
        val controller = controller(InMemoryMcpSelectionStore())
        await(controller.restore())
        val notifications = AtomicInteger()
        val service = controllerService(controller)
        service.toolRegistry.addSelectionListener { notifications.incrementAndGet() }

        await(controller.applyProfile(ToolProfile.PDF))

        assertTrue(notifications.get() > 0)
    }

    @Test
    fun `save failure is reported and the running selection is kept`() {
        val failing = object : McpSelectionStore by InMemoryMcpSelectionStore() {
            override fun saveToolStates(states: Map<String, Boolean>) = throw IllegalStateException("disk full")
        }
        val controller = controller(failing)
        await(controller.restore())

        val state = await(controller.setToolEnabled("pdf_redact", true))

        assertNotNull(state.saveError)
        assertTrue("pdf_redact" in state.enabledNames())
        assertTrue("pdf_redact" in controller.selection.enabledNames())
        assertNull(controller.selection.saveError)
        val last = controllerService(controller).activityLog.entries().last()
        assertEquals(McpActivityOutcome.FAILED, last.outcome)
    }

    @Test
    fun `invalid result size is rejected and activity log holds no allow-list values`() {
        val controller = controller(InMemoryMcpSelectionStore())
        await(controller.restore())

        val rejected = await(controller.setMaxResultBytes(0))
        assertNotNull(rejected.saveError)
        assertEquals(McpToolSelectorStore.DEFAULT_MAX_RESULT_BYTES, rejected.access.maxResultBytes)

        await(controller.setFileAllowList(listOf("C:\\secret-dir")))
        await(controller.setHostAllowList(listOf("internal.example")))
        val log = controllerService(controller).activityLog.exportText()
        assertTrue(log.contains(McpServerController.CONFIG_METHOD))
        assertFalse(log.contains("secret-dir"))
        assertFalse(log.contains("internal.example"))
    }

    private fun controllerService(controller: McpServerController): McpService = services.getValue(controller)
}
