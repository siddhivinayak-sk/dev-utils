package com.sk.devutils.ui.shell

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.devutils.app.SessionSecrets
import com.sk.devutils.app.StartupNotices
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.PersistedTab
import com.sk.devutils.persist.PipelineStep
import com.sk.devutils.persist.RecipeStore
import com.sk.devutils.persist.SessionService
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.persist.TabContent
import com.sk.devutils.ui.tab.HistoryEntry
import com.sk.devutils.ui.tab.OperationHistory
import com.sk.devutils.ui.tab.OperationHistoryPanel
import com.sk.devutils.ui.tab.OutcomeView
import com.sk.devutils.ui.tab.RunInput
import com.sk.devutils.ui.tab.TabRunController
import com.sk.devutils.ui.tab.TabRunView
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.crypto.CryptoOptionKeys
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import com.sk.devutils.util.inspect.KeystoreTool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SecretOptions
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.time.Instant
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionSecretsTest {

    private class SecretUtility(id: String, name: String, sensitive: Boolean = false) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = name,
            category = UtilityCategory.CRYPTO,
            summary = name,
            inputKind = InputKind.TEXT,
            options = listOf(
                UtilityOption.TextField(KEY, "Key", "", required = false, secret = true),
                UtilityOption.TextField(MODE, "Mode", "", required = false)
            ),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false,
            sensitiveInput = sensitive
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    private val signer = SecretUtility("signer", "Signer")
    private val hasher = SecretUtility("hasher", "Hasher", sensitive = true)
    private val registry = UtilityRegistry(listOf(signer, hasher))

    @Test
    fun `toPersisted drops secret options and sensitive input and keeps a value free marker`() {
        val tab = UtilityTab(1, hasher, "Hasher", "pw-$SECRET", mapOf(KEY to SECRET, MODE to "x"), "UTF-8", LineEnding.LF)
        val persisted = tab.toPersisted()
        assertEquals(mapOf(MODE to "x", SecretOptions.MARKER_KEY to "$KEY,${SecretOptions.INPUT_ROLE}"), persisted.options)
        assertEquals(TabContent.Stored(""), persisted.inputContent)
        assertFalse(persisted.toString().contains(SECRET))
        assertEquals(SECRET, tab.options[KEY])
        assertEquals("pw-$SECRET", tab.inputText)
        val plain = UtilityTab(2, signer, "Signer", "text", mapOf(KEY to "", MODE to "y"), "UTF-8", LineEnding.LF)
        assertEquals(mapOf(MODE to "y"), plain.toPersisted().options)
        assertEquals(TabContent.Stored("text"), plain.toPersisted().inputContent)
    }

    @Test
    fun `secrets stay in memory across tab switches duplicates and reopen`() {
        StoreTestDatabase.withSession(StoreTestDatabase.newLocation()) { service ->
            val manager = TabManager(service, autoPersist = false)
            val first = manager.open(signer)
            first.options = mapOf(KEY to SECRET)
            manager.open(hasher)
            manager.activate(first)
            assertEquals(SECRET, manager.activeTab()?.options?.get(KEY))
            assertEquals(SECRET, manager.duplicate(first).options[KEY])
            manager.close(first)
            assertEquals(SECRET, manager.reopenLast()?.options?.get(KEY))
        }
    }

    @Test
    fun `option form keeps the in memory secret when the view is rebuilt`() {
        val tab = UtilityTab(1, signer, "Signer", "", mapOf(KEY to SECRET), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            repeat(2) {
                onEdt {
                    val view = UtilityTabView(tab, executor)
                    assertEquals(SECRET, view.optionForm.state.values[KEY])
                    view.close()
                }
            }
            assertEquals(SECRET, tab.options[KEY])
        }
    }

    @Test
    fun `restore lists tabs whose secrets were dropped and the database holds none`() {
        val location = StoreTestDatabase.newLocation()
        StoreTestDatabase.open(location).use { connection ->
            val manager = TabManager(SessionService(connection), autoPersist = false)
            manager.open(signer).options = mapOf(KEY to SECRET, MODE to "m")
            manager.open(hasher).inputText = "pw-$SECRET"
            manager.open(signer).options = mapOf(MODE to "plain")
            assertTrue(manager.persist())
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT options_json, content_text FROM session_tab").use { rows ->
                    while (rows.next()) {
                        assertFalse(rows.getString(1).contains(SECRET))
                        assertFalse(rows.getString(2).orEmpty().contains(SECRET))
                    }
                }
            }
        }
        repeat(2) {
            StoreTestDatabase.withSession(location) { service ->
                val manager = TabManager(service, autoPersist = false)
                val restore = manager.restore(registry)
                assertEquals(listOf("Signer", "Hasher"), restore.secretTabs.map { it.title })
                val notice = Messages.text("startup.notice.secrets", "Signer, Hasher")
                assertTrue(notice in StartupNotices.of(restore))
                assertEquals(mapOf(MODE to "m"), restore.tabs[0].options)
                assertEquals("", restore.tabs[1].inputText)
                assertTrue(manager.persist())
            }
        }
    }

    @Test
    fun `session service strips secrets from tabs and recipes`() {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val service = SessionService(connection, secretFields = SessionSecrets.lookup(registry))
            val tabs = listOf(
                PersistedTab("signer", "Signer", mapOf(KEY to SECRET, MODE to "m"), TabContent.Stored("in"), "UTF-8", LineEnding.LF),
                PersistedTab("hasher", "Hasher", emptyMap(), TabContent.Stored("pw-$SECRET"), "UTF-8", LineEnding.LF)
            )
            assertTrue(service.update { it.copy(tabs = tabs, activeTabIndex = 0) })
            val steps = listOf(PipelineStep("signer", mapOf(KEY to SECRET, MODE to "m")))
            RecipeStore(service).save("Sign", steps)
            val state = service.load().state
            assertEquals(mapOf(MODE to "m"), state.tabs[0].options)
            assertEquals(TabContent.Stored("in"), state.tabs[0].inputContent)
            assertEquals(TabContent.Stored(""), state.tabs[1].inputContent)
            assertEquals(mapOf(MODE to "m"), RecipeStore(service).load("Sign")?.steps?.single()?.options)
        }
    }

    @Test
    fun `one shot keystore confirmation is not persisted in tabs or recipes`() {
        val tool = KeystoreTool()
        val registry = UtilityRegistry(listOf(tool))
        val options = mapOf(
            KeystoreTool.ACTION to KeystoreTool.CHANGE_STORE_PASSWORD, KeystoreTool.CONFIRM_CHANGE to "true",
            KeystoreTool.NEW_PASSWORD to SECRET, KeystoreTool.REPEAT_PASSWORD to SECRET,
            KeystoreTool.IMPORT_VALUE to SECRET, KeystoreTool.REPEAT_IMPORT_VALUE to SECRET,
            KeystoreTool.CONFIRM_EXTRACT to "true", KeystoreTool.EXTRACT_PASSWORD to SECRET,
            KeystoreTool.REPEAT_EXTRACT_PASSWORD to SECRET, KeystoreTool.CONFIRM_BUNDLE to "true",
            KeystoreTool.BUNDLE_INPUT_PASSWORD to SECRET, KeystoreTool.BUNDLE_PASSWORD to SECRET,
            KeystoreTool.REPEAT_BUNDLE_PASSWORD to SECRET
        )
        val tab = UtilityTab(1, tool, "Keystore", "", options, "UTF-8", LineEnding.LF)
        assertFalse(KeystoreTool.CONFIRM_CHANGE in tab.toPersisted().options)
        assertFalse(KeystoreTool.NEW_PASSWORD in tab.toPersisted().options)
        assertFalse(KeystoreTool.REPEAT_PASSWORD in tab.toPersisted().options)
        assertFalse(KeystoreTool.IMPORT_VALUE in tab.toPersisted().options)
        assertFalse(KeystoreTool.REPEAT_IMPORT_VALUE in tab.toPersisted().options)
        assertFalse(KeystoreTool.CONFIRM_EXTRACT in tab.toPersisted().options)
        assertFalse(KeystoreTool.EXTRACT_PASSWORD in tab.toPersisted().options)
        assertFalse(KeystoreTool.REPEAT_EXTRACT_PASSWORD in tab.toPersisted().options)
        assertFalse(KeystoreTool.CONFIRM_BUNDLE in tab.toPersisted().options)
        assertFalse(KeystoreTool.BUNDLE_INPUT_PASSWORD in tab.toPersisted().options)
        assertFalse(KeystoreTool.BUNDLE_PASSWORD in tab.toPersisted().options)
        assertFalse(KeystoreTool.REPEAT_BUNDLE_PASSWORD in tab.toPersisted().options)
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val service = SessionService(connection, secretFields = SessionSecrets.lookup(registry))
            val stored = PersistedTab(tool.descriptor.id, "Keystore", options, TabContent.Stored(""), "UTF-8", LineEnding.LF)
            assertTrue(service.update { it.copy(tabs = listOf(stored), activeTabIndex = 0) })
            RecipeStore(service).save("Delete", listOf(PipelineStep(tool.descriptor.id, options)))
            assertFalse(KeystoreTool.CONFIRM_CHANGE in service.load().state.tabs.single().options)
            assertFalse(KeystoreTool.CONFIRM_CHANGE in RecipeStore(service).load("Delete")!!.steps.single().options)
            assertFalse(KeystoreTool.NEW_PASSWORD in service.load().state.tabs.single().options)
            assertFalse(KeystoreTool.REPEAT_PASSWORD in RecipeStore(service).load("Delete")!!.steps.single().options)
            assertFalse(KeystoreTool.CONFIRM_EXTRACT in service.load().state.tabs.single().options)
            assertFalse(KeystoreTool.EXTRACT_PASSWORD in service.load().state.tabs.single().options)
            assertFalse(KeystoreTool.REPEAT_EXTRACT_PASSWORD in RecipeStore(service).load("Delete")!!.steps.single().options)
            assertFalse(KeystoreTool.CONFIRM_BUNDLE in service.load().state.tabs.single().options)
            assertFalse(KeystoreTool.BUNDLE_INPUT_PASSWORD in service.load().state.tabs.single().options)
            assertFalse(KeystoreTool.BUNDLE_PASSWORD in RecipeStore(service).load("Delete")!!.steps.single().options)
            assertFalse(KeystoreTool.REPEAT_BUNDLE_PASSWORD in RecipeStore(service).load("Delete")!!.steps.single().options)
        }
    }

    @Test
    fun `history entries of sensitive input utilities hide the input`() {
        val result = UtilityResult(ByteArray(4), SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        val sensitive = RunInput("pw-$SECRET", null, null, mapOf(KEY to SECRET), Charsets.UTF_8)
        val hidden = OperationHistoryPanel.describe(HistoryEntry(1, Instant.EPOCH, sensitive, result, 3), sensitiveInput = true)
        assertFalse(hidden.contains(SECRET))
        assertTrue(hidden.contains(Messages.text("history.entry.hidden")))
        val plain = RunInput("plain input", null, null, mapOf(KEY to SECRET), Charsets.UTF_8)
        val shown = OperationHistoryPanel.describe(HistoryEntry(2, Instant.EPOCH, plain, result, 3))
        assertTrue(shown.contains("plain input"))
        assertFalse(shown.contains(SECRET))
    }

    @Test
    fun `failing crypto run logs and notices without the key`() {
        val operations = OperationRegistry.createDefault()
        ExecutionEngine(operations, 1).use { engine ->
            val symmetric = CryptoUtilityCatalog.utilities(operations, engine)
                .single { it.tool.category == OperationCategory.SYMMETRIC_CIPHER }
            val options = mapOf(
                CryptoOptionKeys.ALGORITHM to "AES/GCM",
                CryptoOptionKeys.KEY to CRYPTO_KEY,
                CryptoOptionKeys.KEY_ENCODING to "RAW",
                CryptoOptionKeys.DIRECTION to "REVERSE",
                CryptoOptionKeys.INPUT_ENCODING to "BASE64"
            )
            val tab = UtilityTab(1, symmetric, "Decrypt", "", options, "UTF-8", LineEnding.LF)
            val view = FailureView()
            val logLines = CopyOnWriteArrayList<String>()
            UtilityExecutor(workerCount = 1).use { executor ->
                val controller = TabRunController(tab, executor, OperationHistory(), view, { it() }, { logLines += it })
                val ciphertext = Base64.getEncoder().encodeToString(ByteArray(40))
                assertTrue(controller.run(RunInput(ciphertext, null, null, options, Charsets.UTF_8)))
                assertTrue(view.done.await(WAIT_SECONDS, TimeUnit.SECONDS))
            }
            val failure = view.failures.single()
            assertTrue(logLines.isNotEmpty())
            assertTrue(logLines.none { it.contains(CRYPTO_KEY) }, logLines.toString())
            assertFalse(failure.notice.message.contains(CRYPTO_KEY))
            assertFalse(failure.notice.remediation.contains(CRYPTO_KEY))
        }
    }

    private class FailureView : TabRunView {
        val failures = CopyOnWriteArrayList<OutcomeView.Failure>()
        val done = CountDownLatch(1)

        override fun runStarted() = Unit
        override fun runFinished() = Unit
        override fun showResult(result: UtilityResult) = Unit
        override fun showFailure(failure: OutcomeView.Failure) {
            failures += failure
        }
        override fun clearFailure() = Unit
        override fun restoreEntry(entry: HistoryEntry) = Unit
        override fun statusChanged(status: ApplicationStatus) {
            if (status != ApplicationStatus.WORKING) done.countDown()
        }
        override fun confirmLargeInput(inputBytes: Long, limitBytes: Long): Boolean = false
    }

    private fun onEdt(block: () -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            }
        }
        failure?.let { throw it }
    }

    private companion object {
        const val KEY = "key"
        const val MODE = "mode"
        const val SECRET = "S3CRET-MARKER-VALUE"
        const val CRYPTO_KEY = "SECRET-MARKER-0123456789abcdefgh"
        const val WAIT_SECONDS = 10L
    }
}
