package com.sk.devutils.ui.editor

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.AppFileChooser
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.error.ErrorNotice
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.ui.settings.AppearanceService
import com.sk.devutils.ui.settings.EditorAppearance
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.tab.ClipboardImageReader
import com.sk.devutils.ui.tab.ClipboardSource
import com.sk.devutils.ui.tab.ClipboardTextReader
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.util.format.StructuredOutcome
import com.sk.devutils.util.format.StructuredOutput
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Color
import java.awt.Dialog
import java.awt.Dimension
import java.awt.Frame
import java.awt.HeadlessException
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.ActionEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.io.IOException
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.JButton
import javax.swing.JCheckBoxMenuItem
import javax.swing.JComponent
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JToggleButton
import javax.swing.JToolBar
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.border.EmptyBorder
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.text.AbstractDocument
import javax.swing.text.AttributeSet
import javax.swing.text.BadLocationException
import javax.swing.text.DocumentFilter
import org.fife.rsta.ui.GoToDialog
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea
import org.fife.ui.rsyntaxtextarea.Theme
import org.fife.ui.rtextarea.RTextScrollPane

enum class EditorRole { INPUT, OUTPUT }

class RichEditor(
    val role: EditorRole = EditorRole.INPUT,
    private val appearanceService: AppearanceService? = null,
    initialStyle: SyntaxStyle = SyntaxStyle.NONE,
    private val withExample: Boolean = true
) : JPanel(BorderLayout()), AutoCloseable {

    private val placeholderArea = PlaceholderTextArea(DEFAULT_ROWS, DEFAULT_COLUMNS)
    private var numericDateHover: JwtNumericDateHover? = null
    val textArea: RSyntaxTextArea = placeholderArea
    private val scrollPane = RTextScrollPane(textArea, true)
    private val metricsLabel = JLabel()
    private val messageLabel = JLabel()
    private val charsetBar = LineEndingCharsetBar(::convertLineEndings, ::reencode)
    private val search = EditorFindReplace(textArea, ::showSearchReport)
    private val statusListeners = CopyOnWriteArrayList<(EditorStatus) -> Unit>()
    private val noticeListeners = CopyOnWriteArrayList<(ErrorNotice) -> Unit>()
    private val wrapButton = JToggleButton()
    private val wrapMenuItem = JCheckBoxMenuItem()
    private var appearanceSubscription: AutoCloseable? = null
    private var contentMetrics = ContentMetrics(0, 0, 1)
    private var metricsScheduled = false
    private var currentLineEnding = LineEnding.LF
    private var detectedLineEnding = LineEnding.LF
    private var currentCharset: Charset = Charsets.UTF_8
    private var detectedCharset: Charset = Charsets.UTF_8

    var saveOutputHandler: ((RichEditor) -> Unit)? = null
    var clearHandler: (() -> Unit)? = null
    var loadExampleHandler: (() -> Unit)? = null
    var copiedListener: ((Long) -> Unit)? = null
    var clipboardSource: ClipboardSource = ClipboardImageReader.system
    var clipboardWriter: (String) -> Unit = { text ->
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }

    val findAction: Action = editorAction("editor.action.find") { search.showFind() }
    val replaceAction: Action = editorAction("editor.action.replace") { search.showReplace() }
    val goToLineAction: Action = editorAction("editor.action.goToLine") { showGoToLine() }
    val wordWrapAction: Action = editorAction("editor.action.wordWrap") { wordWrap = !wordWrap }
    val copyOutputAction: Action = editorAction("editor.action.copyOutput") { copyOutput(CopyAsFormat.PLAIN) }
    val saveOutputAction: Action = editorAction("editor.action.saveOutput") { saveOutput() }
    val formatAction: Action = editorAction("editor.action.format") { formatStructured() }
    private val formatButton = JButton(formatAction)
    private val formatMenuItem = JMenuItem(formatAction)
    val clearAction: Action = editorAction("editor.action.clear", ActionIcons.CLEAR, clearTooltipKey()) {
        clearHandler?.invoke() ?: clear()
    }
    val pasteAction: Action = editorAction("editor.action.paste", ActionIcons.PASTE, "editor.action.paste.tooltip") { pasteFromClipboard() }
    val loadExampleAction: Action =
        editorAction("editor.action.loadExample", ActionIcons.EXAMPLE, "editor.action.loadExample.tooltip") {
            loadExampleHandler?.invoke()
        }

    var placeholder: String?
        get() = placeholderArea.placeholder
        set(value) {
            placeholderArea.placeholder = value
        }

    val showingPlaceholder: Boolean
        get() = placeholderArea.showingPlaceholder

    var syntaxStyle: SyntaxStyle = initialStyle
        set(value) {
            field = value
            applySyntaxStyle(value)
            refreshFormatAvailability()
        }

    val formatAvailable: Boolean
        get() = formatButton.isVisible

    var wordWrap: Boolean
        get() = textArea.lineWrap
        set(value) {
            textArea.lineWrap = value
            textArea.wrapStyleWord = true
            wrapButton.isSelected = value
            wrapMenuItem.isSelected = value
        }

    var editable: Boolean
        get() = textArea.isEditable
        set(value) {
            textArea.isEditable = value
            replaceAction.isEnabled = value
            pasteAction.isEnabled = value
        }

    var text: String
        get() = LineEndings.convert(textArea.text, currentLineEnding)
        set(value) = receive(value)

    val lineEnding: LineEnding
        get() = currentLineEnding

    val charset: Charset
        get() = currentCharset

    val status: EditorStatus
        get() = EditorStatus(contentMetrics, caretMetrics(), currentLineEnding, detectedLineEnding, currentCharset, detectedCharset)

    init {
        textArea.accessibleContext.accessibleName =
            Messages.text(if (role == EditorRole.INPUT) "editor.input.accessible" else "editor.output.accessible")
        scrollPane.lineNumbersEnabled = true
        (textArea.document as? AbstractDocument)?.documentFilter = LineBreakFilter()
        textArea.document.addDocumentListener(ContentListener())
        textArea.addCaretListener { publishStatus() }
        applySyntaxStyle(initialStyle)
        editable = role == EditorRole.INPUT
        loadExampleAction.isEnabled = false
        add(buildToolBar(), BorderLayout.NORTH)
        add(scrollPane, BorderLayout.CENTER)
        add(buildFooter(), BorderLayout.SOUTH)
        extendPopupMenu()
        bindKeys()
        wordWrap = false
        if (role == EditorRole.OUTPUT) placeholder = Messages.text("editor.output.placeholder")
        refreshMetrics()
        refreshFormatAvailability()
    }

    fun receive(value: String) {
        detectedLineEnding = LineEndings.detect(value, currentLineEnding)
        currentLineEnding = detectedLineEnding
        detectedCharset = EditorCharsets.likelyFor(value, currentCharset)
        textArea.text = LineEndings.normalize(value)
        textArea.caretPosition = 0
        clearMessage()
        refreshMetrics()
        refreshFormatAvailability()
    }

    fun addToolbarAction(action: Action, icon: String) {
        val toolbar = components.filterIsInstance<JToolBar>().single()
        toolbar.add(ActionButtons.configure(JButton(action), icon))
        toolbar.revalidate()
    }

    fun loadBytes(bytes: ByteArray, charset: Charset? = null) {
        val decoded = EditorCharsets.decode(bytes, charset)
        currentCharset = decoded.charset
        receive(decoded.text)
        detectedCharset = decoded.charset
        publishStatus()
    }

    fun contentBytes(): ByteArray = text.toByteArray(currentCharset)

    fun convertLineEndings(target: LineEnding) {
        currentLineEnding = target
        detectedLineEnding = target
        refreshMetrics()
    }

    fun reencode(target: Charset): Boolean =
        when (val outcome = EditorCharsets.reencode(textArea.text, target)) {
            is ReencodeOutcome.Encoded -> {
                currentCharset = target
                clearMessage()
                refreshMetrics()
                true
            }
            is ReencodeOutcome.Unrepresentable -> {
                reportUnrepresentable(outcome)
                publishStatus()
                false
            }
        }

    fun goToLine(line: Int): Boolean {
        if (line < 1 || line > textArea.lineCount) return false
        val offset = textArea.getLineStartOffset(line - 1)
        textArea.caretPosition = offset
        textArea.modelToView2D(offset)?.bounds?.let { textArea.scrollRectToVisible(it) }
        textArea.requestFocusInWindow()
        return true
    }

    fun clear() {
        textArea.text = ""
        clearMessage()
        refreshFormatAvailability()
    }

    fun formatStructured(): Boolean {
        when (val outcome = StructuredOutput.format(text, syntaxStyle)) {
            null -> return false
            is StructuredOutcome.Invalid -> {
                showMessage(Messages.text("editor.format.invalid", outcome.format.displayName), true)
                return false
            }
            is StructuredOutcome.Formatted -> {
                val lineEnding = currentLineEnding
                receive(outcome.text)
                convertLineEndings(lineEnding)
                return true
            }
        }
    }

    private fun refreshFormatAvailability() {
        val available = role == EditorRole.OUTPUT && textArea.document.length > 0 &&
            StructuredOutput.detect(textArea.text, syntaxStyle) != null
        formatButton.isVisible = available
        formatMenuItem.isVisible = available
        formatAction.isEnabled = available
    }

    fun pasteFromClipboard(): Boolean {
        if (!textArea.isEditable) return false
        val pasted = ClipboardTextReader.read(clipboardSource)
        if (pasted.isNullOrEmpty()) {
            showMessage(Messages.text("editor.paste.empty"), true)
            return false
        }
        textArea.replaceSelection(pasted)
        textArea.requestFocusInWindow()
        clearMessage()
        return true
    }

    fun copyOutput(format: CopyAsFormat) {
        val rendered = format.render(text, currentCharset)
        try {
            clipboardWriter(rendered)
            copiedListener?.invoke(rendered.codePointCount(0, rendered.length).toLong())
        } catch (failure: IllegalStateException) {
            AppLogger.warn("Clipboard unavailable for copy (${failure.javaClass.simpleName})")
        } catch (failure: HeadlessException) {
            AppLogger.warn("Clipboard unavailable for copy (${failure.javaClass.simpleName})")
        }
    }

    fun undo() {
        if (textArea.canUndo()) textArea.undoLastAction()
    }

    fun redo() {
        if (textArea.canRedo()) textArea.redoLastAction()
    }

    fun cut() = textArea.cut()

    fun copy() = textArea.copy()

    fun paste() = textArea.paste()

    fun selectAll() = textArea.selectAll()

    fun addStatusListener(listener: (EditorStatus) -> Unit): AutoCloseable {
        statusListeners.add(listener)
        return AutoCloseable { statusListeners.remove(listener) }
    }

    fun addNoticeListener(listener: (ErrorNotice) -> Unit): AutoCloseable {
        noticeListeners.add(listener)
        return AutoCloseable { noticeListeners.remove(listener) }
    }

    override fun addNotify() {
        super.addNotify()
        subscribeAppearance()
    }

    override fun removeNotify() {
        unsubscribeAppearance()
        search.hide()
        super.removeNotify()
    }

    override fun close() {
        numericDateHover?.close()
        numericDateHover = null
        unsubscribeAppearance()
        search.close()
        statusListeners.clear()
        noticeListeners.clear()
    }

    internal fun enableJwtNumericDateHover() {
        if (numericDateHover == null) numericDateHover = JwtNumericDateHover(placeholderArea)
    }

    private fun applySyntaxStyle(style: SyntaxStyle) {
        textArea.syntaxEditingStyle = EditorSyntax.editingStyle(style)
        textArea.isCodeFoldingEnabled = EditorSyntax.foldingSupported(style)
    }

    private fun subscribeAppearance() {
        val service = appearanceService ?: return
        if (appearanceSubscription != null) return
        applyAppearance(service.editorAppearance())
        appearanceSubscription = service.addEditorListener { appearance ->
            if (SwingUtilities.isEventDispatchThread()) {
                applyAppearance(appearance)
            } else {
                SwingUtilities.invokeLater { applyAppearance(appearance) }
            }
        }
    }

    private fun unsubscribeAppearance() {
        appearanceSubscription?.close()
        appearanceSubscription = null
    }

    private fun applyAppearance(appearance: EditorAppearance) {
        val path = appearance.syntaxScheme.resourcePath
        if (path != null) {
            try {
                RichEditor::class.java.getResourceAsStream(path)?.use { stream ->
                    Theme.load(stream, appearance.font).apply(textArea)
                } ?: AppLogger.warn("Editor syntax scheme ${appearance.syntaxScheme.id} is not bundled")
            } catch (failure: IOException) {
                AppLogger.warn("Editor syntax scheme ${appearance.syntaxScheme.id} could not be loaded")
            }
        }
        textArea.font = appearance.font
        scrollPane.gutter.lineNumberFont = appearance.font
        textArea.revalidate()
        textArea.repaint()
    }

    private fun buildToolBar(): JToolBar {
        val toolBar = JToolBar()
        toolBar.isFloatable = false
        toolBar.isRollover = true
        toolBar.layout = WrapLayout(FlowLayout.LEADING, 0, 0)
        wrapButton.action = wordWrapAction
        ActionButtons.configure(wrapButton, ActionIcons.WORD_WRAP)
        toolBar.add(wrapButton)
        ActionButtons.configure(toolBar.add(findAction), ActionIcons.FIND)
        ActionButtons.configure(toolBar.add(replaceAction), ActionIcons.REPLACE)
        ActionButtons.configure(toolBar.add(goToLineAction), ActionIcons.GO_TO_LINE)
        if (role == EditorRole.INPUT) {
            toolBar.addSeparator()
            addNamed(toolBar, pasteAction)
            addNamed(toolBar, clearAction)
            if (withExample) addNamed(toolBar, loadExampleAction)
        }
        if (role == EditorRole.OUTPUT) {
            formatButton.toolTipText = Messages.text("editor.action.format.tooltip")
            ActionButtons.configure(formatButton, ActionIcons.FORMAT)
            toolBar.add(formatButton)
            toolBar.addSeparator()
            ActionButtons.configure(toolBar.add(copyOutputAction), ActionIcons.COPY)
            toolBar.add(copyAsButton())
            ActionButtons.configure(toolBar.add(saveOutputAction), ActionIcons.SAVE)
            addNamed(toolBar, clearAction)
        }
        return toolBar
    }

    private fun addNamed(toolBar: JToolBar, action: Action) {
        val button = toolBar.add(action)
        button.accessibleContext.accessibleName = action.getValue(Action.NAME) as String
        ActionButtons.configure(button, when (action) {
            pasteAction -> ActionIcons.PASTE
            loadExampleAction -> ActionIcons.EXAMPLE
            else -> ActionIcons.CLEAR
        })
    }

    private fun copyAsButton(): JButton {
        val button = JButton(Messages.text("editor.action.copyAs"))
        ActionButtons.configure(button, ActionIcons.COPY)
        val menu = JPopupMenu()
        copyAsItems().forEach(menu::add)
        button.addActionListener { menu.show(button, 0, button.height) }
        return button
    }

    private fun copyAsItems(): List<JMenuItem> = CopyAsFormat.entries.map { format ->
        JMenuItem(Messages.text(format.messageKey)).apply { addActionListener { copyOutput(format) } }
    }

    private fun buildFooter(): JPanel {
        val footer = JPanel(BorderLayout())
        footer.border = EmptyBorder(FOOTER_INSET, FOOTER_SIDE, FOOTER_INSET, FOOTER_SIDE)
        val metricsRow = JPanel(BorderLayout(FOOTER_SIDE, 0))
        metricsRow.isOpaque = false
        metricsLabel.minimumSize = Dimension(0, 0)
        metricsRow.add(metricsLabel, BorderLayout.CENTER)
        metricsRow.add(charsetBar, BorderLayout.EAST)
        footer.add(metricsRow, BorderLayout.CENTER)
        messageLabel.isVisible = false
        footer.add(messageLabel, BorderLayout.SOUTH)
        return footer
    }

    private fun extendPopupMenu() {
        val popup = textArea.popupMenu ?: JPopupMenu().also { textArea.popupMenu = it }
        popup.addSeparator()
        wrapMenuItem.action = wordWrapAction
        popup.add(wrapMenuItem)
        popup.add(JMenuItem(findAction))
        popup.add(JMenuItem(replaceAction))
        popup.add(JMenuItem(goToLineAction))
        if (role == EditorRole.OUTPUT) {
            popup.add(formatMenuItem)
            popup.addSeparator()
            popup.add(JMenuItem(copyOutputAction))
            val copyAs = JMenu(Messages.text("editor.action.copyAs"))
            copyAsItems().forEach(copyAs::add)
            popup.add(copyAs)
            popup.add(JMenuItem(saveOutputAction))
            popup.add(JMenuItem(clearAction))
        }
    }

    private fun bindKeys() {
        val mask = shortcutMask()
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F, mask), "dev-utils.find", findAction)
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_H, mask), "dev-utils.replace", replaceAction)
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_L, mask), "dev-utils.goToLine", goToLineAction)
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.ALT_DOWN_MASK), "dev-utils.wordWrap", wordWrapAction)
    }

    private fun bind(keyStroke: KeyStroke, name: String, action: Action) {
        textArea.getInputMap(JComponent.WHEN_FOCUSED).put(keyStroke, name)
        textArea.actionMap.put(name, action)
    }

    private fun shortcutMask(): Int =
        try {
            Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
        } catch (headless: HeadlessException) {
            InputEvent.CTRL_DOWN_MASK
        }

    private fun showGoToLine() {
        val dialog = when (val window = SwingUtilities.getWindowAncestor(this)) {
            is Frame -> GoToDialog(window)
            is Dialog -> GoToDialog(window)
            else -> GoToDialog(null as Frame?)
        }
        try {
            dialog.maxLineNumberAllowed = textArea.lineCount
            dialog.errorDialogTitle = Messages.text("editor.goTo.title")
            DialogSupport.prepare(dialog, DialogSupport.windowOf(this))
            dialog.isVisible = true
            val line = dialog.lineNumber
            if (line > 0) goToLine(line)
        } finally {
            dialog.dispose()
        }
    }

    private fun saveOutput() {
        saveOutputHandler?.let { handler ->
            handler(this)
            return
        }
        val chooser = AppFileChooser()
        chooser.dialogTitle = Messages.text("editor.save.title")
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return
        val target = chooser.selectedFile?.toPath() ?: return
        if (Files.exists(target) && !confirmOverwrite(target.fileName.toString())) return
        val outcome = EditorCharsets.reencode(textArea.text, currentCharset)
        if (outcome is ReencodeOutcome.Unrepresentable) {
            reportUnrepresentable(outcome)
            return
        }
        try {
            Files.write(target, contentBytes())
            showMessage(Messages.text("editor.save.done", target.fileName.toString()), false)
        } catch (failure: IOException) {
            AppLogger.warn(RemediationCatalog.failureLogLine(NOTICE_SOURCE_ID, failure, null))
            emitNotice(RemediationCatalog.noticeFor(NOTICE_SOURCE_ID, failure, null))
        }
    }

    private fun confirmOverwrite(name: String): Boolean =
        DialogSupport.confirm(
            this,
            Messages.text("editor.save.overwrite", name),
            Messages.text("editor.save.title"),
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE
        ) == JOptionPane.YES_OPTION

    private fun reportUnrepresentable(outcome: ReencodeOutcome.Unrepresentable) {
        val character = outcome.character
        val described = if (character.display.isEmpty()) {
            character.unicodeName
        } else {
            "\"" + character.display + "\" (" + character.unicodeName + ")"
        }
        val message = Messages.text(
            "error.resource.unrepresentable.message",
            described,
            character.line,
            character.column,
            outcome.target.name()
        )
        val remediation = outcome.suggestion
            ?.let { Messages.text("error.resource.unrepresentable.remediation", it.name()) }
            ?: Messages.text("editor.charset.noCompatible")
        val end = (character.index + Character.charCount(character.codePoint)).coerceAtMost(textArea.document.length)
        textArea.select(character.index, end)
        emitNotice(ErrorNotice(message, remediation, TextPosition(character.line, character.column), FailureKind.RESOURCE))
    }

    private fun emitNotice(notice: ErrorNotice) {
        showMessage(notice.message + " " + notice.remediation, true)
        noticeListeners.forEach { it(notice) }
    }

    private fun showSearchReport(report: SearchReport) = showMessage(report.message, report.error)

    private fun showMessage(message: String, error: Boolean) {
        messageLabel.text = message
        messageLabel.foreground = if (error) errorForeground() else UIManager.getColor("Label.foreground")
        messageLabel.isVisible = message.isNotEmpty()
        revalidate()
    }

    private fun clearMessage() = showMessage("", false)

    private fun errorForeground(): Color =
        UIManager.getColor("Component.error.focusedBorderColor") ?: UIManager.getColor("Actions.Red") ?: FALLBACK_ERROR

    private fun scheduleMetrics() {
        if (metricsScheduled) return
        metricsScheduled = true
        SwingUtilities.invokeLater {
            metricsScheduled = false
            refreshMetrics()
        }
    }

    private fun refreshMetrics() {
        contentMetrics = TextMetrics.measure(textArea.text, currentLineEnding, currentCharset)
        publishStatus()
    }

    private fun publishStatus() {
        val current = status
        val content = Messages.text("editor.metrics.content", current.content.chars, current.content.bytes, current.content.lines)
        val caret = Messages.text("editor.metrics.caret", current.caret.line, current.caret.column)
        val selection = if (current.caret.selectedChars > 0) {
            METRIC_SEPARATOR + Messages.text("editor.metrics.selection", current.caret.selectedChars)
        } else {
            ""
        }
        metricsLabel.text = content + METRIC_SEPARATOR + caret + selection
        charsetBar.display(currentLineEnding, detectedLineEnding, currentCharset, detectedCharset)
        metricsLabel.toolTipText = metricsLabel.text + METRIC_SEPARATOR + charsetBar.detectedText
        statusListeners.forEach { it(current) }
    }

    private fun caretMetrics(): CaretMetrics {
        val caret = textArea.caretPosition
        val selected = textArea.selectedText?.let { TextMetrics.selectedChars(it, currentLineEnding) } ?: 0L
        return try {
            val line = textArea.getLineOfOffset(caret)
            CaretMetrics(line + 1, caret - textArea.getLineStartOffset(line) + 1, selected)
        } catch (failure: BadLocationException) {
            CaretMetrics(1, 1, selected)
        }
    }

    private fun clearTooltipKey(): String =
        if (role == EditorRole.INPUT) "editor.action.clear.tooltip.input" else "editor.action.clear.tooltip.output"

    private fun editorAction(key: String, block: () -> Unit): Action = object : AbstractAction(Messages.text(key)) {
        override fun actionPerformed(event: ActionEvent?) = block()
    }

    private fun editorAction(key: String, icon: String, tooltipKey: String, block: () -> Unit): Action =
        editorAction(key, block).also { action ->
            action.putValue(Action.SMALL_ICON, ActionIcons.icon(icon))
            action.putValue(Action.SHORT_DESCRIPTION, Messages.text(tooltipKey))
        }

    private fun normalizeIncoming(value: String?): String? {
        if (value == null || value.indexOf('\r') < 0) return value
        detectedLineEnding = LineEndings.detect(value, currentLineEnding)
        return LineEndings.normalize(value)
    }

    private inner class LineBreakFilter : DocumentFilter() {
        override fun insertString(bypass: FilterBypass, offset: Int, string: String?, attr: AttributeSet?) {
            super.insertString(bypass, offset, normalizeIncoming(string), attr)
        }

        override fun replace(bypass: FilterBypass, offset: Int, length: Int, text: String?, attrs: AttributeSet?) {
            super.replace(bypass, offset, length, normalizeIncoming(text), attrs)
        }
    }

    private inner class ContentListener : DocumentListener {
        override fun insertUpdate(event: DocumentEvent) = contentChanged()
        override fun removeUpdate(event: DocumentEvent) = contentChanged()
        override fun changedUpdate(event: DocumentEvent) = Unit

        private fun contentChanged() {
            if (placeholderArea.placeholder != null) textArea.repaint()
            scheduleMetrics()
        }
    }

    private companion object {
        const val DEFAULT_ROWS = 12
        const val DEFAULT_COLUMNS = 60
        const val FOOTER_INSET = 2
        const val FOOTER_SIDE = 6
        const val NOTICE_SOURCE_ID = "rich-editor"
        const val METRIC_SEPARATOR = "   "
        val FALLBACK_ERROR = Color(0xC6, 0x28, 0x28)
    }
}
