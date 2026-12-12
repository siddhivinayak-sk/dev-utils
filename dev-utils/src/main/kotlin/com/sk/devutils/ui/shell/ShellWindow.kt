package com.sk.devutils.ui.shell

import com.formdev.flatlaf.FlatClientProperties
import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.persist.store.NotesRepository
import com.sk.devutils.app.MasterPasswordControl
import com.sk.devutils.app.McpControlState
import com.sk.devutils.app.McpControlStatus
import com.sk.devutils.app.McpServerController
import com.sk.devutils.app.PipelineEngine
import com.sk.devutils.app.PresetService
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.DismissedNoticeStore
import com.sk.devutils.persist.FavoritesStore
import com.sk.devutils.persist.RecentFile
import com.sk.devutils.persist.RecentFilesStore
import com.sk.devutils.persist.RecentUtilitiesStore
import com.sk.devutils.persist.RecipeStore
import com.sk.devutils.persist.SessionService
import com.sk.devutils.persist.WindowBounds
import com.sk.devutils.ui.catalog.CommandPalette
import com.sk.devutils.ui.catalog.PaletteAction
import com.sk.devutils.ui.catalog.PaletteActionSource
import com.sk.devutils.ui.catalog.PalettePresets
import com.sk.devutils.ui.catalog.PaletteSearch
import com.sk.devutils.ui.catalog.UtilityCatalogPanel
import com.sk.devutils.ui.editor.RichEditor
import com.sk.devutils.ui.error.ErrorNotice
import com.sk.devutils.ui.error.ErrorNoticePanel
import com.sk.devutils.ui.help.HelpActions
import com.sk.devutils.ui.help.HelpCatalog
import com.sk.devutils.ui.help.HelpDialog
import com.sk.devutils.ui.help.HelpSupport
import com.sk.devutils.ui.pipeline.OutputForwarder
import com.sk.devutils.ui.pipeline.PipelineDialog
import com.sk.devutils.ui.pipeline.SendOutputMenu
import com.sk.devutils.persist.Preset
import com.sk.devutils.ui.preset.ManagePresetsController
import com.sk.devutils.ui.preset.ManagePresetsDialog
import com.sk.devutils.ui.preset.PresetListCache
import com.sk.devutils.ui.preset.PresetPrompts
import com.sk.devutils.ui.preset.PresetSecurity
import com.sk.devutils.ui.preset.PresetSupport
import com.sk.devutils.ui.preset.PresetTransfer
import com.sk.devutils.ui.preset.SwingPresetPrompts
import com.sk.devutils.ui.preset.SwingPresetTransfer
import com.sk.devutils.ui.preset.SwingUnlockPrompts
import com.sk.devutils.ui.preset.UnlockPrompt
import com.sk.devutils.ui.preset.UnlockPrompts
import com.sk.devutils.ui.settings.AboutDialog
import com.sk.devutils.ui.settings.AppearanceService
import com.sk.devutils.ui.settings.DeviceInfoDialog
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.McpStatusText
import com.sk.devutils.ui.settings.SettingsArea
import com.sk.devutils.ui.settings.ShortcutActions
import com.sk.devutils.ui.settings.ShortcutTableModel
import com.sk.devutils.ui.tab.UtilityTabFactory
import com.sk.devutils.ui.tab.UtilityTabSettings
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.capture.InterceptionCa
import com.sk.devutils.util.spi.Utility
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Desktop
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.HeadlessException
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.ActionEvent
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.beans.PropertyChangeListener
import java.nio.file.InvalidPathException
import java.nio.file.Path
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JOptionPane
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTable
import javax.swing.JToggleButton
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.WindowConstants
import javax.swing.event.MenuEvent
import javax.swing.event.MenuListener
import javax.swing.text.JTextComponent

data class ShellServices(
    val registry: UtilityRegistry,
    val sessionService: SessionService,
    val tabManager: TabManager,
    val executor: UtilityExecutor,
    val appearanceService: AppearanceService,
    val favoritesStore: FavoritesStore,
    val recentFiles: RecentFilesStore,
    val recipeStore: RecipeStore?,
    val pipelineEngine: PipelineEngine,
    val shortcutScheme: KeyboardShortcutScheme = KeyboardShortcutScheme(),
    val tabSettings: UtilityTabSettings = UtilityTabSettings(),
    val dismissedNotices: DismissedNoticeStore = DismissedNoticeStore(sessionService),
    val mcpController: McpServerController? = null,
    val presetService: PresetService? = null,
    val presetPrompts: PresetPrompts = SwingPresetPrompts(),
    val presetTransfer: PresetTransfer? = null,
    val masterPassword: MasterPasswordControl? = null,
    val unlockPrompts: UnlockPrompts = SwingUnlockPrompts(),
    val logDirectory: Path? = null,
    val recentUtilities: RecentUtilitiesStore =
        RecentUtilitiesStore(sessionService, resolve = { id -> registry.replacementFor(id) ?: id }),
    val notesRepository: NotesRepository? = null,
    val httpSession: HttpClientSession? = null,
    val interceptionCa: InterceptionCa? = null
)

class ShellWindow(
    private val services: ShellServices,
    private val onExit: () -> Unit
) : JFrame(Messages.text("shell.title")) {

    private val registry = services.registry
    private val updates = ReleaseUpdateController(this, services.sessionService)
    private val tabManager = services.tabManager
    private val scheme = services.shortcutScheme
    private val releasedKeys = RELEASED_ACTIONS.mapNotNull(scheme::keyStroke)

    val statusBar = StatusBar()

    val noticePanel = ErrorNoticePanel()

    val unlockPrompt: UnlockPrompt? = services.masterPassword?.let { UnlockPrompt(it, services.unlockPrompts) }

    private val presetSecurity = unlockPrompt?.let { prompt ->
        PresetSecurity(prompt) { owner -> openSettings(owner, openSecurityTab = true) }
    }

    private val helpSupport = HelpSupport(
        HelpCatalog(registry),
        HelpActions(openUtility = ::openUtilityById, loadExample = ::loadExampleIn)
    )

    private val forwarder = OutputForwarder(tabManager)

    private val tabFactory = UtilityTabFactory(
        executor = services.executor,
        statusBar = statusBar,
        recentFiles = services.recentFiles,
        appearanceService = services.appearanceService,
        settings = services.tabSettings,
        dismissedNotices = services.dismissedNotices,
        shortcuts = services.shortcutScheme,
        presets = services.presetService?.let { service ->
            PresetSupport(service, ::retitleTab, services.presetPrompts, presetSecurity)
        },
        help = helpSupport,
        panels = ShellPanels(
            registry,
            forwarder,
            services.sessionService,
            services.notesRepository,
            services.httpSession,
            services.interceptionCa
        )
    )

    val catalogPanel = UtilityCatalogPanel(registry, services.favoritesStore, ::openUtility)

    val welcomePanel = WelcomePanel(
        WelcomeContent(
            registry,
            scheme,
            favoriteIds = { catalogPanel.favoriteIds() },
            recentUtilityIds = { attempt("recent-utilities") { services.recentUtilities.entries() }.orEmpty() },
            presetSummaries = { presetCache?.summaries.orEmpty() },
            utilityIdFor = { id -> services.presetService?.utilityIdFor(id) ?: id }
        ),
        onOpenUtility = { utility -> openUtility(utility) },
        onOpenPreset = { preset -> openPreset(preset) },
        onShowShortcuts = { showShortcuts() }
    )

    val tabBar = TabBar(tabManager, tabFactory::create, ::renameTab, ::closeTab, releasedKeys, welcomePanel)

    private val splitPane = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, catalogPanel, tabBar)
    private val catalogToggle = JToggleButton()
    private val shellActions = LinkedHashMap<String, ShellAction>()
    private val recentMenu = JMenu(MenuBarBuilder.labelFor(ShellActionIds.OPEN_RECENT, scheme))
    private val sendOutputMenu = SendOutputMenu.menu(registry, forwarder) {
        tabBar.activeView()?.let(SendOutputMenu::outputOf)
    }
    private val presetLauncher = services.presetService?.let { PresetLauncher(registry, tabManager, it, tabBar::viewFor) }
    private val presetCache = services.presetService?.let(::PresetListCache)
    val presetTransfer: PresetTransfer? = services.presetTransfer ?: services.presetService?.let { service ->
        SwingPresetTransfer(
            service = service,
            utilityName = { id -> registry.find(service.utilityIdFor(id))?.descriptor?.displayName ?: id },
            descriptorFor = { id -> registry.find(id)?.descriptor },
            recipeStore = services.recipeStore,
            unlock = unlockPrompt
        )
    }
    private val presetTabSync = PresetTabSync(tabManager, ::retitleTab)
    private val palette = CommandPalette(
        this,
        PaletteSearch(
            registry,
            PaletteActionSource { paletteActions() },
            PalettePresets({ presetCache?.summaries.orEmpty() }) { id -> services.presetService?.utilityIdFor(id) ?: id },
            catalogPanel::favoriteIds
        ),
        ::openUtility,
        onOpenPreset = { entry -> openPreset(entry.summary.preset) },
        onOpenHelp = ::openHelpFor
    )
    private val viewActionListener = PropertyChangeListener { refreshActions() }
    private var observedView: UtilityTabView? = null
    private var lastNormalBounds: WindowBounds? = null
    private var catalogDivider = CATALOG_WIDTH
    private var exiting = false
    private var mcpSubscription: AutoCloseable? = null
    private var presetSubscription: AutoCloseable? = null

    init {
        defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        minimumSize = Dimension(MIN_FRAME_WIDTH, MIN_FRAME_HEIGHT)
        AppIcons.install(this)
        buildActions()
        installCatalogToggle()
        configureRecentMenu()
        jMenuBar = MenuBarBuilder(
            shellActions,
            mapOf(ShellActionIds.OPEN_RECENT to recentMenu, ShellActionIds.SEND_OUTPUT to sendOutputMenu),
            scheme.platform,
            onMenuSelected = ::refreshActions
        ).build()
        bindUnlistedShortcuts()
        splitPane.resizeWeight = 0.0
        splitPane.isContinuousLayout = true
        splitPane.dividerLocation = CATALOG_WIDTH
        contentPane.layout = BorderLayout()
        contentPane.add(noticePanel, BorderLayout.NORTH)
        contentPane.add(splitPane, BorderLayout.CENTER)
        contentPane.add(statusBar, BorderLayout.SOUTH)
        ShortcutGuard.release(catalogPanel, releasedKeys)
        tabManager.addListener(ShellTabListener())
        tabBar.addActiveViewListener(::activeViewChanged)
        addWindowListener(object : WindowAdapter() {
            override fun windowClosing(event: WindowEvent?) = requestExit()
        })
        addComponentListener(object : ComponentAdapter() {
            override fun componentMoved(event: ComponentEvent?) = rememberNormalBounds()

            override fun componentResized(event: ComponentEvent?) = rememberNormalBounds()
        })
        installDesktopHandlers()
        activeViewChanged(tabBar.activeView())
        mcpSubscription = services.mcpController?.addStatusListener { onEventThread { refreshActions() } }
        presetSubscription = services.presetService?.addChangeListener { change ->
            presetTabSync.apply(change)
            onEventThread { refreshWelcome() }
        }
        catalogPanel.addFavoritesListener { onEventThread { welcomePanel.refresh() } }
        refreshWelcome()
    }

    val actions: Map<String, Action> get() = shellActions

    val catalogVisible: Boolean get() = catalogPanel.isVisible

    fun open() {
        restoreWindowState()
        isVisible = true
        focusActiveInput()
        updates.check(manual = false)
    }

    fun showNotice(notice: ErrorNotice) = noticePanel.showNotice(notice)

    fun openUtility(utility: Utility): UtilityTab {
        val tab = tabManager.open(utility)
        focusActiveInput()
        return tab
    }

    fun openUtilityById(utilityId: String): UtilityTab? {
        val utility = registry.find(helpSupport.catalog.pageIdFor(utilityId)) ?: registry.find(utilityId) ?: return null
        return openUtility(utility)
    }

    fun loadExampleIn(utilityId: String, exampleId: String): Boolean {
        val tab = openUtilityById(utilityId) ?: return false
        return tabBar.viewFor(tab)?.loadExample(exampleId) == true
    }

    fun openHelpFor(utility: Utility): UtilityTab {
        val tab = openUtility(utility)
        tabBar.viewFor(tab)?.showHelp()
        return tab
    }

    fun openLogFolder(): Boolean {
        val directory = services.logDirectory
        val opened = directory != null && LogFolder.open(directory)
        if (!opened) {
            DialogSupport.message(
                this,
                Messages.text("help.logFolder.unavailable"),
                Messages.text("help.logFolder.title"),
                JOptionPane.INFORMATION_MESSAGE
            )
        }
        return opened
    }

    fun openPreset(preset: Preset): PresetLaunch? {
        val launch = presetLauncher?.open(preset)
        if (launch == null) {
            DialogSupport.message(
                this,
                Messages.text("preset.open.unavailable", preset.key),
                Messages.text("preset.manage.title"),
                JOptionPane.INFORMATION_MESSAGE
            )
            return null
        }
        focusActiveInput()
        return launch
    }

    fun managePresets() {
        val service = services.presetService ?: return
        val launcher = presetLauncher ?: return
        val controller = ManagePresetsController(
            service = service,
            utilityName = { id -> registry.find(service.utilityIdFor(id))?.descriptor?.displayName ?: id },
            opener = { preset -> launcher.open(preset)?.also { focusActiveInput() } != null },
            transfer = presetTransfer
        )
        ManagePresetsDialog.show(this, controller)
    }

    fun newTab() {
        val active = tabManager.activeTab()?.utility
        val utility = ShellActionRules.newTabUtility(active, registry, services.sessionService.policy) ?: return
        openUtility(utility)
    }

    fun closeTab(tab: UtilityTab) {
        if (tabManager.indexOf(tab) < 0) return
        tabManager.close(tab)
    }

    fun duplicateTab(tab: UtilityTab): UtilityTab? {
        if (tabManager.indexOf(tab) < 0) return null
        val copy = tabManager.duplicate(tab)
        focusActiveInput()
        return copy
    }

    fun reopenClosedTab(): UtilityTab? {
        val tab = tabManager.reopenLast() ?: return null
        focusActiveInput()
        return tab
    }

    fun renameTab(tab: UtilityTab) {
        if (tabManager.indexOf(tab) < 0) return
        val title = Messages.text("shell.rename.title")
        val entered = DialogSupport.input(this, Messages.text("shell.rename.prompt"), title, tab.title) ?: return
        val name = TabManager.normalizeTitle(entered)
        if (name == null) {
            DialogSupport.message(this, Messages.text("shell.rename.invalid"), title, JOptionPane.WARNING_MESSAGE)
            return
        }
        if (tabManager.indexOf(tab) >= 0) tabManager.rename(tab, name)
    }

    private fun retitleTab(tab: UtilityTab, title: String) {
        val name = TabManager.normalizeTitle(title) ?: return
        if (tabManager.indexOf(tab) >= 0) tabManager.retitle(tab, name)
    }

    fun toggleCatalog() = setCatalogVisible(!catalogPanel.isVisible)

    fun setCatalogVisible(visible: Boolean) {
        if (visible == catalogPanel.isVisible) return
        if (!visible) catalogDivider = splitPane.dividerLocation
        catalogPanel.isVisible = visible
        splitPane.dividerSize = if (visible) dividerSize() else 0
        if (visible) splitPane.dividerLocation = catalogDivider
        splitPane.revalidate()
        shellActions[ShellActionIds.TOGGLE_CATALOG]?.selected = visible
        updateCatalogToggle(visible)
    }

    private fun installCatalogToggle() {
        val action = shellActions[ShellActionIds.TOGGLE_CATALOG] ?: return
        catalogToggle.action = action
        catalogToggle.hideActionText = true
        catalogToggle.icon = ActionIcons.icon(ActionIcons.SIDEBAR, ActionIcons.INLINE_SIZE)
        catalogToggle.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON)
        catalogToggle.isFocusable = false
        catalogToggle.accessibleContext.accessibleName = Messages.text("shell.catalog.toggle.accessible")
        updateCatalogToggle(catalogPanel.isVisible)
        statusBar.addLeadingControl(catalogToggle)
    }

    private fun updateCatalogToggle(visible: Boolean) {
        catalogToggle.isSelected = visible
        catalogToggle.toolTipText = Messages.text(if (visible) "shell.catalog.hide.tooltip" else "shell.catalog.show.tooltip")
    }

    fun restoreWindowState(state: WindowState = loadWindowState()) {
        val placed = WindowPlacement.place(state.bounds, screenAreas())
        if (placed == null) {
            pack()
            setLocationRelativeTo(null)
        } else {
            bounds = Rectangle(placed.x, placed.y, placed.width, placed.height)
        }
        lastNormalBounds = placed ?: currentBounds()
        if (state.maximized) extendedState = extendedState or Frame.MAXIMIZED_BOTH
    }

    fun currentWindowState(): WindowState {
        val maximized = (extendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH
        val bounds = if (maximized) lastNormalBounds else currentBounds()
        return WindowState(bounds, maximized)
    }

    fun saveWindowState(): Boolean {
        val window = currentWindowState()
        return attempt("persist-window") {
            services.sessionService.update { WindowPlacement.applyTo(it, window) }
        } ?: false
    }

    fun persistSession(): Boolean {
        syncTabInputs()
        val tabsSaved = attempt("persist-tabs") { tabManager.persist() } ?: false
        val windowSaved = saveWindowState()
        return tabsSaved && windowSaved
    }

    fun requestExit() {
        if (exiting) return
        exiting = true
        persistSession()
        attempt("palette-dispose") { palette.dispose() }
        attempt("preset-listeners") {
            presetSubscription?.close()
            presetSubscription = null
            presetCache?.close()
            unlockPrompt?.close()
        }
        attempt("tab-views-close") { tabBar.close() }
        attempt("appearance-shutdown") { services.appearanceService.shutdown() }
        attempt("mcp-shutdown") { shutDownMcp() }
        attempt("session-flush") { tabManager.flushPendingWrites() }
        dispose()
        onExit()
    }

    fun refreshActions() {
        shellActions.values.forEach { it.refresh() }
        shellActions[ShellActionIds.AUTO_RUN]?.selected = tabBar.activeView()?.autoRun == true
        val context = context()
        recentMenu.isEnabled = ShellActionRules.isEnabled(ShellActionIds.OPEN_RECENT, context)
        sendOutputMenu.isEnabled = ShellActionRules.isEnabled(ShellActionIds.SEND_OUTPUT, context)
    }

    private fun context(): ShellContext {
        val view = tabBar.activeView()
        return ShellContext(
            utilityCount = registry.size,
            tabCount = tabManager.size,
            hasActiveView = view != null,
            runEnabled = view?.runAction?.isEnabled == true,
            loadEnabled = view?.loadAction?.isEnabled == true,
            saveEnabled = view?.saveAction?.isEnabled == true,
            acceptsInput = view?.acceptsInput == true,
            mcpState = services.mcpController?.status?.state,
            tabIndex = tabManager.activeIndex,
            closedCount = tabManager.closedCount,
            presetsAvailable = view?.presetBar != null,
            presetApplied = view?.presetBar?.revertAction?.isEnabled == true,
            presetStoreAvailable = services.presetService != null
        )
    }

    private fun buildActions() {
        define(ShortcutActions.NEW_TAB) { newTab() }
        define(ShortcutActions.LOAD_FILE) { tabBar.activeView()?.loadAction?.let(::fire) }
        define(ShortcutActions.SAVE_FILE) { tabBar.activeView()?.saveAction?.let(::fire) }
        define(ShortcutActions.SAVE_INPUT) { tabBar.activeView()?.saveInputAction?.let(::fire) }
        define(ShortcutActions.RENAME_TAB) { tabManager.activeTab()?.let(::renameTab) }
        define(ShortcutActions.CLOSE_TAB) { tabManager.activeTab()?.let(::closeTab) }
        define(ShellActionIds.DUPLICATE_TAB) { tabManager.activeTab()?.let(::duplicateTab) }
        define(ShellActionIds.CLOSE_OTHER_TABS) { tabManager.activeTab()?.let(tabManager::closeOthers) }
        define(ShellActionIds.CLOSE_TABS_RIGHT) { tabManager.activeTab()?.let(tabManager::closeToTheRight) }
        define(ShellActionIds.CLOSE_ALL_TABS) { tabManager.closeAll() }
        define(ShortcutActions.REOPEN_TAB) { reopenClosedTab() }
        define(ShellActionIds.EXIT) { requestExit() }
        define(ShortcutActions.UNDO) { focusedEditor()?.undo() }
        define(ShortcutActions.REDO) { focusedEditor()?.redo() }
        define(ShortcutActions.CUT) { focusedText()?.cut() }
        define(ShortcutActions.COPY) { focusedText()?.copy() }
        define(ShortcutActions.PASTE) { paste() }
        define(ShortcutActions.SELECT_ALL) { focusedText()?.selectAll() }
        define(ShortcutActions.COPY_OUTPUT) { tabBar.activeView()?.copyOutputAction?.let(::fire) }
        define(ShellActionIds.CLEAR_INPUT) { tabBar.activeView()?.clearInputAction?.let(::fire) }
        define(ShortcutActions.USE_OUTPUT) { tabBar.activeView()?.useOutputAction?.let(::fire) }
        define(ShortcutActions.FIND) { focusedEditor()?.findAction?.let(::fire) }
        define(ShortcutActions.REPLACE) { focusedEditor()?.replaceAction?.let(::fire) }
        define(ShortcutActions.GO_TO_LINE) { focusedEditor()?.goToLineAction?.let(::fire) }
        define(ShortcutActions.WORD_WRAP) { focusedEditor()?.wordWrapAction?.let(::fire) }
        define(ShortcutActions.NEXT_TAB) { tabManager.next() }
        define(ShortcutActions.PREVIOUS_TAB) { tabManager.previous() }
        define(ShellActionIds.TAB_LIST) { tabBar.showOverflowList() }
        define(ShortcutActions.COMMAND_PALETTE) { palette.open() }
        define(ShellActionIds.TOGGLE_CATALOG) { toggleCatalog() }.selected = true
        define(ShortcutActions.RUN) { tabBar.activeView()?.run() }
        define(ShellActionIds.AUTO_RUN) { tabBar.activeView()?.let { it.setAutoRun(!it.autoRun) } }
        define(ShellActionIds.PIPELINE) { openPipeline() }
        if (services.presetService != null) {
            define(ShortcutActions.SAVE_PRESET) { tabBar.activeView()?.presetBar?.save() }
            define(ShellActionIds.SAVE_PRESET_AS) { tabBar.activeView()?.presetBar?.saveAs() }
            define(ShortcutActions.LOAD_PRESET) { tabBar.activeView()?.presetBar?.focusSelector() }
            define(ShellActionIds.REVERT_PRESET) { tabBar.activeView()?.presetBar?.revert() }
            define(ShellActionIds.MANAGE_PRESETS) { managePresets() }
            define(ShellActionIds.IMPORT_PRESETS) { presetTransfer?.importPresets(this) }
            define(ShellActionIds.EXPORT_PRESETS) { presetTransfer?.exportPresets(this, emptyList()) }
        }
        define(ShortcutActions.SETTINGS) { openSettings() }
        define(ShortcutActions.HELP_UTILITY) { tabBar.activeView()?.toggleHelp() }
        define(ShellActionIds.GETTING_STARTED) { HelpDialog.show(this, helpSupport) }
        define(ShellActionIds.SHORTCUTS) { showShortcuts() }
        define(ShellActionIds.OPEN_LOG_FOLDER) { openLogFolder() }
        define(ShellActionIds.CHECK_UPDATES) { updates.check(manual = true) }
        define(ShellActionIds.ABOUT_DEVICE) { DeviceInfoDialog.show(this) }
        define(ShellActionIds.ABOUT) { AboutDialog.show(this) }
        if (services.mcpController != null) {
            define(ShellActionIds.MCP_START) { startMcp() }
            define(ShellActionIds.MCP_STOP) { services.mcpController.stop() }
            define(ShellActionIds.MCP_STATUS) { openSettings(this, openMcpTab = true) }
        }
    }

    private fun bindUnlistedShortcuts() {
        val listed = MenuLayout.actionIds(MenuLayout.standard()).toSet()
        val inputs = rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
        shellActions.values.filter { it.actionId !in listed }.forEach { action ->
            val stroke = action.shortcut ?: return@forEach
            inputs.put(stroke, action.actionId)
            rootPane.actionMap.put(action.actionId, action)
        }
    }

    private fun startMcp() {
        val controller = services.mcpController ?: return
        controller.start().thenAccept { status ->
            if (status.state == McpControlState.FAILED) onEventThread { showMcpFailure(status) }
        }
    }

    private fun showMcpFailure(status: McpControlStatus) {
        if (exiting || !isDisplayable) return
        DialogSupport.message(
            this,
            Messages.text("mcp.dialog.failed", status.reason ?: McpStatusText.state(status)),
            Messages.text("mcp.dialog.title"),
            JOptionPane.WARNING_MESSAGE
        )
    }

    private fun shutDownMcp() {
        mcpSubscription?.close()
        mcpSubscription = null
        services.mcpController?.close()
    }

    private fun define(actionId: String, perform: () -> Unit): ShellAction {
        val action = ShellAction(
            actionId,
            MenuBarBuilder.labelFor(actionId, scheme),
            scheme.keyStroke(actionId),
            { ShellActionRules.isEnabled(actionId, context()) },
            perform
        )
        shellActions[actionId] = action
        return action
    }

    private fun fire(action: Action) {
        if (action.isEnabled) action.actionPerformed(ActionEvent(this, ActionEvent.ACTION_PERFORMED, null))
    }

    private fun paletteActions(): List<PaletteAction> =
        shellActions.values
            .filter { it.actionId !in PALETTE_EXCLUDED }
            .onEach { it.refresh() }
            .filter { it.isEnabled }
            .map { action ->
                val name = (action.getValue(Action.NAME) as? String).orEmpty().removeSuffix(ELLIPSIS).trim()
                PaletteAction(action.actionId, name.ifEmpty { action.actionId }, scheme.keyText(action.actionId)) {
                    action.actionPerformed(ActionEvent(this, ActionEvent.ACTION_PERFORMED, action.actionId))
                }
            }

    private fun focusedEditor(): RichEditor? {
        val view = tabBar.activeView() ?: return null
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
        val editor = owner?.let { SwingUtilities.getAncestorOfClass(RichEditor::class.java, it) as? RichEditor }
        if (editor != null && SwingUtilities.isDescendingFrom(editor, view)) return editor
        return view.inputEditor
    }

    private fun focusedText(): JTextComponent? {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner as? JTextComponent
        if (owner != null && SwingUtilities.getWindowAncestor(owner) === this) return owner
        return focusedEditor()?.textArea
    }

    private fun paste() {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner as? JTextComponent
        if (owner != null && SwingUtilities.getWindowAncestor(owner) === this) {
            owner.paste()
            return
        }
        val image = tabBar.activeView()?.imageInput
        if (image != null) image.paste() else focusedText()?.paste()
    }

    private fun refreshWelcome() {
        welcomePanel.refresh()
        presetCache?.refresh()?.thenAccept { onEventThread { welcomePanel.refresh() } }
    }

    private fun focusActiveInput() {
        SwingUtilities.invokeLater {
            if (tabManager.size == 0) {
                welcomePanel.focusSearch()
                return@invokeLater
            }
            val view = tabBar.activeView()
            view?.imageInput?.requestFocusInWindow() ?: view?.inputEditor?.textArea?.requestFocusInWindow()
        }
    }

    private fun openPipeline() {
        val view = tabBar.activeView() ?: return
        PipelineDialog.forTab(this, view, registry, services.pipelineEngine, services.recipeStore).isVisible = true
    }

    private fun openSettings(owner: Component = this, openMcpTab: Boolean = false, openSecurityTab: Boolean = false) {
        SettingsArea.showDialog(
            owner,
            services.appearanceService,
            scheme,
            services.mcpController,
            openMcpTab,
            services.masterPassword,
            openSecurityTab,
            { HelpDialog.show(this, helpSupport, HelpCatalog.MCP_TOOL_SELECTOR_ID) }
        )
    }

    private fun showShortcuts() {
        val table = JTable(ShortcutTableModel(scheme.rows()))
        table.autoCreateRowSorter = true
        table.fillsViewportHeight = true
        val scroll = JScrollPane(table)
        scroll.preferredSize = Dimension(SHORTCUTS_WIDTH, SHORTCUTS_HEIGHT)
        DialogSupport.message(this, scroll, Messages.text("shell.shortcuts.title"), JOptionPane.PLAIN_MESSAGE)
    }

    private fun configureRecentMenu() {
        recentMenu.addMenuListener(object : MenuListener {
            override fun menuSelected(event: MenuEvent?) = rebuildRecentMenu()

            override fun menuDeselected(event: MenuEvent?) = Unit

            override fun menuCanceled(event: MenuEvent?) = Unit
        })
    }

    private fun rebuildRecentMenu() {
        recentMenu.removeAll()
        val entries = attempt("recent-files") { services.recentFiles.entries() }.orEmpty()
        if (entries.isEmpty()) {
            recentMenu.add(JMenuItem(Messages.text("menu.item.file.recent.empty")).apply { isEnabled = false })
            return
        }
        entries.forEach { entry -> recentMenu.add(recentItem(entry)) }
        recentMenu.addSeparator()
        recentMenu.add(JMenuItem(Messages.text("menu.item.file.recent.clear")).apply {
            addActionListener { attempt("recent-files-clear") { services.recentFiles.clear() } }
        })
    }

    private fun recentItem(entry: RecentFile): JMenuItem {
        val path = try {
            Path.of(entry.path)
        } catch (failure: InvalidPathException) {
            null
        }
        val item = JMenuItem(path?.fileName?.toString() ?: entry.path)
        item.toolTipText = entry.path
        item.isEnabled = path != null
        item.addActionListener { if (path != null) openRecent(path, entry.charset) }
        return item
    }

    private fun openRecent(path: Path, charset: String) {
        val view = tabBar.activeView() ?: return
        if (!view.loadAction.isEnabled) return
        view.loadFromPath(path, OutputForwarder.charsetOrUtf8(charset))
    }

    private fun activeViewChanged(view: UtilityTabView?) {
        if (observedView !== view) {
            observedView?.let { previous -> viewActions(previous).forEach { it.removePropertyChangeListener(viewActionListener) } }
            view?.let { next -> viewActions(next).forEach { it.addPropertyChangeListener(viewActionListener) } }
            observedView = view
        }
        if (view == null) {
            statusBar.clearActiveTab()
            statusBar.clearEditorContext()
        } else {
            view.publishSummary()
        }
        updateTitle()
        refreshActions()
    }

    private fun viewActions(view: UtilityTabView): List<Action> =
        listOfNotNull(view.runAction, view.loadAction, view.saveAction, view.autoRunAction, view.presetBar?.revertAction)

    private fun updateTitle() {
        val tab = tabManager.activeTab()
        title = if (tab == null) Messages.text("shell.title") else Messages.text("shell.title.tab", tab.title)
    }

    private fun syncTabInputs() {
        tabBar.createdViews().forEach { view ->
            attempt("sync-input") {
                view.tab.inputText = view.inputEditor.text
                view.secondaryEditor?.let { view.tab.secondaryText = it.text }
            }
        }
    }

    private fun loadWindowState(): WindowState =
        attempt("load-window") { WindowPlacement.stateOf(services.sessionService.load().state) } ?: WindowState(null, false)

    private fun rememberNormalBounds() {
        if (isShowing && (extendedState and Frame.MAXIMIZED_BOTH) == 0) lastNormalBounds = currentBounds()
    }

    private fun currentBounds(): WindowBounds = WindowBounds(x, y, width, height)

    private fun dividerSize(): Int = UIManager.getInt("SplitPane.dividerSize").takeIf { it > 0 } ?: DEFAULT_DIVIDER

    private fun screenAreas(): List<WindowBounds> =
        try {
            val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val primary = environment.defaultScreenDevice
            val devices = listOf(primary) + environment.screenDevices.filter { it !== primary }
            devices.map { device ->
                val configuration = device.defaultConfiguration
                val area = configuration.bounds
                val insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration)
                WindowBounds(
                    area.x + insets.left,
                    area.y + insets.top,
                    area.width - insets.left - insets.right,
                    area.height - insets.top - insets.bottom
                )
            }
        } catch (headless: HeadlessException) {
            emptyList()
        }

    private fun installDesktopHandlers() {
        val desktop = try {
            if (!Desktop.isDesktopSupported()) return
            Desktop.getDesktop()
        } catch (failure: UnsupportedOperationException) {
            return
        } catch (failure: HeadlessException) {
            return
        }
        attempt("desktop-about") {
            if (desktop.isSupported(Desktop.Action.APP_ABOUT)) desktop.setAboutHandler { AboutDialog.show(this) }
        }
        attempt("desktop-preferences") {
            if (desktop.isSupported(Desktop.Action.APP_PREFERENCES)) desktop.setPreferencesHandler { openSettings() }
        }
        attempt("desktop-quit") {
            if (desktop.isSupported(Desktop.Action.APP_QUIT_HANDLER)) {
                desktop.setQuitHandler { _, response ->
                    onEventThread {
                        requestExit()
                        response.performQuit()
                    }
                }
            }
        }
    }

    private fun onEventThread(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
    }

    private fun <T> attempt(stage: String, block: () -> T): T? =
        try {
            block()
        } catch (failure: RuntimeException) {
            AppLogger.warn("component=shell error=${failure.javaClass.name} stage=$stage")
            null
        }

    private inner class ShellTabListener : TabManagerListener {
        override fun tabOpened(tab: UtilityTab, index: Int) {
            attempt("recent-utility-record") { services.recentUtilities.record(tab.utilityId) }
            refreshActions()
        }

        override fun tabClosed(tab: UtilityTab, index: Int) {
            refreshActions()
            if (tabManager.size == 0) {
                refreshWelcome()
                focusActiveInput()
            }
        }

        override fun tabRenamed(tab: UtilityTab) {
            if (tab === tabManager.activeTab()) {
                tabBar.activeView()?.publishSummary()
                updateTitle()
            }
        }

        override fun tabMoved(tab: UtilityTab, fromIndex: Int, toIndex: Int) = refreshActions()

        override fun tabsReplaced(tabs: List<UtilityTab>, activeIndex: Int) {
            refreshActions()
            if (tabs.isEmpty()) refreshWelcome()
        }
    }

    private companion object {
        const val CATALOG_WIDTH = 260
        const val MIN_FRAME_WIDTH = 480
        const val MIN_FRAME_HEIGHT = 360
        const val SHORTCUTS_WIDTH = 560
        const val SHORTCUTS_HEIGHT = 380
        const val DEFAULT_DIVIDER = 6
        const val ELLIPSIS = "..."

        val RELEASED_ACTIONS: List<String> = listOf(
            ShortcutActions.NEW_TAB,
            ShortcutActions.CLOSE_TAB,
            ShortcutActions.REOPEN_TAB,
            ShortcutActions.NEXT_TAB,
            ShortcutActions.PREVIOUS_TAB,
            ShortcutActions.COMMAND_PALETTE,
            ShortcutActions.SETTINGS,
            ShortcutActions.LOAD_FILE,
            ShortcutActions.SAVE_FILE,
            ShortcutActions.SAVE_INPUT,
            ShortcutActions.COPY_OUTPUT,
            ShortcutActions.USE_OUTPUT,
            ShortcutActions.SAVE_PRESET,
            ShortcutActions.LOAD_PRESET
        )

        val PALETTE_EXCLUDED: Set<String> = setOf(
            ShortcutActions.COMMAND_PALETTE,
            ShortcutActions.UNDO,
            ShortcutActions.REDO,
            ShortcutActions.CUT,
            ShortcutActions.COPY,
            ShortcutActions.PASTE,
            ShortcutActions.SELECT_ALL
        )
    }
}
