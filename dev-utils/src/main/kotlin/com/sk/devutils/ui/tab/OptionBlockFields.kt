package com.sk.devutils.ui.tab

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.util.spi.FileLoad
import com.sk.devutils.util.spi.UtilityOption
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.Action
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea

class FieldNotice : JLabel() {
    init {
        isVisible = false
    }

    fun report(message: String) {
        text = "<html>" + OptionForm.escape(message) + "</html>"
        foreground = OptionForm.errorColor()
        getAccessibleContext().accessibleName = message
        isVisible = true
    }

    fun clear() {
        text = ""
        getAccessibleContext().accessibleName = null
        isVisible = false
    }
}

class TextBlockField(
    val option: UtilityOption.TextField,
    val area: JTextArea,
    private val support: OptionFieldSupport
) : JPanel(BorderLayout()) {
    val scrollPane = JScrollPane(area)
    val loadButton = JButton(Messages.text("option.file.load"))
    val notice = FieldNotice()

    init {
        isOpaque = false
        loadButton.toolTipText = Messages.text("option.file.load.tooltip")
        loadButton.accessibleContext.accessibleName = Messages.text("option.file.load.accessible", option.label)
        ActionButtons.configure(loadButton, ActionIcons.OPEN)
        loadButton.addActionListener { loadFromFile() }
        val actions = JPanel(FlowLayout(FlowLayout.LEADING, 0, 0)).apply {
            isOpaque = false
            add(loadButton)
        }
        val south = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(actions, BorderLayout.NORTH)
            add(notice, BorderLayout.SOUTH)
        }
        add(scrollPane, BorderLayout.CENTER)
        add(south, BorderLayout.SOUTH)
    }

    fun loadFromFile() {
        when (val content = support.load(this, option.fileLoad) ?: return) {
            is OptionFileContent.Loaded -> {
                notice.clear()
                area.text = content.text
                area.caretPosition = 0
            }
            is OptionFileContent.Rejected -> notice.report(content.message)
            OptionFileContent.Cancelled -> Unit
        }
        revalidate()
    }
}

class SecretBlockField(
    val option: UtilityOption.TextField,
    private val support: OptionFieldSupport,
    private val valuesProvider: () -> Map<String, String> = { emptyMap() },
    private val onChange: (String) -> Unit
) : JPanel(BorderLayout()) {
    private var current = ""

    val summaryLabel = JLabel()
    val editButton = button("option.secret.edit") { edit() }
    val loadButton = button("option.file.load") { loadFromFile() }
    val pasteButton = button("option.secret.paste") { paste() }
    val clearButton = button("option.secret.clear") { clear() }
    val notice = FieldNotice()
    val extraButtons: List<JButton>

    var loading: Boolean = false
        private set

    val text: String
        get() = current

    init {
        isOpaque = false
        extraButtons = support.secretActions(this).map(::actionButton)
        val buttons = JPanel(WrapLayout(FlowLayout.LEADING, BUTTON_GAP, BUTTON_ROW_GAP)).apply {
            isOpaque = false
            add(editButton)
            add(loadButton)
            add(pasteButton)
            add(clearButton)
            extraButtons.forEach { add(it) }
        }
        add(summaryLabel, BorderLayout.NORTH)
        add(buttons, BorderLayout.CENTER)
        add(notice, BorderLayout.SOUTH)
        refresh()
    }

    fun setText(value: String) {
        current = value
        refresh()
    }

    fun replaceText(value: String) {
        notice.clear()
        if (value == current) return
        current = value
        refresh()
        onChange(value)
    }

    fun showNotice(message: String) {
        notice.report(message)
        revalidate()
    }

    fun edit() {
        val title = Messages.text("option.secret.edit.title", option.label)
        val edited = support.secretEditor.edit(this, title, current) ?: return
        replaceText(edited)
    }

    fun formValues(): Map<String, String> = valuesProvider()

    fun loadFromFile() {
        if (loading) return
        val mode = if (option.fileLoad == FileLoad.NONE) FileLoad.TEXT else option.fileLoad
        val path = support.choose(this) ?: return
        val reader = support.readerFor(mode)
        setLoading(true)
        support.background.run({ reader.read(path) }) { outcome ->
            setLoading(false)
            val content = outcome.getOrElse { failure ->
                AppLogger.warn("error=${failure.javaClass.name} stage=option-file-load")
                OptionFileContent.Rejected(Messages.text("option.file.failed", TabFileIo.nameOf(path)))
            }
            when (content) {
                is OptionFileContent.Loaded -> replaceText(content.text)
                is OptionFileContent.Rejected -> showNotice(content.message)
                OptionFileContent.Cancelled -> Unit
            }
        }
    }

    private fun setLoading(value: Boolean) {
        loading = value
        loadButton.isEnabled = !value
    }

    private fun actionButton(action: Action): JButton = JButton(action).apply {
        (action.getValue(ACCESSIBLE_NAME) as? String)?.let { accessibleContext.accessibleName = it }
        ActionButtons.configure(this, ActionIcons.GENERATE)
    }

    fun paste() {
        val pasted = ClipboardTextReader.read(support.clipboard)
        if (pasted.isNullOrEmpty()) showNotice(Messages.text("option.secret.paste.empty")) else replaceText(pasted)
    }

    fun clear() {
        replaceText("")
    }

    private fun refresh() {
        val summary = KeySummary.describe(current)
        summaryLabel.text = summary
        summaryLabel.accessibleContext.accessibleName = Messages.text("option.secret.summary.accessible", option.label, summary)
        clearButton.isEnabled = current.isNotEmpty()
        revalidate()
        repaint()
    }

    private fun button(key: String, action: () -> Unit): JButton = JButton(Messages.text(key)).apply {
        toolTipText = Messages.text("$key.tooltip")
        accessibleContext.accessibleName = Messages.text("$key.accessible", option.label)
        ActionButtons.configure(this, when (key) {
            "option.secret.edit" -> ActionIcons.RENAME
            "option.file.load" -> ActionIcons.OPEN
            "option.secret.paste" -> ActionIcons.PASTE
            else -> ActionIcons.CLEAR
        })
        addActionListener { action() }
    }

    companion object {
        const val ACCESSIBLE_NAME = "SecretBlockField.accessibleName"
        private const val BUTTON_GAP = 4
        private const val BUTTON_ROW_GAP = 2
    }
}
