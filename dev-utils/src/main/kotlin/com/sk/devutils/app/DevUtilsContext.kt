package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.persist.store.BootstrapResult
import com.sk.cryptoutils.persist.store.ConfigurationRepository
import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.NotesRepository
import com.sk.devutils.persist.DismissedNoticeStore
import com.sk.devutils.persist.CaIssuanceLedger
import com.sk.devutils.persist.FavoritesStore
import com.sk.devutils.persist.FilesystemMutationLedger
import com.sk.devutils.persist.RecentFilesStore
import com.sk.devutils.persist.RecipeStore
import com.sk.devutils.persist.SessionRestore
import com.sk.devutils.persist.SessionService
import com.sk.devutils.persist.SessionWriter
import com.sk.devutils.ui.error.ErrorNotice
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.ui.settings.AppearanceService
import com.sk.devutils.ui.shell.PresetSecretSource
import com.sk.devutils.ui.shell.TabManager
import com.sk.devutils.ui.shell.TabRestore
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.capture.InterceptionCa
import java.sql.Connection
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

class DevUtilsContext internal constructor(
    val location: DatabaseLocation,
    val database: BootstrapResult?,
    val operations: OperationRegistry,
    val engine: ExecutionEngine,
    val configurationStore: ConfigurationRepository,
    val executor: UtilityExecutor,
    val registry: UtilityRegistry,
    val sessionService: SessionService,
    val session: SessionRestore,
    val sessionWriter: SessionWriter,
    val tabManager: TabManager,
    val appearanceService: AppearanceService,
    val favoritesStore: FavoritesStore,
    val recentFiles: RecentFilesStore,
    val recipeStore: RecipeStore,
    val dismissedNotices: DismissedNoticeStore,
    val pipelineEngine: PipelineEngine,
    val mcpController: McpServerController,
    private val sessionConnection: Connection?,
    private val mcpConnection: Connection?,
    val configurationStoreFailure: Throwable? = null,
    val presetService: PresetService? = null,
    private val presetConnection: Connection? = null,
    val masterPassword: MasterPasswordControl? = null,
    val notesRepository: NotesRepository? = null,
    val httpSession: HttpClientSession? = null,
    val interceptionCa: InterceptionCa? = null,
    private val interceptionConnection: Connection? = null,
    private val caLedger: CaIssuanceLedger? = null,
    private val filesystemMutationLedger: FilesystemMutationLedger? = null
) : AutoCloseable {

    private val closed = AtomicBoolean(false)

    val isClosed: Boolean get() = closed.get()

    val readOnly: Boolean get() = database?.readOnly ?: false

    val configurationStoreAvailable: Boolean get() = configurationStoreFailure == null

    fun startupErrorNotices(): List<ErrorNotice> {
        if (configurationStoreFailure == null) return emptyList()
        val logs = location.directory.resolve(DevUtilsBootstrap.LOGS_DIRECTORY).toAbsolutePath().toString()
        return listOf(RemediationCatalog.configurationStoreUnavailable(logs))
    }

    fun restoreTabs(): TabRestore {
        val service = presetService?.takeUnless { SwingUtilities.isEventDispatchThread() }
        val restore = tabManager.restore(registry, service?.let { PresetSecretSource(it::restoredSecrets) })
        AppLogger.info(StartupNotices.logLine(restore))
        return restore
    }

    fun startupNotices(restore: TabRestore): List<String> =
        StartupNotices.of(restore, if (readOnly) location.databaseFile else null)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        quietly("mcp") { mcpController.close() }
        quietly("appearance") { appearanceService.shutdown() }
        quietly("executor") { executor.close() }
        quietly("engine") { engine.close() }
        quietly("http-workspace") { httpSession?.flush() }
        quietly("session-writer") { sessionWriter.close() }
        quietly("notes") { notesRepository?.close() }
        quietly("presets") { presetService?.close() }
        quietly("preset-connection") { presetConnection?.close() }
        quietly("interception-connection") { interceptionConnection?.close() }
        quietly("ca-ledger") { caLedger?.close() }
        quietly("filesystem-mutation-ledger") { filesystemMutationLedger?.close() }
        quietly("mcp-connection") { mcpConnection?.close() }
        quietly("session-connection") { sessionConnection?.close() }
        quietly("configuration-store") { configurationStore.close() }
        AppLogger.info("component=bootstrap stage=close outcome=closed")
    }

    private fun quietly(stage: String, block: () -> Unit) {
        try {
            block()
        } catch (failure: Exception) {
            AppLogger.warn("component=bootstrap stage=close-$stage error=${failure.javaClass.name}")
        }
    }
}
