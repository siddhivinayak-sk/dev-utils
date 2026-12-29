package com.sk.devutils.ui.tab

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.app.PresetApplication
import com.sk.devutils.app.PresetFields
import com.sk.devutils.app.PresetTarget
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.persist.DismissedNoticeStore
import com.sk.devutils.persist.RecentFilesStore
import com.sk.devutils.ui.dnd.DialogFileLoadConfirmer
import com.sk.devutils.ui.dnd.DropInputSink
import com.sk.devutils.ui.dnd.DropNotices
import com.sk.devutils.ui.dnd.DropSettings
import com.sk.devutils.ui.dnd.DropTargetHandler
import com.sk.devutils.ui.dnd.DroppedItem
import com.sk.devutils.ui.dnd.FileLoadMode
import com.sk.devutils.ui.editor.EditorRole
import com.sk.devutils.ui.editor.EditorStatus
import com.sk.devutils.ui.editor.RichEditor
import com.sk.devutils.ui.error.ErrorNoticePanel
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.ui.help.HelpActions
import com.sk.devutils.ui.help.HelpCatalog
import com.sk.devutils.ui.help.HelpPanel
import com.sk.devutils.ui.help.HelpSupport
import com.sk.devutils.ui.key.KeyFieldActions
import com.sk.devutils.ui.preset.PresetBar
import com.sk.devutils.ui.preset.PresetSupport
import com.sk.devutils.ui.settings.AppearanceService
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.ShortcutActions
import com.sk.devutils.ui.shell.ApplicationStatus
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.shell.LastRunSummary
import com.sk.devutils.ui.shell.StatusBar
import com.sk.devutils.ui.shell.StatusBarText
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.convert.QrGeneratorTool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OneShotOptions
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.isSatisfiedBy
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.OutputKinds
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Toolkit
import java.awt.event.ActionEvent
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.HierarchyEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.HeadlessException
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.IllegalCharsetNameException
import java.nio.charset.UnsupportedCharsetException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTabbedPane
import javax.swing.JToggleButton
import javax.swing.JToolBar
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.SwingWorker
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class UtilityTabView(
    val tab: UtilityTab,
    private val executor: UtilityExecutor,
    private val statusBar: StatusBar? = null,
    private val recentFiles: RecentFilesStore? = null,
    appearanceService: AppearanceService? = null,
    settings: UtilityTabSettings = UtilityTabSettings(),
    private val fileDialogs: TabFileDialogs = SwingTabFileDialogs(),
    private val dismissedNotices: DismissedNoticeStore? = null,
    presets: PresetSupport? = null,
    private val shortcuts: KeyboardShortcutScheme = KeyboardShortcutScheme(),
    help: HelpSupport? = null,
    private val clock: java.time.Clock = java.time.Clock.systemDefaultZone(),
    panels: UtilityPanelFactory = UtilityPanelFactory.NONE
) : JPanel(BorderLayout()), AutoCloseable {

    private val descriptor = tab.utility.descriptor
    private val dedicatedPanel: JComponent? = panels.create(descriptor.id)
    private val helpSupport: HelpSupport = help ?: HelpSupport(HelpCatalog(UtilityRegistry(listOf(tab.utility))))
    private val bodyHost = JPanel(BorderLayout())
    private var bodyComponent: JComponent? = null
    private var helpSplit: JSplitPane? = null
    var helpPanel: HelpPanel? = null
        private set
    private val utilityId = descriptor.id
    private val inputKind = descriptor.inputKind
    private val renderer = PreviewRenderer(appearanceService)
    private val clipboardSource: ClipboardSource = settings.clipboard
    private val closeables = ArrayList<AutoCloseable>()
    private val dropHandlers = ArrayList<DropTargetHandler>()
    private var primaryDrop: DropTargetHandler? = null
    private val infoLabel = JLabel()
    private val binaryLabel = JLabel()
    private val binaryBanner = JPanel(BorderLayout())
    private val outputTabs = JTabbedPane()
    val toolBar = JToolBar()
    private val validationTimer = Timer(settings.validationDelayMillis) { validateNow() }
    private var binaryInput: BinaryInput? = null
    private var programmaticInput = false
    private var inputSyncScheduled = false
    private var renderedPreview: RenderedPreview? = null
    private var previewComponent: JComponent? = null
    private var detailsComponent: JComponent? = null
    private var chosenResultTab = ResultTab.OUTPUT
    private var replacingResultTabs = false
    private var closed = false

    val noticePanel = ErrorNoticePanel()
    val authorizedUseBanner: AuthorizedUseNoticeBanner? =
        if (descriptor.isSecurityTool) AuthorizedUseNoticeBanner(::authorizedUseDismissed) else null
    val inputEditor = RichEditor(EditorRole.INPUT, appearanceService, descriptor.syntaxStyle)
    val secondaryEditor: RichEditor? =
        if (inputKind == InputKind.DUAL_TEXT) RichEditor(EditorRole.INPUT, appearanceService, descriptor.syntaxStyle, withExample = false) else null
    val imageInput: ImageInputPanel? = if (inputKind == InputKind.IMAGE) {
        ImageInputPanel(
            onOpen = { chooseAndLoad() },
            onImage = { pasted -> loadBinary(pasted) },
            onFiles = { paths -> loadPastedFiles(paths) },
            onClear = { clearImage() },
            onReport = { message -> infoLabel.text = message },
            clipboard = settings.clipboard
        )
    } else {
        null
    }
    private val qrImageClipboard: ImageInputPanel? = if (utilityId == QrGeneratorTool.ID) {
        ImageInputPanel(
            onOpen = { chooseAndLoad() },
            onImage = { pasted -> selectQrRead(); loadBinary(pasted) },
            onFiles = { paths -> selectQrRead(); loadPastedFiles(paths) },
            onClear = { clearBinary() },
            onReport = { message -> infoLabel.text = message },
            clipboard = settings.clipboard
        )
    } else null
    private val primaryContent = JPanel(BorderLayout())
    val primaryInputPanel: CaptionedEditor? = if (inputKind == InputKind.NONE || inputKind == InputKind.IMAGE) {
        null
    } else {
        CaptionedEditor(InputCaptionText.primary(descriptor), primaryContent, inputEditor.textArea) { chooseAndLoad() }
    }
    val secondaryInputPanel: CaptionedEditor? = secondaryEditor?.let { editor ->
        CaptionedEditor(InputCaptionText.secondary(descriptor), editor, editor.textArea) { chooseAndLoadSecondary() }
    }
    private val inputHost = JPanel(BorderLayout())
    private var inputSplit: JSplitPane? = null
    val secondaryToggle: JToggleButton? = createSecondaryToggle()
    private val initialInputs = OptionValidator.resolve(utilityId, descriptor.options, tab.options, tab.secondaryText)
    val outputEditor = RichEditor(EditorRole.OUTPUT, appearanceService, descriptor.syntaxStyle)
    val binaryOutput = BinaryOutputPanel(
        appearanceService,
        onSave = { chooseAndSave() },
        onReport = { infoLabel.text = it },
        onCopied = ::reportCopied
    )
    val outputArea = OutputArea(outputEditor, binaryOutput)
    val verdictBanner = VerdictBanner()
    val warningStrip = WarningStrip()
    var currentResult: UtilityResult? = null
        private set
    private var loadedFileName: String? = null
    val optionForm: OptionForm = OptionFormBuilder.build(
        OptionFormState(descriptor.options, OneShotOptions.reset(descriptor, initialInputs.options)),
        descriptor.id,
        OptionFieldSupport(clipboard = settings.clipboard, fileDialogs = fileDialogs, secretActions = KeyFieldActions(tab.utility)),
        onOptionHelp = { key -> showHelp(key) }
    )
    val optionsPanel: OptionsPanel? = if (optionForm.hasOptions) OptionsPanel(Messages.text("tab.options")) else null
    val history = OperationHistory(settings.historyCapacity)
    val historyPanel = OperationHistoryPanel(history, descriptor.sensitiveInput, ::restore)
    private val controller = TabRunController(tab, executor, history, RunViewAdapter(), { SwingUtilities.invokeLater(it) })

    val runAction: Action = tabAction("tab.run") { run() }
    val cancelAction: Action = tabAction("tab.cancel") { controller.cancel() }
    val loadAction: Action = tabAction("tab.load") { chooseAndLoad() }
    val saveAction: Action = tabAction("tab.save") { chooseAndSave() }
    val saveInputAction: Action = tabAction("tab.saveInput") { chooseAndSaveInput() }
    val clearInputAction: Action = tabAction("tab.clearInput") { clearInput() }
    val useOutputAction: Action = tabAction("tab.useOutput") { useOutputAsInput() }
    val copyOutputAction: Action get() = outputEditor.copyOutputAction
    val pasteInputAction: Action get() = inputEditor.pasteAction
    val loadExampleAction: Action get() = inputEditor.loadExampleAction

    val autoRunAction: Action = tabAction("toolbar.autoRun") { setAutoRun(!tab.autoRun) }

    val helpAction: Action = tabAction("toolbar.help") { toggleHelp() }

    private val autoRunController = AutoRunController(
        AutoRunViewHost(),
        descriptor.autoRunWhen,
        settings.autoRunTimers,
        settings.autoRunDelayMillis
    )
    private var manualRunPending = false

    var lastRun: LastRunSummary? = null
        private set

    val autoRun: Boolean get() = tab.autoRun

    val acceptsInput: Boolean get() = inputKind != InputKind.NONE && dedicatedPanel == null

    val running: Boolean
        get() = controller.running

    val presetTarget: PresetTarget = ViewPresetTarget()

    private val contentListeners = CopyOnWriteArrayList<() -> Unit>()

    val presetBar: PresetBar?

    init {
        presetBar = presets?.let { PresetBar(this, it) }
        presetBar?.addStateListener { publishSummary() }
        validationTimer.isRepeats = false
        optionForm.sharedGroups = descriptor.sharedOptions
        tab.options = optionForm.state.values
        if (primaryInputPanel != null) inputEditor.placeholder = InputCaptionText.primaryPlaceholder(descriptor)
        secondaryEditor?.placeholder = InputCaptionText.secondaryPlaceholder(descriptor)
        outputEditor.saveOutputHandler = { chooseAndSave() }
        loadAction.isEnabled = acceptsInput
        saveInputAction.isEnabled = acceptsInput
        clearInputAction.isEnabled = acceptsInput
        useOutputAction.isEnabled = false
        if (utilityId in setOf("jwt", "crypto.jwt", "crypto.jwe", "jose-combo", "jwt-inspector")) {
            inputEditor.enableJwtNumericDateHover()
            outputEditor.enableJwtNumericDateHover()
        }
        loadExampleAction.isEnabled = acceptsInput && descriptor.examples.isNotEmpty()
        configureEditors()
        add(buildHeader(), BorderLayout.NORTH)
        bodyComponent = buildBody()
        bodyHost.add(bodyComponent, BorderLayout.CENTER)
        add(bodyHost, BorderLayout.CENTER)
        bindInput()
        bindEditorStatus(inputEditor)
        secondaryEditor?.let(::bindEditorStatus)
        bindEditorStatus(outputEditor)
        listOfNotNull(inputEditor, secondaryEditor, outputEditor).forEach { editor ->
            closeables += editor.addNoticeListener { notice -> noticePanel.showNotice(notice) }
        }
        closeables += optionForm.addChangeListener { optionsChanged() }
        installDropTargets()
        bindShortcuts()
        addHierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && isShowing) publishSummary()
        }
        if (!descriptor.autoRunSupported) tab.autoRun = false
        autoRunAction.isEnabled = descriptor.autoRunSupported
        autoRunAction.putValue(Action.SELECTED_KEY, tab.autoRun)
        restoreModel()
        updateRunState()
        autoRunController.cancelPending()
    }

    fun run(): Boolean = startRun(false)

    fun setAutoRun(enabled: Boolean) {
        if (closed || (enabled && !descriptor.autoRunSupported)) return
        val changed = enabled != tab.autoRun
        tab.autoRun = enabled
        autoRunAction.putValue(Action.SELECTED_KEY, enabled)
        if (!changed) return
        if (enabled) {
            autoRunController.changed()
        } else {
            autoRunController.cancelPending()
            if (autoRunController.inFlight) controller.cancel()
        }
    }

    private fun startRun(auto: Boolean): Boolean {
        if (closed || dedicatedPanel != null) return false
        if (controller.running) {
            if (!auto && autoRunController.inFlight) {
                manualRunPending = true
                controller.cancel()
            }
            return false
        }
        if (optionForm.state.runBlocked) {
            updateRunState()
            return false
        }
        validationTimer.stop()
        syncInputNow()
        if (!auto) autoRunController.cancelPending()
        val started = controller.run(currentInput(), auto = auto)
        if (started && OneShotOptions.keys(descriptor).isNotEmpty()) {
            optionForm.setValues(OneShotOptions.reset(descriptor, optionForm.state.values))
            tab.options = optionForm.state.values
            scheduleValidation()
        }
        return started
    }

    private fun hasRunnableInput(): Boolean =
        inputKind == InputKind.NONE ||
            descriptor.inputOptionalWhen?.isSatisfiedBy(optionForm.state.values) == true ||
            binaryInput != null ||
            inputEditor.text.isNotEmpty() ||
            secondaryEditor?.text?.isNotEmpty() == true

    fun loadExample(): Boolean {
        val example = descriptor.examples.firstOrNull() ?: return false
        return loadExample(example)
    }

    fun loadExample(exampleId: String): Boolean {
        val example = descriptor.examples.firstOrNull { it.id == exampleId } ?: return false
        return loadExample(example)
    }

    private fun loadExample(example: UtilityExample): Boolean {
        if (closed) return false
        if (dedicatedPanel != null) {
            val loaded = (dedicatedPanel as? UtilityExampleTarget)?.loadExample(example) == true
            if (loaded) infoLabel.text = Messages.text("tab.example.loaded", Messages.text(example.titleKey))
            return loaded
        }
        if (acceptsInput) loadExampleInput(example)
        optionForm.setValues(example.options)
        tab.options = optionForm.state.values
        noticePanel.dismiss()
        updateRunState()
        optionForm.state.beginValidation()
        scheduleValidation()
        contentChanged()
        publishSummary()
        autoRunController.changed()
        infoLabel.text = Messages.text("tab.example.loaded", Messages.text(example.titleKey))
        return true
    }

    private fun loadExampleInput(example: UtilityExample) {
        loadedFileName = null
        val sample = example.binaryInput
        if (sample != null && inputKind.acceptsBinary) {
            setBinary(BinaryInput(sample.fileName, sample.bytes.copyOf()))
        } else {
            if (binaryInput != null) clearBinary()
            setInputText(example.input)
        }
        if (secondaryEditor != null) setSecondaryText(example.secondary.orEmpty())
    }

    val canUseOutputAsInput: Boolean
        get() {
            val result = currentResult ?: return false
            return acceptsInput && (result.outputKind != OutputKind.BINARY || inputKind.acceptsBinary)
        }

    fun loadFromPath(path: Path, charset: Charset) {
        val mode = loadMode() ?: return
        val threshold = executor.limitsFor(tab.utility).maxInputBytes
        val confirmer = DialogFileLoadConfirmer(this)
        val worker = object : SwingWorker<FileLoadResult, Unit>() {
            override fun doInBackground(): FileLoadResult {
                val result = TabFileIo.load(utilityId, path, mode, charset, threshold, confirmer)
                if (result is FileLoadResult.Text || result is FileLoadResult.Binary) record(path, charset)
                return result
            }

            override fun done() {
                applyLoad(resultOf(this) { TabFileIo.readFailure(utilityId, path, it) })
            }
        }
        worker.execute()
    }

    fun loadBinary(input: BinaryInput) {
        require(inputKind.acceptsBinary) { "Utility $utilityId accepts text only" }
        if (closed) return
        loadedFileName = null
        setBinary(input)
        noticePanel.dismiss()
    }

    fun publishSummary() {
        if (statusBar == null || !isShowing) return
        val inputLength = inputEditor.status.content.chars.toInt().coerceAtLeast(0)
        val binary = currentResult?.takeIf { it.outputKind == OutputKind.BINARY }
        val outputLength = binary?.output?.size ?: outputEditor.status.content.chars.toInt().coerceAtLeast(0)
        statusBar.setActiveTab(tab.title, inputLength, outputLength)
        statusBar.setPreset(presetBar?.appliedPreset?.key, presetBar?.modified == true)
        statusBar.setLastRun(lastRun)
        if (dedicatedPanel != null) statusBar.clearEditorContext()
    }

    private fun recordLastRun(status: ApplicationStatus) {
        val at = java.time.LocalTime.now(clock).withNano(0)
        lastRun = when (status) {
            ApplicationStatus.SUCCEEDED -> LastRunSummary(at, history.entries().firstOrNull()?.elapsedMillis, true)
            ApplicationStatus.FAILED -> LastRunSummary(at, null, false)
            else -> return
        }
        publishSummary()
    }

    override fun close() {
        if (closed) return
        closed = true
        (dedicatedPanel as? AutoCloseable)?.close()
        presetBar?.close()
        contentListeners.clear()
        validationTimer.stop()
        autoRunController.close()
        controller.cancel()
        dropHandlers.forEach { it.uninstall() }
        closeables.forEach { it.close() }
        historyPanel.close()
        renderedPreview?.close()
        binaryOutput.close()
        imageInput?.close()
        qrImageClipboard?.close()
        listOfNotNull(inputEditor, secondaryEditor, outputEditor).forEach { it.close() }
    }

    fun currentInputBytes(): ByteArray = currentInput().primaryBytes()

    fun addContentListener(listener: () -> Unit): AutoCloseable {
        contentListeners.add(listener)
        return AutoCloseable { contentListeners.remove(listener) }
    }

    fun showPresetNotices(notices: List<String>) {
        if (closed) return
        val text = notices.joinToString(" ")
        infoLabel.text = text
        infoLabel.toolTipText = text.ifEmpty { null }
    }

    val infoText: String get() = infoLabel.text.orEmpty()

    private fun contentChanged() {
        contentListeners.forEach { it() }
    }

    fun addToolbarComponent(component: JComponent) {
        toolBar.add(component)
        toolBar.revalidate()
    }

    private fun buildHeader(): JComponent {
        infoLabel.accessibleContext.accessibleName = Messages.text("toolbar.info")
        val actions = if (dedicatedPanel != null) {
            mapOf(ToolbarSpec.HELP to helpAction)
        } else {
            mapOf(
                ToolbarSpec.RUN to runAction,
                ToolbarSpec.CANCEL to cancelAction,
                ToolbarSpec.AUTO_RUN to autoRunAction,
                ToolbarSpec.USE_AS_INPUT to useOutputAction,
                ToolbarSpec.HELP to helpAction
            )
        }
        val components = HashMap<String, JComponent>()
        if (dedicatedPanel == null) presetBar?.let { components[ToolbarSpec.PRESETS] = it }
        components[ToolbarSpec.INFO] = infoLabel
        ToolbarSpec.build(toolBar, actions, components, shortcuts, descriptor.displayName)
        val top = JPanel(BorderLayout())
        authorizedUseBanner?.let { banner ->
            banner.isVisible = !authorizedUseNoticeDismissed()
            top.add(banner, BorderLayout.NORTH)
        }
        top.add(toolBar, BorderLayout.CENTER)
        val header = JPanel(BorderLayout())
        header.add(top, BorderLayout.NORTH)
        header.add(noticePanel, BorderLayout.CENTER)
        return header
    }

    private fun authorizedUseNoticeDismissed(): Boolean {
        val store = dismissedNotices ?: return false
        return try {
            store.isDismissed(utilityId)
        } catch (failure: RuntimeException) {
            AppLogger.warn("utility=$utilityId error=${failure.javaClass.name} stage=notice-load")
            false
        }
    }

    private fun authorizedUseDismissed() {
        revalidate()
        if (inputKind != InputKind.NONE) inputEditor.textArea.requestFocusInWindow()
        val store = dismissedNotices ?: return
        val saved = try {
            store.dismiss(utilityId)
        } catch (failure: RuntimeException) {
            AppLogger.warn("utility=$utilityId error=${failure.javaClass.name} stage=notice-dismiss")
            return
        }
        if (!saved) AppLogger.warn("utility=$utilityId stage=notice-dismiss saved=false")
    }

    private fun buildBody(): JComponent {
        dedicatedPanel?.let { return it }
        outputTabs.addTab(Messages.text("tab.output"), outputArea)
        outputTabs.addTab(Messages.text("tab.history"), historyPanel)
        outputTabs.addChangeListener { resultTabSelected() }
        val outputColumn = JPanel(BorderLayout())
        val notices = JPanel()
        notices.layout = BoxLayout(notices, BoxLayout.Y_AXIS)
        notices.add(verdictBanner)
        notices.add(warningStrip)
        outputColumn.add(notices, BorderLayout.NORTH)
        outputColumn.add(outputTabs, BorderLayout.CENTER)
        outputColumn.minimumSize = Dimension(MIN_EDITOR_WIDTH, MIN_EDITOR_HEIGHT)
        val editors: JComponent = if (inputKind == InputKind.NONE) {
            outputColumn
        } else {
            JSplitPane(JSplitPane.VERTICAL_SPLIT, buildInputArea(), outputColumn).apply {
                resizeWeight = SPLIT_WEIGHT
                isContinuousLayout = true
            }
        }
        editors.minimumSize = Dimension(MIN_EDITOR_WIDTH, MIN_EDITOR_HEIGHT)
        val panel = optionsPanel ?: return editors
        val formScroll = JScrollPane(optionForm)
        formScroll.border = BorderFactory.createEmptyBorder()
        formScroll.horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        formScroll.verticalScrollBar.unitIncrement = FORM_SCROLL_UNIT
        panel.setContent(formScroll, optionForm)
        return JSplitPane(JSplitPane.HORIZONTAL_SPLIT, panel, editors).apply {
            resizeWeight = 0.0
            isContinuousLayout = true
        }
    }

    private fun buildInputArea(): JComponent {
        imageInput?.let { return it }
        qrImageClipboard?.let { clipboard ->
            primaryInputPanel?.addHeaderControl(JButton(Messages.text("utility.qr-generator.pasteImage")).also {
                ActionButtons.configure(it, ActionIcons.PASTE)
                it.addActionListener { clipboard.paste() }
            })
        }
        val clearButton = JButton(Messages.text("tab.binary.clear"))
        ActionButtons.configure(clearButton, ActionIcons.CLEAR)
        clearButton.addActionListener { clearBinary() }
        binaryBanner.add(binaryLabel, BorderLayout.CENTER)
        binaryBanner.add(JPanel(FlowLayout(FlowLayout.TRAILING, 0, 0)).apply { add(clearButton) }, BorderLayout.EAST)
        binaryBanner.border = BorderFactory.createEmptyBorder(BANNER_GAP, BANNER_GAP, BANNER_GAP, BANNER_GAP)
        binaryBanner.isVisible = false
        primaryContent.add(binaryBanner, BorderLayout.NORTH)
        primaryContent.add(inputEditor, BorderLayout.CENTER)
        val primary: JComponent = primaryInputPanel ?: primaryContent
        primary.minimumSize = Dimension(MIN_INPUT_WIDTH, MIN_EDITOR_HEIGHT)
        val secondary = secondaryInputPanel ?: return primary
        secondary.minimumSize = Dimension(MIN_INPUT_WIDTH, MIN_EDITOR_HEIGHT)
        val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, primary, secondary).apply {
            resizeWeight = HALF
            isContinuousLayout = true
        }

        val toggle = secondaryToggle ?: return split
        inputSplit = split
        inputHost.minimumSize = Dimension(MIN_INPUT_WIDTH, MIN_EDITOR_HEIGHT)
        toggle.addActionListener { setSecondaryInputVisible(toggle.isSelected, focus = toggle.isSelected) }
        primaryInputPanel?.addHeaderControl(toggle)
        setSecondaryInputVisible(initialInputs.secondaryText?.isNotEmpty() == true, focus = false)
        return inputHost
    }

    private fun selectQrRead() {
        optionForm.setValues(optionForm.state.values + (QrGeneratorTool.ACTION to QrGeneratorTool.READ))
        tab.options = optionForm.state.values
    }

    val secondaryInputVisible: Boolean
        get() = secondaryInputPanel != null && (inputSplit == null || inputSplit?.parent === inputHost)

    fun setSecondaryInputVisible(visible: Boolean, focus: Boolean = false) {
        val split = inputSplit ?: return
        val primary: JComponent = primaryInputPanel ?: return
        val secondary = secondaryInputPanel ?: return
        val toggle = secondaryToggle ?: return
        toggle.isSelected = visible
        toggle.toolTipText = Messages.text(if (visible) "tab.input.secondary.hide" else "tab.input.secondary.show", toggleLabel())
        val changed = visible != (split.parent === inputHost) || inputHost.componentCount == 0
        if (!changed) return
        inputHost.removeAll()
        if (visible) {
            split.leftComponent = primary
            split.rightComponent = secondary
            inputHost.add(split, BorderLayout.CENTER)
            SwingUtilities.invokeLater { if (split.parent === inputHost) split.setDividerLocation(HALF) }
        } else {
            inputHost.add(primary, BorderLayout.CENTER)
        }
        inputHost.revalidate()
        inputHost.repaint()
        if (focus) secondaryEditor?.textArea?.let { area -> SwingUtilities.invokeLater { area.requestFocusInWindow() } }
    }

    private fun toggleLabel(): String =
        Messages.textOrNull("utility.$utilityId.input.secondary.toggle") ?: Messages.text("tab.input.secondary.toggle")

    private fun createSecondaryToggle(): JToggleButton? {
        if (secondaryInputPanel == null || !descriptor.secondaryInputOptional) return null
        val label = toggleLabel()
        return JToggleButton(label).apply {
            accessibleContext.accessibleName = Messages.text("tab.input.secondary.toggle.accessible", label)
            isFocusable = true
        }
    }

    private fun bindInput() {
        val listener = object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = inputChanged()
            override fun removeUpdate(event: DocumentEvent) = inputChanged()
            override fun changedUpdate(event: DocumentEvent) = Unit
        }
        inputEditor.textArea.document.addDocumentListener(listener)
        secondaryEditor?.textArea?.document?.addDocumentListener(listener)
    }

    private fun bindEditorStatus(editor: RichEditor) {
        closeables += editor.addStatusListener { status ->
            if (editor === inputEditor) syncEncoding(status)
            if (editor.textArea.isFocusOwner) publishEditorContext(status)
        }
        editor.textArea.addFocusListener(object : FocusAdapter() {
            override fun focusGained(event: FocusEvent) = publishEditorContext(editor.status)
        })
    }

    private fun bindShortcuts() {
        val mask = try {
            Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
        } catch (headless: HeadlessException) {
            InputEvent.CTRL_DOWN_MASK
        }
        val inputs = getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
        inputs.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, mask), RUN_KEY)
        actionMap.put(RUN_KEY, runAction)
        shortcuts.keyStroke(ShortcutActions.HELP_UTILITY)?.let { stroke ->
            inputs.put(stroke, HELP_KEY)
            actionMap.put(HELP_KEY, helpAction)
        }
    }

    val helpVisible: Boolean get() = helpPanel != null

    fun toggleHelp() {
        if (closed) return
        if (helpVisible) closeHelp() else showHelp()
    }

    fun showHelp(optionKey: String? = null) {
        if (closed) return
        val panel = helpPanel ?: openHelpPanel()
        if (optionKey != null) panel.showOption(utilityId, optionKey) else panel.show(utilityId)
    }

    fun closeHelp() {
        val split = helpSplit ?: return
        val body = bodyComponent
        bodyHost.remove(split)
        split.removeAll()
        if (body != null) bodyHost.add(body, BorderLayout.CENTER)
        helpSplit = null
        helpPanel = null
        bodyHost.revalidate()
        bodyHost.repaint()
    }

    private fun openHelpPanel(): HelpPanel {
        val panel = HelpPanel(helpSupport.catalog, tabHelpActions(), ::closeHelp)
        val body = bodyComponent ?: return panel
        bodyHost.remove(body)
        val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, body, panel)
        split.resizeWeight = 1.0
        split.isContinuousLayout = true
        bodyHost.add(split, BorderLayout.CENTER)
        helpSplit = split
        helpPanel = panel
        bodyHost.revalidate()
        SwingUtilities.invokeLater {
            val width = bodyHost.width
            if (width > 0 && helpSplit === split) split.dividerLocation = (width - panel.preferredSize.width).coerceAtLeast(width / 2)
        }
        return panel
    }

    private fun tabHelpActions(): HelpActions {
        val shared = helpSupport.actions
        val own = helpSupport.catalog.pageIdFor(utilityId)
        return HelpActions(
            openUtility = shared.openUtility,
            loadExample = { targetId, exampleId ->
                if (helpSupport.catalog.pageIdFor(targetId) == own) loadExample(exampleId) else shared.loadExample(targetId, exampleId)
            },
            browse = shared.browse,
            confirmBrowse = shared.confirmBrowse
        )
    }

    private fun installDropTargets() {
        if (inputKind == InputKind.NONE) return
        try {
            installDropHandlers()
        } catch (headless: HeadlessException) {
            AppLogger.warn("utility=$utilityId error=${headless.javaClass.name} stage=drop-target")
        }
    }

    private fun installDropHandlers() {
        val dropSettings = DropSettings.forLimits(utilityId, inputKind, executor.limitsFor(tab.utility))
        val primaryTarget: JComponent = imageInput ?: inputEditor.textArea
        val primary = DropTargetHandler.install(primaryTarget, dropSettings, PrimaryDropSink(), noticePanel) {
            inputEditor.charset
        }
        primaryDrop = primary
        dropHandlers += primary
        secondaryEditor?.let { secondary ->
            val textOnly = dropSettings.copy(inputKind = InputKind.TEXT)
            dropHandlers += DropTargetHandler.install(secondary.textArea, textOnly, SecondaryDropSink(secondary), noticePanel) {
                secondary.charset
            }
        }
    }

    private fun restoreModel() {
        setInputText(tab.inputText)
        setSecondaryText(initialInputs.secondaryText)
        charsetOrNull(tab.charset)?.let { inputEditor.reencode(it) }
        inputEditor.convertLineEndings(tab.lineEnding)
        tab.binaryInput?.let(::loadBinary)
        tab.restoredTruncatedBytes?.let { bytes ->
            infoLabel.text = Messages.text("tab.restore.truncated", DropNotices.formatSize(bytes))
        }
        tab.output?.let { result ->
            try {
                showResult(result)
            } catch (failure: RuntimeException) {
                AppLogger.warn(RemediationCatalog.failureLogLine(utilityId, failure, null))
            }
        }
        publishSummary()
    }

    private fun inputChanged() {
        if (!programmaticInput) {
            if (binaryInput != null) clearBinary()
            scheduleInputSync()
        }
        optionForm.state.beginValidation()
        scheduleValidation()
        autoRunController.changed()
        contentChanged()
    }

    private fun scheduleInputSync() {
        if (inputSyncScheduled) return
        inputSyncScheduled = true
        SwingUtilities.invokeLater {
            inputSyncScheduled = false
            if (!closed) syncInputNow()
        }
    }

    private fun syncInputNow() {
        tab.inputText = inputEditor.text
        secondaryEditor?.let { tab.secondaryText = it.text }
        publishSummary()
    }

    private fun syncEncoding(status: EditorStatus) {
        val differs = tab.charset != status.charset.name() || tab.lineEnding != status.lineEnding
        tab.charset = status.charset.name()
        tab.lineEnding = status.lineEnding
        if (differs) autoRunController.changed()
    }

    private fun setInputText(text: String) {
        programmaticInput = true
        try {
            inputEditor.text = text
        } finally {
            programmaticInput = false
        }
        tab.inputText = inputEditor.text
    }

    private fun setSecondaryText(text: String?) {
        val secondary = secondaryEditor ?: return
        programmaticInput = true
        try {
            secondary.text = text.orEmpty()
        } finally {
            programmaticInput = false
        }
        tab.secondaryText = secondary.text
        if (secondary.text.isNotEmpty()) setSecondaryInputVisible(true)
    }

    private fun setBinary(input: BinaryInput) {
        setInputText("")
        binaryInput = input
        tab.binaryInput = input
        binaryLabel.text = Messages.text("tab.binary.loaded", input.fileName, DropNotices.formatSize(input.size.toLong()))
        binaryBanner.isVisible = imageInput == null && qrImageClipboard == null
        inputEditor.placeholder = null
        imageInput?.show(input)
        qrImageClipboard?.let {
            it.show(input)
            primaryContent.remove(inputEditor)
            primaryContent.add(it, BorderLayout.CENTER)
        }
        updateDerived(derivedFor(input))
        optionForm.state.beginValidation()
        scheduleValidation()
        autoRunController.changed()
        revalidate()
    }

    private fun clearBinary() {
        binaryInput = null
        tab.binaryInput = null
        binaryBanner.isVisible = false
        if (primaryInputPanel != null) inputEditor.placeholder = InputCaptionText.primaryPlaceholder(descriptor)
        imageInput?.clear()
        qrImageClipboard?.let {
            it.clear()
            primaryContent.remove(it)
            primaryContent.add(inputEditor, BorderLayout.CENTER)
        }
        updateDerived(emptyMap())
        revalidate()
    }

    private fun updateDerived(values: Map<String, String>) {
        if (optionForm.setDerived(values)) updateRunState()
    }

    private fun derivedFor(input: BinaryInput): Map<String, String> =
        ImageInputPreview.sniffedFormat(input.bytes)?.let { mapOf(OptionCondition.INPUT_FORMAT to it) } ?: emptyMap()

    private fun clearImage() {
        loadedFileName = null
        clearBinary()
        optionForm.state.beginValidation()
        scheduleValidation()
        publishSummary()
    }

    private fun loadPastedFiles(paths: List<Path>) {
        val first = paths.firstOrNull() ?: return
        val handler = primaryDrop
        if (handler != null) {
            handler.process(DroppedItem.Files(paths))
        } else {
            loadFromPath(first, inputEditor.charset)
        }
    }

    private fun optionsChanged() {
        tab.options = optionForm.state.values
        updateRunState()
        scheduleValidation()
        autoRunController.changed()
        contentChanged()
    }

    private fun scheduleValidation() {
        if (closed) return
        validationTimer.restart()
    }

    private fun validateNow() {
        if (closed || controller.running) return
        val input = currentInput()
        val request = try {
            UtilityRequest(
                input = input.primaryBytes(),
                secondaryInput = input.secondaryBytes(),
                options = input.options,
                charset = input.charset,
                cancellation = CancellationToken.NEVER,
                progress = ProgressSink.IGNORED
            )
        } catch (failure: CharacterCodingException) {
            return
        }
        if (executor.exceedsResourceLimit(tab.utility, request)) return
        val generation = optionForm.state.beginValidation()
        val pending = try {
            executor.validate(tab.utility, request)
        } catch (failure: RuntimeException) {
            AppLogger.warn("utility=$utilityId error=${failure.javaClass.name} stage=validate")
            return
        }
        pending.whenComplete { findings, error ->
            SwingUtilities.invokeLater { applyValidation(generation, findings, error) }
        }
    }

    private fun applyValidation(generation: Long, findings: List<UtilityFinding>?, error: Throwable?) {
        if (closed) return
        if (error != null || findings == null) {
            val cause = (error as? ExecutionException)?.cause ?: error?.cause ?: error
            AppLogger.warn("utility=$utilityId error=${cause?.javaClass?.name} stage=validate")
            return
        }
        if (optionForm.state.applyUtilityFindings(generation, findings)) {
            optionForm.refreshFindings()
            updateRunState()
        }
    }

    private fun currentInput(): RunInput =
        RunInput(
            inputText = inputEditor.text,
            binaryInput = binaryInput,
            secondaryText = secondaryEditor?.text,
            options = optionForm.state.requestValues,
            charset = inputEditor.charset
        )

    private fun updateRunState() {
        val running = controller.running
        val blocking = optionForm.state.blockingFindings()
        val readiness = tab.utility.readiness()
        val unavailable = readiness as? UtilityReadiness.Unavailable
        runAction.isEnabled = !closed && !running && blocking.isEmpty() && unavailable == null
        cancelAction.isEnabled = running
        val tooltip = when {
            unavailable != null -> Messages.text("tab.run.unavailable", unavailable.reason, unavailable.remediation)
            running -> Messages.text("tab.run.running")
            blocking.isNotEmpty() -> Messages.text("tab.run.blocked", blockingSummary(blocking))
            else -> Messages.text("tab.run.tooltip")
        }
        runAction.putValue(Action.SHORT_DESCRIPTION, ToolbarSpec.tooltip(tooltip, shortcuts.keyText(ShortcutActions.RUN)))
    }

    private fun blockingSummary(findings: List<UtilityFinding>): String {
        val labels = descriptor.options.associate { it.key to it.label }
        return findings.joinToString("; ") { finding ->
            val label = finding.optionKey?.let(labels::get) ?: finding.optionKey.orEmpty()
            "$label: ${OptionForm.describe(finding)}"
        }
    }

    private fun showResult(result: UtilityResult) {
        val primaryText = inputEditor.text
        val secondaryText = secondaryEditor?.text
        val preview = result.preview?.let { renderer.render(it, primaryText, secondaryText, optionForm.state.requestValues) }
        val details = if (result.details.isEmpty()) {
            null
        } else {
            renderer.details(utilityId, result.details, onCopied = ::reportDetailsCopied)
        }
        outputArea.show(result, inputEditor.charset)
        currentResult = result
        useOutputAction.isEnabled = canUseOutputAsInput
        verdictBanner.showVerdict(result.verdict)
        warningStrip.showWarnings(result.warnings)
        replaceResultTabs(preview, details, result.verdict?.valid == false)
        publishSummary()
    }

    private fun replaceResultTabs(preview: RenderedPreview?, details: JComponent?, failedVerdict: Boolean) {
        val chosen = chosenResultTab
        replacingResultTabs = true
        try {
            previewComponent?.let { outputTabs.remove(it) }
            detailsComponent?.let { outputTabs.remove(it) }
            renderedPreview?.close()
            renderedPreview = preview
            previewComponent = preview?.component
            detailsComponent = details
            var index = 1
            preview?.let {
                outputTabs.insertTab(Messages.text("tab.preview"), null, it.component, null, index)
                index++
            }
            details?.let { outputTabs.insertTab(Messages.text("tab.details"), null, it, null, index) }
            outputTabs.selectedComponent = when (chosen) {
                ResultTab.PREVIEW -> previewComponent
                ResultTab.DETAILS -> detailsComponent
                ResultTab.OUTPUT, ResultTab.HISTORY -> if (failedVerdict) detailsComponent else null
            } ?: outputArea
        } finally {
            replacingResultTabs = false
        }
    }

    private fun resultTabSelected() {
        if (replacingResultTabs) return
        chosenResultTab = when (outputTabs.selectedComponent) {
            null, outputArea -> ResultTab.OUTPUT
            historyPanel -> ResultTab.HISTORY
            detailsComponent -> ResultTab.DETAILS
            else -> ResultTab.PREVIEW
        }
    }

    private enum class ResultTab { OUTPUT, PREVIEW, DETAILS, HISTORY }

    private fun showFailure(failure: OutcomeView.Failure) {
        noticePanel.showNotice(failure.notice)
        if (failure.findings.isNotEmpty()) {
            optionForm.markFindings(failure.findings)
            updateRunState()
        }
        val position = failure.notice.position
        if (position != null && failure.findings.none { it.optionKey != null }) {
            inputEditor.goToLine(position.line)
        }
    }

    private fun restore(entry: HistoryEntry) {
        if (controller.restore(entry)) {
            chosenResultTab = ResultTab.OUTPUT
            outputTabs.selectedComponent = outputArea
        }
    }

    private fun applyRestore(entry: HistoryEntry) {
        val input = entry.input
        loadedFileName = null
        setInputText(input.inputText)
        input.binaryInput?.let(::setBinary) ?: clearBinary()
        setSecondaryText(input.secondaryText)
        if (inputEditor.charset != input.charset) inputEditor.reencode(input.charset)
        optionForm.setValues(OneShotOptions.reset(descriptor, input.options))
        updateRunState()
        showResult(entry.result)
        autoRunController.cancelPending()
    }

    private fun chooseAndLoad() {
        val mode = loadMode() ?: return
        val choice = fileDialogs.chooseLoad(this, inputEditor.charset, mode == FileLoadMode.TEXT) ?: return
        loadFromPath(choice.path, choice.charset)
    }

    private fun chooseAndLoadSecondary() {
        val secondary = secondaryEditor ?: return
        val choice = fileDialogs.chooseLoad(this, secondary.charset, true) ?: return
        loadSecondaryFromPath(choice.path, choice.charset)
    }

    fun loadSecondaryFromPath(path: Path, charset: Charset) {
        if (secondaryEditor == null || closed) return
        val threshold = executor.limitsFor(tab.utility).maxInputBytes
        val confirmer = DialogFileLoadConfirmer(this)
        val worker = object : SwingWorker<FileLoadResult, Unit>() {
            override fun doInBackground(): FileLoadResult {
                val result = TabFileIo.load(utilityId, path, FileLoadMode.TEXT, charset, threshold, confirmer)
                if (result is FileLoadResult.Text) record(path, charset)
                return result
            }

            override fun done() {
                applySecondaryLoad(resultOf(this) { TabFileIo.readFailure(utilityId, path, it) })
            }
        }
        worker.execute()
    }

    private fun applySecondaryLoad(result: FileLoadResult) {
        val secondary = secondaryEditor ?: return
        if (closed) return
        when (result) {
            is FileLoadResult.Text -> {
                secondary.text = result.text
                secondary.reencode(result.charset)
                tab.secondaryText = secondary.text
                noticePanel.dismiss()
                infoLabel.text = Messages.text("tab.file.loaded", TabFileIo.nameOf(result.path))
            }
            is FileLoadResult.Binary, is FileLoadResult.Declined -> Unit
            is FileLoadResult.Failed -> {
                AppLogger.warn(result.logLine)
                noticePanel.showNotice(result.notice)
            }
        }
    }

    private fun applyLoad(result: FileLoadResult) {
        if (closed) return
        when (result) {
            is FileLoadResult.Text -> {
                clearBinary()
                setInputText(result.text)
                inputEditor.reencode(result.charset)
                tab.inputText = inputEditor.text
                tab.charset = result.charset.name()
                loadedFileName = TabFileIo.nameOf(result.path)
                noticePanel.dismiss()
                infoLabel.text = Messages.text("tab.file.loaded", TabFileIo.nameOf(result.path))
                publishSummary()
            }
            is FileLoadResult.Binary -> {
                loadedFileName = null
                setBinary(result.input)
                noticePanel.dismiss()
                infoLabel.text = Messages.text("tab.file.loaded", result.input.fileName)
            }
            is FileLoadResult.Declined -> Unit
            is FileLoadResult.Failed -> {
                AppLogger.warn(result.logLine)
                noticePanel.showNotice(result.notice)
            }
        }
    }

    fun suggestedOutputName(): String {
        val extension = currentResult?.let(OutputArea::extensionOf) ?: OutputKinds.DEFAULT_BINARY_EXTENSION
        return OutputArea.suggestedName(inputFileName(), utilityId, extension)
    }

    private fun inputFileName(): String? = binaryInput?.fileName ?: loadedFileName

    private fun chooseAndSave() {
        val result = currentResult
        if (result != null && result.outputKind == OutputKind.BINARY) saveBinary(result) else saveText()
    }

    private fun chooseAndSaveInput() {
        if (!acceptsInput) return
        val binary = binaryInput
        if (binary != null) saveBinaryInput(binary) else saveInputText()
    }

    private fun saveInputText() {
        val choice = fileDialogs.chooseSave(this, inputEditor.charset) ?: return
        if (!confirmTarget(choice.path)) return
        val text = inputEditor.text
        writeInBackground(choice.path, choice.charset) { TabFileIo.save(utilityId, choice.path, text, choice.charset) }
    }

    private fun saveBinaryInput(input: BinaryInput) {
        val extension = input.fileName.substringAfterLast('.', "").ifEmpty { OutputKinds.DEFAULT_BINARY_EXTENSION }
        val path = fileDialogs.chooseSaveBinary(this, input.fileName, extension) ?: return
        if (!confirmTarget(path)) return
        val bytes = input.bytes
        writeInBackground(path, inputEditor.charset) { TabFileIo.saveBytes(utilityId, path, bytes) }
    }

    fun clearInput() {
        if (closed || !acceptsInput) return
        loadedFileName = null
        if (binaryInput != null) clearBinary()
        setInputText("")
        optionForm.state.beginValidation()
        scheduleValidation()
        contentChanged()
        publishSummary()
    }

    fun useOutputAsInput() {
        if (closed || !acceptsInput) return
        val result = currentResult ?: return
        if (!canUseOutputAsInput) return
        if (result.outputKind == OutputKind.BINARY) {
            val name = OutputArea.suggestedName(inputFileName(), utilityId, OutputArea.extensionOf(result))
            loadBinary(BinaryInput(name, result.output))
        } else {
            if (binaryInput != null) clearBinary()
            loadedFileName = null
            setInputText(outputEditor.text)
        }
        applyReverse()
        optionForm.state.beginValidation()
        scheduleValidation()
        contentChanged()
        publishSummary()
        run()
        autoRunController.cancelPending()
    }

    private fun applyReverse() {
        val rule = descriptor.reverse ?: return
        val mapped = optionForm.state.values[rule.optionKey]?.let(rule.mapping::get) ?: return
        optionForm.setValues(optionForm.state.values + (rule.optionKey to mapped))
        tab.options = optionForm.state.values
        updateRunState()
    }

    private fun configureEditors() {
        if (acceptsInput && dedicatedPanel == null) {
            outputEditor.addToolbarAction(useOutputAction, ActionIcons.OUTPUT_TO_INPUT)
        }
        outputEditor.copiedListener = ::reportCopied
        binaryOutput.hexEditor.copiedListener = ::reportCopied
        inputEditor.clipboardSource = clipboardSource
        secondaryEditor?.clipboardSource = clipboardSource
        inputEditor.clearHandler = { clearInput() }
        inputEditor.loadExampleHandler = { loadExample() }
    }

    private fun reportDetailsCopied(message: String) {
        infoLabel.text = message
        statusBar?.notify(message)
    }

    private fun reportCopied(characters: Long) {
        val message = StatusBarText.copied(characters)
        infoLabel.text = message
        statusBar?.notify(message)
    }

    private fun saveText() {
        val choice = fileDialogs.chooseSave(this, outputEditor.charset) ?: return
        if (!confirmTarget(choice.path)) return
        val text = outputEditor.text
        writeInBackground(choice.path, choice.charset) { TabFileIo.save(utilityId, choice.path, text, choice.charset) }
    }

    private fun saveBinary(result: UtilityResult) {
        val extension = OutputArea.extensionOf(result)
        val name = OutputArea.suggestedName(inputFileName(), utilityId, extension)
        val path = fileDialogs.chooseSaveBinary(this, name, extension) ?: return
        if (!confirmTarget(path)) return
        val bytes = result.output
        writeInBackground(path, inputEditor.charset) { TabFileIo.saveBytes(utilityId, path, bytes) }
    }

    private fun confirmTarget(path: Path): Boolean =
        !Files.exists(path) || fileDialogs.confirmOverwrite(this, TabFileIo.nameOf(path))

    private fun writeInBackground(path: Path, charset: Charset, save: () -> FileSaveResult) {
        val worker = object : SwingWorker<FileSaveResult, Unit>() {
            override fun doInBackground(): FileSaveResult {
                val result = save()
                if (result is FileSaveResult.Saved) record(path, charset)
                return result
            }

            override fun done() {
                applySave(resultOf(this) { TabFileIo.writeFailure(utilityId, path, it) })
            }
        }
        worker.execute()
    }

    private fun applySave(result: FileSaveResult) {
        if (closed) return
        when (result) {
            is FileSaveResult.Saved -> {
                noticePanel.dismiss()
                infoLabel.text = Messages.text("tab.file.saved", TabFileIo.nameOf(result.path))
            }
            is FileSaveResult.Failed -> {
                AppLogger.warn(result.logLine)
                noticePanel.showNotice(result.notice)
            }
        }
    }

    private fun record(path: Path, charset: Charset) {
        val store = recentFiles ?: return
        try {
            store.record(path.toAbsolutePath().toString(), charset.name())
        } catch (failure: RuntimeException) {
            AppLogger.warn("utility=$utilityId error=${failure.javaClass.name} stage=recent-files")
        }
    }

    private fun <T> resultOf(worker: SwingWorker<T, Unit>, failed: (Throwable) -> T): T =
        try {
            worker.get()
        } catch (failure: ExecutionException) {
            failed(failure.cause ?: failure)
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            failed(failure)
        } catch (failure: RuntimeException) {
            failed(failure)
        }

    private fun loadMode(): FileLoadMode? =
        DropSettings.forLimits(utilityId, inputKind, executor.limitsFor(tab.utility)).fileMode

    private fun publishEditorContext(status: EditorStatus) {
        val bar = statusBar ?: return
        bar.setEditorContext(
            status.caret.line,
            status.caret.column,
            status.caret.selectedChars.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
            status.charset.name(),
            status.lineEnding
        )
    }

    private fun confirmLargeInput(inputBytes: Long, limitBytes: Long): Boolean =
        DialogSupport.confirm(
            this,
            Messages.text("tab.confirm.large.message", DropNotices.formatSize(inputBytes), DropNotices.formatSize(limitBytes)),
            Messages.text("tab.confirm.large.title"),
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE
        ) == JOptionPane.YES_OPTION

    private fun tabAction(key: String, block: () -> Unit): Action = object : AbstractAction(Messages.text(key)) {
        override fun actionPerformed(event: ActionEvent?) = block()
    }

    private fun charsetOrNull(name: String): Charset? =
        try {
            Charset.forName(name)
        } catch (failure: IllegalCharsetNameException) {
            null
        } catch (failure: UnsupportedCharsetException) {
            null
        }

    private inner class RunViewAdapter : TabRunView {
        override fun runStarted() {
            verdictBanner.showVerdict(null)
            warningStrip.showWarnings(emptyList())
            updateRunState()
        }

        override fun runFinished() {
            updateRunState()
            if (OneShotOptions.keys(descriptor).isNotEmpty()) scheduleValidation()
            autoRunController.runFinished()
            if (manualRunPending) {
                manualRunPending = false
                SwingUtilities.invokeLater { run() }
            }
        }

        override fun showAutoRunFailure(failure: OutcomeView.Failure) {
            noticePanel.showNotice(failure.notice)
            if (failure.findings.isNotEmpty()) {
                optionForm.markFindings(failure.findings)
                updateRunState()
            }
        }

        override fun showResult(result: UtilityResult) = this@UtilityTabView.showResult(result)

        override fun showFailure(failure: OutcomeView.Failure) = this@UtilityTabView.showFailure(failure)

        override fun clearFailure() = noticePanel.dismiss()

        override fun restoreEntry(entry: HistoryEntry) = applyRestore(entry)

        override fun statusChanged(status: ApplicationStatus) {
            statusBar?.setStatus(status)
            recordLastRun(status)
        }

        override fun confirmLargeInput(inputBytes: Long, limitBytes: Long): Boolean =
            this@UtilityTabView.confirmLargeInput(inputBytes, limitBytes)
    }

    private inner class AutoRunViewHost : AutoRunHost {
        override val autoRunEnabled: Boolean
            get() = !closed && tab.autoRun

        override val runnable: Boolean
            get() = runAction.isEnabled && hasRunnableInput()

        override val running: Boolean
            get() = controller.running

        override val optionValues: Map<String, String>
            get() = optionForm.state.requestValues

        override fun startAutoRun(): Boolean = startRun(true)

        override fun cancelRun() = controller.cancel()
    }

    private fun applyPreset(application: PresetApplication) {
        if (closed) return
        val action = descriptor.actionOption
        val current = action?.let { optionForm.state.value(it) }
        val inUse = inputEditor.text.isNotEmpty() || optionForm.state.values != OptionValidator.resolve(descriptor.options, emptyMap())
        val options = if (action != null && current != null && inUse) application.options + (action to current) else application.options
        optionForm.setValues(options)
        tab.options = optionForm.state.values
        application.inputText?.let { text ->
            loadedFileName = null
            clearBinary()
            setInputText(text)
        }
        application.secondaryText?.let(::setSecondaryText)
        application.charset?.let(::charsetOrNull)?.let { charset ->
            if (inputEditor.charset != charset) inputEditor.reencode(charset)
        }
        tab.charset = inputEditor.charset.name()
        noticePanel.dismiss()
        updateRunState()
        scheduleValidation()
        publishSummary()
        autoRunController.changed()
    }

    private inner class ViewPresetTarget : PresetTarget {
        override val descriptor: UtilityDescriptor
            get() = this@UtilityTabView.descriptor

        override val titleRenamed: Boolean
            get() = tab.titleRenamed

        override fun readFields(): PresetFields =
            PresetFields(optionForm.state.values, inputEditor.text, secondaryEditor?.text, inputEditor.charset.name())

        override fun applyFields(application: PresetApplication) = applyPreset(application)

        override fun presetApplied(presetId: UUID) {
            tab.presetId = presetId
        }
    }

    private inner class PrimaryDropSink : DropInputSink {
        override fun onText(text: String) {
            clearBinary()
            loadedFileName = null
            inputEditor.text = text
        }

        override fun onBinary(bytes: ByteArray, fileName: String) = setBinary(BinaryInput(fileName, bytes))

        override fun onReport(message: String) {
            infoLabel.text = message
        }
    }

    private inner class SecondaryDropSink(private val editor: RichEditor) : DropInputSink {
        override fun onText(text: String) {
            editor.text = text
        }

        override fun onBinary(bytes: ByteArray, fileName: String) {
            editor.loadBytes(bytes, editor.charset)
        }

        override fun onReport(message: String) {
            infoLabel.text = message
        }
    }

    private companion object {
        const val RUN_KEY = "dev-utils.tab.run"
        const val HELP_KEY = "dev-utils.tab.help"
        const val SPLIT_WEIGHT = 0.45
        const val HALF = 0.5
        const val BANNER_GAP = 4
        const val MIN_EDITOR_WIDTH = 320
        const val MIN_EDITOR_HEIGHT = 120
        const val MIN_INPUT_WIDTH = 200
        const val FORM_SCROLL_UNIT = 16
    }
}
