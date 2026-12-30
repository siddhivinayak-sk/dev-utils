package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.app.VersionInfo
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.cryptoutils.persist.store.BootstrapResult
import com.sk.cryptoutils.persist.store.ConfigurationRepository
import com.sk.cryptoutils.persist.store.ConfigurationStoreFactory
import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.McpToolSelectorStore
import com.sk.cryptoutils.persist.store.NotesRepository
import com.sk.cryptoutils.persist.store.OpenOutcome
import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.cryptoutils.persist.store.UnavailableConfigurationStore
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.DbSecretVault
import com.sk.devutils.persist.CaIssuanceLedger
import com.sk.devutils.persist.DismissedNoticeStore
import com.sk.devutils.persist.FavoritesStore
import com.sk.devutils.persist.FilesystemMutationLedger
import com.sk.devutils.persist.PresetStore
import com.sk.devutils.persist.RecentFilesStore
import com.sk.devutils.persist.RecipeStore
import com.sk.devutils.persist.SessionPolicy
import com.sk.devutils.persist.SessionService
import com.sk.devutils.persist.SessionWriter
import com.sk.devutils.ui.settings.AppearanceService
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.shell.ShellServices
import com.sk.devutils.ui.shell.ShellWindow
import com.sk.devutils.ui.shell.TabManager
import com.sk.devutils.ui.shell.TabRestore
import com.sk.devutils.util.http.capture.InterceptionCa
import java.awt.GraphicsEnvironment
import java.lang.reflect.InvocationTargetException
import java.sql.Connection
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import kotlin.system.exitProcess
import org.duckdb.DuckDBConnection

class DevUtilsBootstrap(
    val location: DatabaseLocation = StorageDirectory.defaultLocation(),
    private val sessionPolicy: SessionPolicy = SessionPolicy(),
    private val storeFactory: ConfigurationStoreFactory = ConfigurationStoreFactory(),
    private val exit: (Int) -> Unit = { code -> exitProcess(code) }
) {

    fun start(): ShellWindow {
        requireDisplay()
        prepareStorage()
        StaleNativeLibraries.cleanUpInBackground()
        val context = assemble()
        try {
            return launch(context)
        } catch (failure: Throwable) {
            context.close()
            throw failure
        }
    }

    fun prepareStorage() {
        StorageDirectory.prepare(location.directory)
        AppLogger.init(location.directory)
        AppLogger.info("component=bootstrap stage=start version=${VersionInfo.applicationVersion}")
    }

    fun assemble(): DevUtilsContext =
        when (val opened = storeFactory.open(location)) {
            is OpenOutcome.Opened -> assembleWithStore(opened)
            is OpenOutcome.NativeLibraryUnavailable -> assembleWithoutStore(opened.cause)
            is OpenOutcome.LockConflict, is OpenOutcome.Corrupt, is OpenOutcome.Failed ->
                throw StartupFailure.database(opened, location)
        }

    private fun assembleWithStore(opened: OpenOutcome.Opened): DevUtilsContext {
        val database = opened.bootstrap
        val resources = ArrayList<AutoCloseable>()
        resources.add(opened.store)
        try {
            val sessionConnection = duplicate(database.connection).also(resources::add)
            val mcpConnection = duplicate(database.connection).also(resources::add)
            val presetConnection = duplicate(database.connection).also(resources::add)
            val notesConnection = duplicate(database.connection).also(resources::add)
            val interceptionConnection = duplicate(database.connection).also(resources::add)
            val caConnection = if (database.readOnly) null else duplicate(database.connection).also(resources::add)
            val filesystemMutationConnection = if (database.readOnly) null else duplicate(database.connection).also(resources::add)
            return assembleServices(
                StoreWiring(
                    database = database,
                    configurationStore = opened.store,
                    mcpStore = PersistentMcpControlStore(mcpConnection),
                    selectionStore = PersistentMcpSelectionStore(McpToolSelectorStore(mcpConnection)),
                    sessionConnection = sessionConnection,
                    mcpConnection = mcpConnection,
                    presetConnection = presetConnection,
                    notesConnection = notesConnection,
                    interceptionConnection = interceptionConnection,
                    caConnection = caConnection,
                    filesystemMutationConnection = filesystemMutationConnection,
                    failure = null
                ),
                resources
            )
        } catch (failure: Throwable) {
            resources.asReversed().forEach { resource -> runCatching { resource.close() } }
            throw failure
        }
    }

    private fun assembleWithoutStore(cause: Throwable): DevUtilsContext {
        AppLogger.error(
            "component=bootstrap stage=open-store outcome=native-library-unavailable " +
                "error=${cause.javaClass.name} chain=${StartupFailure.causeChain(cause)} " +
                "database=${location.databaseFile.toAbsolutePath()} fallback=in-memory-session",
            cause
        )
        val resources = ArrayList<AutoCloseable>()
        try {
            return assembleServices(
                StoreWiring(
                    database = null,
                    configurationStore = UnavailableConfigurationStore(cause),
                    mcpStore = InMemoryMcpControlStore(),
                    selectionStore = InMemoryMcpSelectionStore(),
                    sessionConnection = null,
                    mcpConnection = null,
                    presetConnection = null,
                    notesConnection = null,
                    interceptionConnection = null,
                    caConnection = null,
                    filesystemMutationConnection = null,
                    failure = cause
                ),
                resources
            )
        } catch (failure: Throwable) {
            resources.asReversed().forEach { resource -> runCatching { resource.close() } }
            throw failure
        }
    }

    private fun assembleServices(wiring: StoreWiring, resources: MutableList<AutoCloseable>): DevUtilsContext {
        val operations = OperationRegistry.createDefault()
        val engine = ExecutionEngine(operations).also(resources::add)
        val executor = UtilityExecutor().also(resources::add)
        val protection = wiring.presetConnection?.let { connection ->
            DbSecretProtectionService(connection, tables = SECRET_TABLES)
        }
        val notes = wiring.notesConnection?.let { connection ->
            protection?.let { NotesRepository(connection, it, readOnlyReason(wiring.database)).also(resources::add) }
        }
        val httpVault = wiring.interceptionConnection?.let { connection ->
            protection?.let { DbSecretVault(connection, it, readOnlyReason(wiring.database)) }
        }
        val interceptionCa = httpVault?.let(::interceptionCa)
        val caLedger = wiring.caConnection?.let { CaIssuanceLedger(it).also(resources::add) }
        val filesystemMutationLedger =
            wiring.filesystemMutationConnection?.let { FilesystemMutationLedger(it).also(resources::add) }
        val assembly = UtilityCatalogAssembly(operations, engine, notesRepository = { notes })
        if (wiring.database != null && readOnlyReason(wiring.database) == null) {
            assembly.httpSession.openWorkspace(location.directory.resolve("http-workspace.json"), httpVault)
        }
        assembly.useCaLedger(caLedger)
        assembly.useFilesystemMutationLedger(filesystemMutationLedger)
        val registry = assembly.assemble()
        val sessionService = SessionService(
            wiring.sessionConnection,
            sessionPolicy,
            secretFields = SessionSecrets.lookup(registry)
        )
        val sessionWriter = SessionWriter(sessionService).also(resources::add)
        val session = sessionService.load()
        val mcpWiring = McpUtilityWiring(registry, executor, assembly.httpSession)
        val controller = McpServerController.create(
            operations, engine, wiring.mcpStore, wiring.selectionStore, mcpWiring.factory, mcpWiring::unavailable
        )
        resources.add(controller)
        val presets = wiring.presetConnection?.let { connection ->
            val shared = checkNotNull(protection)
            val service = PresetService(
                PresetStore(connection, shared),
                replacementFor = registry::replacementFor,
                displayNameFor = { id -> registry.find(id)?.descriptor?.displayName }
            ).also(resources::add)
            service to MasterPasswordControl(shared, service)
        }
        val database = wiring.database
        AppLogger.info(
            "component=bootstrap stage=assemble schema=${database?.outcome ?: STORE_UNAVAILABLE} " +
                "readOnly=${database?.readOnly ?: false} session=${session.outcome} utilities=${registry.size}"
        )
        return DevUtilsContext(
            location = location,
            database = database,
            operations = operations,
            engine = engine,
            configurationStore = wiring.configurationStore,
            executor = executor,
            registry = registry,
            sessionService = sessionService,
            session = session,
            sessionWriter = sessionWriter,
            tabManager = TabManager(sessionService, writer = sessionWriter),
            appearanceService = AppearanceService(sessionService),
            favoritesStore = FavoritesStore(sessionService),
            recentFiles = RecentFilesStore(sessionService),
            recipeStore = RecipeStore(sessionService),
            dismissedNotices = DismissedNoticeStore(sessionService),
            pipelineEngine = PipelineEngine(registry, executor),
            mcpController = controller,
            sessionConnection = wiring.sessionConnection,
            mcpConnection = wiring.mcpConnection,
            configurationStoreFailure = wiring.failure,
            presetService = presets?.first,
            presetConnection = wiring.presetConnection,
            masterPassword = presets?.second,
            notesRepository = notes,
            httpSession = assembly.httpSession,
            interceptionCa = interceptionCa,
            interceptionConnection = wiring.interceptionConnection,
            caLedger = caLedger,
            filesystemMutationLedger = filesystemMutationLedger
        )
    }

    private class StoreWiring(
        val database: BootstrapResult?,
        val configurationStore: ConfigurationRepository,
        val mcpStore: McpControlStore,
        val selectionStore: McpSelectionStore,
        val sessionConnection: Connection?,
        val mcpConnection: Connection?,
        val presetConnection: Connection?,
        val notesConnection: Connection?,
        val interceptionConnection: Connection?,
        val caConnection: Connection?,
        val filesystemMutationConnection: Connection?,
        val failure: Throwable?
    )

    fun launch(context: DevUtilsContext): ShellWindow {
        requireDisplay()
        context.appearanceService.restore()
        val shutdown = ShutdownCoordinator(context, exit)
        val restore = if (SwingUtilities.isEventDispatchThread()) null else context.restoreTabs()
        val window = onEventThread { openShell(context, shutdown, restore ?: context.restoreTabs()) }
        shutdown.attach(window)
        context.mcpController.restore()
        return window
    }

    private fun openShell(context: DevUtilsContext, shutdown: ShutdownCoordinator, restore: TabRestore): ShellWindow {
        val shell = ShellWindow(services(context), shutdown::exitRequested)
        try {
            StartupSplash.close()
            shell.open()
        } catch (failure: Throwable) {
            shell.dispose()
            throw failure
        }
        context.startupErrorNotices().forEach(shell::showNotice)
        showNotices(shell, context.startupNotices(restore))
        return shell
    }

    private fun services(context: DevUtilsContext): ShellServices =
        ShellServices(
            registry = context.registry,
            sessionService = context.sessionService,
            tabManager = context.tabManager,
            executor = context.executor,
            appearanceService = context.appearanceService,
            favoritesStore = context.favoritesStore,
            recentFiles = context.recentFiles,
            recipeStore = context.recipeStore,
            pipelineEngine = context.pipelineEngine,
            dismissedNotices = context.dismissedNotices,
            mcpController = context.mcpController,
            presetService = context.presetService,
            masterPassword = context.masterPassword,
            logDirectory = context.location.directory.resolve(LOGS_DIRECTORY),
            notesRepository = context.notesRepository,
            httpSession = context.httpSession,
            interceptionCa = context.interceptionCa
        )

    private fun showNotices(owner: ShellWindow, notices: List<String>) {
        if (notices.isEmpty()) return
        SwingUtilities.invokeLater {
            if (!owner.isDisplayable) return@invokeLater
            val pane = JOptionPane(notices.joinToString(System.lineSeparator()), JOptionPane.INFORMATION_MESSAGE)
            val dialog = DialogSupport.create(pane, owner, Messages.text("startup.notice.title"))
            dialog.isModal = false
            pane.addPropertyChangeListener(JOptionPane.VALUE_PROPERTY) { event ->
                if (event.newValue !== JOptionPane.UNINITIALIZED_VALUE) dialog.dispose()
            }
            dialog.isVisible = true
        }
    }

    private fun requireDisplay() {
        if (GraphicsEnvironment.isHeadless()) throw StartupFailure.headless()
    }

    private fun interceptionCa(vault: DbSecretVault): InterceptionCa =
        InterceptionCa(location.directory.resolve(INTERCEPTION_CA_DIRECTORY), vault)

    private fun readOnlyReason(database: BootstrapResult?): String? =
        database?.takeIf { it.readOnly }?.let { "The database was written by a newer version (schema ${it.schemaVersion})" }

    private fun duplicate(connection: Connection): Connection =
        connection.unwrap(DuckDBConnection::class.java).duplicate()

    private fun <T> onEventThread(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        val result = AtomicReference<T>()
        try {
            SwingUtilities.invokeAndWait { result.set(block()) }
        } catch (failure: InvocationTargetException) {
            throw failure.targetException ?: failure
        }
        return result.get()
    }

    companion object {
        const val LOGS_DIRECTORY: String = "logs"
        private const val STORE_UNAVAILABLE = "UNAVAILABLE"
        private const val INTERCEPTION_CA_DIRECTORY = "interception-ca"
        private val PRESET_SECRETS = SecretTable("utility_preset_secret")
        private val SECRET_TABLES = listOf(SecretTable.CONFIGURATION, PRESET_SECRETS, SecretTable.NOTE, DbSecretVault.TABLE)
    }
}
