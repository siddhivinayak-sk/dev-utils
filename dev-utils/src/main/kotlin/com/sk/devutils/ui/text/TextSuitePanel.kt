package com.sk.devutils.ui.text

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.diff.DiffViewer
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.util.inspect.RegexCancelledException
import com.sk.devutils.util.inspect.RegexGuard
import com.sk.devutils.util.inspect.RegexTimeoutException
import com.sk.devutils.util.text.MenuSectionKind
import com.sk.devutils.util.text.ParameterizedTextAction
import com.sk.devutils.util.text.SearchMatch
import com.sk.devutils.util.text.SearchMode
import com.sk.devutils.util.text.SearchSpec
import com.sk.devutils.util.text.TextAction
import com.sk.devutils.util.text.TextActionGroup
import com.sk.devutils.util.text.TextActionFavoritesStore
import com.sk.devutils.util.text.TextActionMenu
import com.sk.devutils.util.text.TextActionRecentStore
import com.sk.devutils.util.text.TextBackgroundJob
import com.sk.devutils.util.text.TextBackgroundRunner
import com.sk.devutils.util.text.TextLineEndings
import com.sk.devutils.util.text.TextParameterKind
import com.sk.devutils.util.text.TextRunOutcome
import com.sk.devutils.util.text.TextScope
import com.sk.devutils.util.text.TextSearch
import com.sk.devutils.util.text.TextSuiteRun
import com.sk.devutils.util.text.TextSuiteSession
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.util.regex.PatternSyntaxException
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTabbedPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class TextSuitePanel(
    private val session: TextSuiteSession,
    private val favorites: TextActionFavoritesStore? = null,
    recents: TextActionRecentStore? = null,
    private val background: TextBackgroundRunner = TextBackgroundRunner()
) : JPanel(BorderLayout()), AutoCloseable {

    private sealed interface Entry {
        data class Header(val title: String) : Entry
        data class Item(val action: TextAction) : Entry
    }

    private val catalog = session.catalog
    private val menu = TextActionMenu(
        catalog,
        { favorites?.favorites().orEmpty() },
        { recents?.entries().orEmpty() }
    )
    private val filterField = JTextField()
    private val listModel = DefaultListModel<Entry>()
    private val list = JList(listModel)
    private val conflictLabel = JLabel(" ")
    private val scopeLabel = JLabel(" ")
    private val lineEndingLabel = JLabel(" ")
    private val summaryLabel = JLabel(" ")
    private val parameterPanel = JPanel(GridBagLayout())
    private val input = JTextArea()
    private val output = JTextArea()
    private val resultTabs = JTabbedPane()
    private val caseOutputs = LinkedHashMap<JComponent, String>()
    private var caseInput: String? = null
    private val runButton = JButton(Messages.text("textsuite.run"))
    private val allCaseButton = JButton(Messages.text("textsuite.case.all"))
    private val replaceButton = JButton(Messages.text("textsuite.replace"))
    private val undoButton = JButton(Messages.text("textsuite.undo"))
    private val cancelButton = JButton(Messages.text("textsuite.cancel"))
    private val favoriteButton = JButton(Messages.text("textsuite.favorite"))
    private val previewCheck = JCheckBox(Messages.text("textsuite.preview"))
    private val confirmWholeCheck = JCheckBox(Messages.text("textsuite.confirmWhole"), true)
    private val findField = JTextField(FIND_COLUMNS)
    private val replaceField = JTextField(FIND_COLUMNS)
    private val modeCombo = JComboBox(SearchMode.entries.map { it.key }.toTypedArray())
    private val matchCaseCheck = JCheckBox(Messages.text("textsuite.matchCase"))
    private val wholeWordCheck = JCheckBox(Messages.text("textsuite.wholeWord"))
    private val dotAllCheck = JCheckBox(Messages.text("textsuite.dotAll"))
    private val wrapCheck = JCheckBox(Messages.text("textsuite.wrap"), true)
    private val findAllButton = JButton(Messages.text("textsuite.findAll"))
    private val replaceAllButton = JButton(Messages.text("textsuite.replaceAll"))
    private val matchModel = DefaultListModel<SearchMatch>()
    private val matchList = JList(matchModel)
    private val matchCount = JLabel(" ")
    private val parameterReaders = LinkedHashMap<String, () -> String>()
    private val shortcutKeys = ArrayList<String>()
    private var selectedAction: TextAction? = null
    private var pendingOutput: String? = null
    private var activeJob: TextBackgroundJob<*>? = null
    private var updatingList = false
    private val filterTimer = Timer(FILTER_DELAY_MS) { rebuildList() }

    init {
        ActionButtons.configure(runButton, ActionIcons.RUN, primary = true)
        ActionButtons.configure(allCaseButton, ActionIcons.FORMAT, primary = true)
        ActionButtons.configure(replaceButton, ActionIcons.SWAP)
        ActionButtons.configure(undoButton, ActionIcons.UNDO)
        ActionButtons.configure(cancelButton, ActionIcons.CANCEL)
        ActionButtons.configure(favoriteButton, ActionIcons.FAVORITE)
        ActionButtons.configure(findAllButton, ActionIcons.FIND, primary = true)
        ActionButtons.configure(replaceAllButton, ActionIcons.REPLACE, primary = true)
        filterField.putClientProperty("JTextField.placeholderText", Messages.text("textsuite.filter"))
        filterField.putClientProperty("JTextField.showClearButton", true)
        filterTimer.isRepeats = false
        input.accessibleContext.accessibleName = Messages.text("textsuite.input")
        output.accessibleContext.accessibleName = Messages.text("textsuite.output")
        output.isEditable = false
        filterField.accessibleContext.accessibleName = Messages.text("textsuite.filter")
        list.accessibleContext.accessibleName = Messages.text("textsuite.menu")
        matchList.accessibleContext.accessibleName = Messages.text("textsuite.matches")
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.cellRenderer = menuRenderer()
        matchList.cellRenderer = matchRenderer()
        modeCombo.selectedItem = SearchMode.NORMAL.key
        cancelButton.isVisible = false
        confirmWholeCheck.isSelected = session.confirmWholeText
        buildLayout()
        wireListeners()
        installKeyboard()
        rebuildList()
        updateScope()
        updateButtons()
        showConflicts()
    }

    val inputText: String get() = input.text

    val outputText: String get() = caseOutputs[resultTabs.selectedComponent] ?: output.text

    val selectedActionId: String? get() = selectedAction?.id?.value

    fun setInput(text: String) {
        input.text = text
        input.caretPosition = 0
        updateScope()
    }

    fun selectAction(action: TextAction) {
        select(action)
        for (index in 0 until listModel.size()) {
            val entry = listModel.get(index)
            if (entry is Entry.Item && entry.action.id == action.id) {
                updatingList = true
                list.selectedIndex = index
                updatingList = false
                break
            }
        }
    }

    fun runSelected() {
        val action = selectedAction ?: return
        execute(action, currentParams())
    }

    fun applyOutput() {
        val produced = selectedPendingOutput() ?: return
        input.text = session.replace(input.text, produced)
        pendingOutput = null
        caseInput = null
        updateScope()
        updateButtons()
    }

    fun undo() {
        val previous = session.undo() ?: return
        input.text = previous
        updateScope()
        updateButtons()
    }

    override fun close() {
        filterTimer.stop()
        activeJob?.cancel()
        background.close()
    }

    private fun buildLayout() {
        val west = JPanel(BorderLayout())
        west.add(filterField, BorderLayout.NORTH)
        west.add(JScrollPane(list), BorderLayout.CENTER)
        west.add(conflictLabel, BorderLayout.SOUTH)
        west.preferredSize = Dimension(MENU_WIDTH, 0)
        val buttons = JPanel(WrapLayout(FlowLayout.LEFT))
        buttons.add(runButton)
        buttons.add(allCaseButton)
        buttons.add(replaceButton)
        buttons.add(undoButton)
        buttons.add(cancelButton)
        buttons.add(favoriteButton)
        buttons.add(previewCheck)
        buttons.add(confirmWholeCheck)
        val status = JPanel(WrapLayout(FlowLayout.LEFT))
        status.add(scopeLabel)
        status.add(lineEndingLabel)
        status.add(summaryLabel)
        val top = JPanel()
        top.layout = javax.swing.BoxLayout(top, javax.swing.BoxLayout.Y_AXIS)
        top.add(status)
        top.add(parameterPanel)
        top.add(buttons)
        top.add(findPanel())
        resultTabs.tabLayoutPolicy = JTabbedPane.SCROLL_TAB_LAYOUT
        resultTabs.accessibleContext.accessibleName = Messages.text("textsuite.output")
        resultTabs.addTab(Messages.text("textsuite.output"), JScrollPane(output))
        val inputPanel = JPanel(BorderLayout())
        inputPanel.add(JLabel(Messages.text("textsuite.input")), BorderLayout.NORTH)
        inputPanel.add(JScrollPane(input), BorderLayout.CENTER)
        val texts = JSplitPane(JSplitPane.VERTICAL_SPLIT, inputPanel, resultTabs)
        texts.resizeWeight = TEXT_SPLIT
        val center = JPanel(BorderLayout())
        center.add(top, BorderLayout.NORTH)
        center.add(texts, BorderLayout.CENTER)
        val results = JPanel(BorderLayout())
        results.add(matchCount, BorderLayout.NORTH)
        results.add(JScrollPane(matchList), BorderLayout.CENTER)
        results.preferredSize = Dimension(0, RESULTS_HEIGHT)
        center.add(results, BorderLayout.SOUTH)
        center.minimumSize = Dimension(MIN_CENTER_WIDTH, 0)
        val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, west, center)
        split.dividerLocation = MENU_WIDTH
        split.isContinuousLayout = true
        add(split, BorderLayout.CENTER)
    }

    private fun findPanel(): JComponent {
        val panel = JPanel(WrapLayout(FlowLayout.LEFT))
        panel.border = BorderFactory.createTitledBorder(Messages.text("textsuite.findReplace"))
        findField.accessibleContext.accessibleName = Messages.text("textsuite.find")
        replaceField.accessibleContext.accessibleName = Messages.text("textsuite.replaceWith")
        panel.add(JLabel(Messages.text("textsuite.find")))
        panel.add(findField)
        panel.add(JLabel(Messages.text("textsuite.replaceWith")))
        panel.add(replaceField)
        panel.add(modeCombo)
        panel.add(matchCaseCheck)
        panel.add(wholeWordCheck)
        panel.add(dotAllCheck)
        panel.add(wrapCheck)
        panel.add(findAllButton)
        panel.add(replaceAllButton)
        return panel
    }

    private fun wireListeners() {
        filterField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = filterTimer.restart()
            override fun removeUpdate(e: DocumentEvent) = filterTimer.restart()
            override fun changedUpdate(e: DocumentEvent) = filterTimer.restart()
        })
        list.addListSelectionListener {
            if (it.valueIsAdjusting || updatingList) return@addListSelectionListener
            (list.selectedValue as? Entry.Item)?.let { item -> select(item.action) }
        }
        list.addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mouseClicked(e: java.awt.event.MouseEvent) {
                if (e.clickCount == 2) runSelected()
            }
        })
        input.addCaretListener { updateScope() }
        input.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = inputChanged()
            override fun removeUpdate(e: DocumentEvent) = inputChanged()
            override fun changedUpdate(e: DocumentEvent) = inputChanged()
        })
        runButton.addActionListener { runSelected() }
        allCaseButton.addActionListener { runAllCaseFormats() }
        resultTabs.addChangeListener { updateButtons() }
        replaceButton.addActionListener { applyOutput() }
        undoButton.addActionListener { undo() }
        cancelButton.addActionListener { activeJob?.cancel() }
        favoriteButton.addActionListener { toggleFavorite() }
        confirmWholeCheck.addActionListener { session.confirmWholeText = confirmWholeCheck.isSelected }
        findAllButton.addActionListener { findAll() }
        replaceAllButton.addActionListener { replaceAll() }
        matchList.addListSelectionListener {
            if (!it.valueIsAdjusting) matchList.selectedValue?.let(::jumpTo)
        }
    }

    private fun installKeyboard() {
        val focus = "textsuite.focusFilter"
        val inputMap = getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_K, KeyEvent.CTRL_DOWN_MASK), focus)
        actionMap.put(focus, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                filterField.requestFocusInWindow()
                filterField.selectAll()
            }
        })
        bind(filterField, KeyEvent.VK_DOWN, "textsuite.down") { move(1) }
        bind(filterField, KeyEvent.VK_UP, "textsuite.up") { move(-1) }
        bind(filterField, KeyEvent.VK_ENTER, "textsuite.enter") { runSelected() }
        bind(filterField, KeyEvent.VK_ESCAPE, "textsuite.escape") {
            if (filterField.text.isNotEmpty()) filterField.text = "" else input.requestFocusInWindow()
        }
        bind(list, KeyEvent.VK_ENTER, "textsuite.listEnter") { runSelected() }
        bind(list, KeyEvent.VK_ESCAPE, "textsuite.listEscape") { input.requestFocusInWindow() }
        val conflicting = menu.shortcutConflicts().keys
        for (action in catalog.actions()) {
            val shortcut = action.shortcut ?: continue
            if (shortcut in conflicting) continue
            val stroke = keyStrokeOf(shortcut) ?: continue
            val key = "textsuite.run.${action.id.value}"
            shortcutKeys += key
            inputMap.put(stroke, key)
            actionMap.put(key, object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent) {
                    selectAction(action)
                    runSelected()
                }
            })
        }
    }

    private fun bind(component: JComponent, code: Int, name: String, block: () -> Unit) {
        component.inputMap.put(KeyStroke.getKeyStroke(code, 0), name)
        component.actionMap.put(name, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = block()
        })
    }

    private fun move(delta: Int) {
        var index = list.selectedIndex
        do {
            index += delta
        } while (index in 0 until listModel.size() && listModel.get(index) !is Entry.Item)
        if (index in 0 until listModel.size()) {
            list.selectedIndex = index
            list.ensureIndexIsVisible(index)
        }
    }

    private fun showConflicts() {
        val conflicts = menu.describeConflicts()
        conflictLabel.text = if (conflicts.isEmpty()) " " else Messages.text("textsuite.conflicts", conflicts.joinToString("; "))
    }

    private fun rebuildList() {
        val previous = selectedAction?.id
        updatingList = true
        listModel.clear()
        for (section in menu.sections(filterField.text)) {
            if (section.actions.isEmpty()) continue
            listModel.addElement(Entry.Header(section.title))
            section.actions.forEach { listModel.addElement(Entry.Item(it)) }
        }
        val restore = (0 until listModel.size()).firstOrNull {
            (listModel.get(it) as? Entry.Item)?.action?.id == previous
        } ?: (0 until listModel.size()).firstOrNull {
            listModel.get(it) is Entry.Item && filterField.text.isNotBlank()
        }
        if (restore != null) list.selectedIndex = restore
        updatingList = false
        if (restore != null && selectedAction == null) (listModel.get(restore) as? Entry.Item)?.let { select(it.action) }
    }

    private fun select(action: TextAction) {
        selectedAction = action
        parameterPanel.removeAll()
        parameterReaders.clear()
        val declared = (action as? ParameterizedTextAction)?.parameters.orEmpty()
        var row = 0
        for (parameter in declared) {
            val reader: () -> String
            val field: JComponent = when {
                parameter.kind == TextParameterKind.CHOICE && parameter.choices.isNotEmpty() -> {
                    val combo = JComboBox(parameter.choices.toTypedArray())
                    combo.selectedItem = parameter.default
                    reader = { combo.selectedItem?.toString().orEmpty() }
                    combo
                }
                else -> {
                    val text = JTextField(parameter.default, PARAM_COLUMNS)
                    reader = { text.text }
                    text
                }
            }
            field.accessibleContext.accessibleName = parameter.label
            parameterReaders[parameter.key] = reader
            parameterPanel.add(JLabel(parameter.label), constraints(0, row, 0.0))
            parameterPanel.add(field, constraints(1, row, 1.0))
            row++
        }
        parameterPanel.revalidate()
        parameterPanel.repaint()
        setFavoriteLabel(Messages.text(
            if (favorites?.isFavorite(action.id) == true) "textsuite.unfavorite" else "textsuite.favorite"
        ))
        updateScope()
        updateButtons()
    }

    private fun constraints(x: Int, y: Int, weight: Double): GridBagConstraints {
        val c = GridBagConstraints()
        c.gridx = x
        c.gridy = y
        c.weightx = weight
        c.fill = GridBagConstraints.HORIZONTAL
        c.insets = Insets(1, 2, 1, 2)
        return c
    }

    private fun currentParams(): Map<String, String> = parameterReaders.mapValues { it.value() }

    private fun selectionRange(): IntRange? {
        val start = input.selectionStart
        val end = input.selectionEnd
        return if (end > start) start..<end else null
    }

    private fun updateScope() {
        val scope = session.scopeOf(input.text, selectionRange())
        scopeLabel.text = Messages.text(
            "textsuite.scope",
            Messages.text(if (scope == TextScope.SELECTION) "textsuite.scope.selection" else "textsuite.scope.whole")
        )
        val ending = TextLineEndings.detect(input.text)
        lineEndingLabel.text = Messages.text("textsuite.lineEnding", ending?.name ?: "LF")
    }

    private fun updateButtons() {
        runButton.isEnabled = selectedAction != null && activeJob == null
        allCaseButton.isEnabled = activeJob == null
        replaceButton.isEnabled = selectedPendingOutput() != null
        undoButton.isEnabled = session.history.canUndo
        cancelButton.isVisible = activeJob != null
        favoriteButton.isEnabled = selectedAction != null && favorites != null
    }

    private fun inputChanged() {
        updateScope()
        updateButtons()
    }

    private fun selectedPendingOutput(): String? {
        val selected = caseOutputs[resultTabs.selectedComponent]
        return if (selected != null) selected.takeIf { input.text == caseInput } else pendingOutput
    }

    private fun runAllCaseFormats() {
        if (activeJob != null) return
        val text = input.text
        val actions = catalog.byGroup(TextActionGroup.CASE)
        if (actions.isEmpty()) return
        if (session.runner.needsSizeConfirmation(text)) {
            val warning = session.runner.run(actions.first(), text) as TextRunOutcome.SizeConfirmationRequired
            if (!confirm(Messages.text("textsuite.confirm.large", warning.inputBytes, warning.limitBytes))) return
        }
        val job = background.submit { token ->
            val results = ArrayList<Pair<TextAction, TextRunOutcome>>()
            for (action in actions) {
                val outcome = session.runner.run(action, text, sizeConfirmed = true, cancellation = token)
                results += action to outcome
                if (outcome !is TextRunOutcome.Completed || token.cancelled) break
            }
            results
        }
        activeJob = job
        summaryLabel.text = Messages.text("textsuite.running")
        updateButtons()
        job.future.whenComplete { results, failure ->
            SwingUtilities.invokeLater {
                activeJob = null
                val failed = results?.firstOrNull { it.second !is TextRunOutcome.Completed }
                when {
                    failure != null -> summaryLabel.text = failure.cause?.message ?: failure.message.orEmpty()
                    job.state == com.sk.devutils.util.text.TextJobState.CANCELLED -> summaryLabel.text = Messages.text("textsuite.cancelled")
                    failed != null -> finish(failed.first, failed.second)
                    results != null -> showCaseResults(text, results)
                }
                updateButtons()
            }
        }
    }

    private fun showCaseResults(text: String, results: List<Pair<TextAction, TextRunOutcome>>) {
        caseOutputs.clear()
        while (resultTabs.tabCount > 1) resultTabs.removeTabAt(1)
        caseInput = text
        results.forEach { (action, outcome) ->
            val value = (outcome as TextRunOutcome.Completed).output
            val area = JTextArea(value).also {
                it.isEditable = false
                it.caretPosition = 0
                it.accessibleContext.accessibleName = action.name
            }
            val scroll = JScrollPane(area)
            caseOutputs[scroll] = value
            resultTabs.addTab(action.name, scroll)
        }
        if (resultTabs.tabCount > 1) resultTabs.selectedIndex = 1
        summaryLabel.text = Messages.text("textsuite.case.complete", results.size)
    }

    private fun toggleFavorite() {
        val action = selectedAction ?: return
        val store = favorites ?: return
        store.setFavorite(action.id, !store.isFavorite(action.id))
        setFavoriteLabel(Messages.text(if (store.isFavorite(action.id)) "textsuite.unfavorite" else "textsuite.favorite"))
        rebuildList()
    }

    private fun setFavoriteLabel(label: String) {
        favoriteButton.accessibleContext.accessibleName = label
        favoriteButton.toolTipText = label
    }

    private fun execute(action: TextAction, params: Map<String, String>) {
        val text = input.text
        val selection = selectionRange()
        var wholeConfirmed = false
        var sizeConfirmed = false
        while (true) {
            val result = session.run(action, text, selection, params, sizeConfirmed, wholeConfirmed)
            when (result) {
                is TextSuiteRun.WholeTextConfirmationRequired -> {
                    if (!confirm(Messages.text("textsuite.confirm.whole", action.name))) return
                    wholeConfirmed = true
                }
                is TextSuiteRun.Outcome -> {
                    val outcome = result.outcome
                    if (outcome is TextRunOutcome.SizeConfirmationRequired) {
                        if (!confirm(Messages.text("textsuite.confirm.large", outcome.inputBytes, outcome.limitBytes))) return
                        runInBackground(action, text, selection, params)
                        return
                    }
                    finish(action, outcome)
                    return
                }
            }
        }
    }

    private fun runInBackground(action: TextAction, text: String, selection: IntRange?, params: Map<String, String>) {
        val job = background.submit { token ->
            session.run(action, text, selection, params, sizeConfirmed = true, wholeTextConfirmed = true, cancellation = token)
        }
        activeJob = job
        summaryLabel.text = Messages.text("textsuite.running")
        updateButtons()
        job.future.whenComplete { value, failure ->
            SwingUtilities.invokeLater {
                activeJob = null
                if (failure != null || value !is TextSuiteRun.Outcome) {
                    summaryLabel.text = failure?.cause?.message ?: failure?.message ?: Messages.text("textsuite.cancelled")
                } else {
                    finish(action, value.outcome)
                }
                updateButtons()
            }
        }
    }

    private fun finish(action: TextAction, outcome: TextRunOutcome) {
        when (outcome) {
            is TextRunOutcome.Completed -> {
                session.recordUse(action)
                output.text = outcome.output
                output.caretPosition = 0
                resultTabs.selectedIndex = 0
                scopeLabel.text = Messages.text(
                    "textsuite.scope",
                    Messages.text(
                        if (outcome.scope == TextScope.SELECTION) "textsuite.scope.selection" else "textsuite.scope.whole"
                    )
                )
                lineEndingLabel.text = Messages.text("textsuite.lineEnding", outcome.lineEnding.name)
                summaryLabel.text = Messages.text(
                    "textsuite.summary", outcome.result.changedLines, outcome.result.changedChars
                )
                pendingOutput = outcome.output
                if (previewCheck.isSelected) previewThenApply(outcome.output) else updateButtons()
                rebuildList()
            }
            is TextRunOutcome.InvalidRegex ->
                summaryLabel.text = Messages.text("textsuite.error.regex", outcome.message, outcome.index)
            is TextRunOutcome.InvalidInput ->
                summaryLabel.text = outcome.message + (outcome.position?.let { " ($it)" } ?: "")
            is TextRunOutcome.TimedOut -> summaryLabel.text = Messages.text("textsuite.error.timeout", outcome.timeoutMillis)
            TextRunOutcome.Cancelled -> summaryLabel.text = Messages.text("textsuite.cancelled")
            is TextRunOutcome.SizeConfirmationRequired -> summaryLabel.text = Messages.text("textsuite.error.size")
        }
        updateButtons()
    }

    private fun previewThenApply(produced: String) {
        val viewer = DiffViewer()
        viewer.preferredSize = Dimension(PREVIEW_WIDTH, PREVIEW_HEIGHT)
        viewer.compare(input.text, produced)
        val choice = DialogSupport.confirm(
            this, viewer, Messages.text("textsuite.previewTitle"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE
        )
        viewer.close()
        if (choice == JOptionPane.OK_OPTION) applyOutput()
    }

    private fun confirm(message: String): Boolean =
        DialogSupport.confirm(
            this, message, Messages.text("textsuite.confirm.title"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE
        ) == JOptionPane.OK_OPTION

    private fun findParams(): Map<String, String> = mapOf(
        "pattern" to findField.text,
        "replacement" to replaceField.text,
        "mode" to modeCombo.selectedItem.toString(),
        "matchCase" to matchCaseCheck.isSelected.toString(),
        "wholeWord" to wholeWordCheck.isSelected.toString(),
        "dotAll" to dotAllCheck.isSelected.toString(),
        "wrap" to wrapCheck.isSelected.toString()
    )

    private fun replaceAll() {
        val action = catalog.find("search.replace.all") ?: return
        selectedAction = action
        execute(action, findParams())
    }

    private fun findAll() {
        val spec = SearchSpec(
            findField.text,
            SearchMode.fromKey(modeCombo.selectedItem.toString()),
            matchCaseCheck.isSelected,
            wholeWordCheck.isSelected,
            dotAllCheck.isSelected,
            wrapCheck.isSelected
        )
        if (spec.pattern.isEmpty()) {
            summaryLabel.text = Messages.text("textsuite.error.emptyFind")
            return
        }
        val pattern = try {
            spec.compile()
        } catch (failure: PatternSyntaxException) {
            summaryLabel.text = Messages.text("textsuite.error.regex", failure.description, failure.index)
            return
        }
        val text = input.text
        val job = background.submit { token ->
            val guarded = RegexGuard.guard(
                TextLineEndings.normalize(text), RegexGuard.deadlineAfter(session.runner.timeoutMillis), token
            )
            TextSearch.findAll(guarded, pattern)
        }
        activeJob = job
        updateButtons()
        job.future.whenComplete { value, failure ->
            SwingUtilities.invokeLater {
                activeJob = null
                val cause = failure?.cause ?: failure
                when {
                    value != null -> showMatches(value)
                    cause is RegexTimeoutException -> summaryLabel.text = Messages.text("textsuite.error.timeout", cause.message.orEmpty())
                    cause is RegexCancelledException -> summaryLabel.text = Messages.text("textsuite.cancelled")
                    else -> summaryLabel.text = cause?.message.orEmpty()
                }
                updateButtons()
            }
        }
    }

    private fun showMatches(matches: List<SearchMatch>) {
        matchModel.clear()
        matches.forEach(matchModel::addElement)
        matchCount.text = Messages.text("textsuite.matchCount", matches.size)
    }

    private fun jumpTo(match: SearchMatch) {
        val text = input.text
        val start = originalIndex(text, match.start)
        val end = originalIndex(text, match.end)
        input.requestFocusInWindow()
        input.select(start.coerceIn(0, text.length), end.coerceIn(0, text.length))
    }

    private fun originalIndex(text: String, normalized: Int): Int {
        var seen = 0
        var index = 0
        while (index < text.length && seen < normalized) {
            if (text[index] == '\r' && index + 1 < text.length && text[index + 1] == '\n') index++
            index++
            seen++
        }
        return index
    }

    private fun menuRenderer() = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean
        ): java.awt.Component {
            val entry = value as? Entry
            val label = super.getListCellRendererComponent(list, "", index, isSelected && entry is Entry.Item, cellHasFocus)
                as JLabel
            when (entry) {
                is Entry.Header -> {
                    label.text = entry.title
                    label.font = label.font.deriveFont(Font.BOLD)
                }
                is Entry.Item -> {
                    val shortcut = entry.action.shortcut?.let { "  [$it]" }.orEmpty()
                    label.text = "<html>${escape(entry.action.name)}$shortcut<br><small>${escape(entry.action.description)}</small></html>"
                    label.border = BorderFactory.createEmptyBorder(1, ITEM_INDENT, 1, 2)
                }
                null -> Unit
            }
            return label
        }
    }

    private fun matchRenderer() = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean
        ): java.awt.Component {
            val match = value as? SearchMatch
            return super.getListCellRendererComponent(
                list, match?.let { "${it.line}:${it.column}  ${it.lineText}" }.orEmpty(), index, isSelected, cellHasFocus
            )
        }
    }

    private fun escape(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    companion object {
        private const val FILTER_DELAY_MS = 120
        private const val FIND_COLUMNS = 14
        private const val PARAM_COLUMNS = 16
        private const val MENU_WIDTH = 300
        private const val MIN_CENTER_WIDTH = 320
        private const val RESULTS_HEIGHT = 110
        private const val TEXT_SPLIT = 0.5
        private const val PREVIEW_WIDTH = 800
        private const val PREVIEW_HEIGHT = 450
        private const val ITEM_INDENT = 14

        fun keyStrokeOf(shortcut: String): KeyStroke? =
            KeyStroke.getKeyStroke(
                shortcut.split('+').joinToString(" ") { part ->
                    when (val token = part.trim()) {
                        "Ctrl" -> "ctrl"
                        "Shift" -> "shift"
                        "Alt" -> "alt"
                        "Meta" -> "meta"
                        else -> token.uppercase()
                    }
                }
            )
    }
}
