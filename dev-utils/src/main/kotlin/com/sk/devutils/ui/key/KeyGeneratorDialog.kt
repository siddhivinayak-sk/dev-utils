package com.sk.devutils.ui.key

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.tab.KeySummary
import com.sk.devutils.ui.tab.OptionBackground
import com.sk.devutils.ui.tab.OptionForm
import com.sk.devutils.ui.tab.OptionFormBuilder
import com.sk.devutils.ui.tab.OptionFormState
import com.sk.devutils.util.crypto.KeyFieldContext
import com.sk.devutils.util.crypto.KeyGeneratorTool
import com.sk.devutils.util.crypto.KeyHalf
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dialog
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.WindowConstants

fun interface KeyGeneratorPresenter {
    fun show(parent: Component, context: KeyFieldContext): String?
}

class KeyGeneratorPanel(
    val controller: KeyGeneratorController,
    private val background: OptionBackground = OptionBackground.Worker,
    private val copy: (String) -> Unit = ::copyToSystemClipboard
) : JPanel(BorderLayout(0, GAP)) {
    private val half = controller.context.half
    private var generating = false

    val form: OptionForm = OptionFormBuilder.build(OptionFormState(controller.options), KeyGeneratorTool.ID)
    val introLabel = JLabel(intro())
    val generateButton = button("option.key.generator.generate") { generate() }
    val statusLabel = JLabel(" ")
    val publicLabel = JLabel(Messages.text("option.key.generator.public"))
    val publicArea = JTextArea(PREVIEW_ROWS, PREVIEW_COLUMNS)
    private val publicScroll = JScrollPane(publicArea)
    val copyPublicButton = button("option.key.generator.copyPublic") { generated?.publicText?.let { copied(it, "public") } }
    val copyPrivateButton = button("option.key.generator.copyPrivate") { generated?.privateText?.let { copied(it, "private") } }

    var generated: GeneratedKeyText? = null
        private set

    var stateListener: (() -> Unit)? = null

    val fieldText: String?
        get() = generated?.fieldText(half)

    val pairText: String?
        get() = generated?.pairText

    val hasPublicKey: Boolean
        get() = !controller.keyTypeOf(form.state.values).symmetric

    init {
        ActionButtons.configure(generateButton, ActionIcons.GENERATE, primary = true)
        ActionButtons.configure(copyPublicButton, ActionIcons.COPY_PUBLIC)
        ActionButtons.configure(copyPrivateButton, ActionIcons.COPY_PRIVATE)
        border = BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP)
        publicArea.isEditable = false
        publicArea.lineWrap = true
        publicArea.font = Font(Font.MONOSPACED, Font.PLAIN, publicArea.font.size)
        publicArea.accessibleContext.accessibleName = Messages.text("option.key.generator.public")
        publicLabel.labelFor = publicArea
        statusLabel.accessibleContext.accessibleName = Messages.text("option.key.generator.status.accessible")
        form.addChangeListener { invalidateKey(); refresh() }
        val actions = JPanel(FlowLayout(FlowLayout.LEADING, GAP, 0)).apply {
            add(generateButton)
            add(copyPublicButton)
            add(copyPrivateButton)
        }
        val north = JPanel(BorderLayout(0, GAP)).apply {
            add(introLabel, BorderLayout.NORTH)
            add(form, BorderLayout.CENTER)
            add(actions, BorderLayout.SOUTH)
        }
        val preview = JPanel(BorderLayout(0, GAP)).apply {
            add(statusLabel, BorderLayout.NORTH)
            add(publicLabel, BorderLayout.CENTER)
            add(publicScroll, BorderLayout.SOUTH)
        }
        add(north, BorderLayout.NORTH)
        add(preview, BorderLayout.CENTER)
        refresh()
    }

    fun generate() {
        if (generating) return
        val values = form.state.values
        val findings = controller.validate(values)
        if (findings.isNotEmpty()) {
            form.markFindings(findings)
            report(findings.joinToString(" ") { it.reason }, error = true)
            return
        }
        generating = true
        report(Messages.text("option.key.generator.working"), error = false)
        refresh()
        background.run({ controller.generate(values) }) { outcome ->
            generating = false
            outcome.onSuccess { key ->
                generated = key
                publicArea.text = key.publicText.orEmpty()
                publicArea.caretPosition = 0
                report(Messages.text("option.key.generator.ready", KeySummary.describe(key.fieldText(half))), error = false)
            }
            outcome.onFailure { failure ->
                AppLogger.warn("error=${failure.javaClass.name} stage=key-generator-dialog")
                report(Messages.text("option.key.generator.failed"), error = true)
            }
            refresh()
        }
    }

    private fun invalidateKey() {
        if (generated == null) return
        generated = null
        publicArea.text = ""
        report(" ", error = false)
        refresh()
    }

    private fun copied(text: String, which: String) {
        copy(text)
        report(Messages.text("option.key.generator.copied.$which"), error = false)
    }

    private fun report(message: String, error: Boolean) {
        statusLabel.text = message
        statusLabel.foreground = if (error) OptionForm.errorColor() else UIManager.getColor("Label.foreground")
    }

    private fun refresh() {
        val key = generated
        generateButton.isEnabled = !generating
        copyPublicButton.isEnabled = key?.publicText != null
        copyPrivateButton.isEnabled = key != null
        publicLabel.isVisible = hasPublicKey
        publicArea.isVisible = hasPublicKey
        publicScroll.isVisible = hasPublicKey
        copyPublicButton.isVisible = hasPublicKey
        stateListener?.invoke()
        revalidate()
        repaint()
    }

    private fun intro(): String {
        val algorithm = controller.context.algorithmName
        val fills = Messages.text(if (half == KeyHalf.PUBLIC) "option.key.generator.fills.public" else "option.key.generator.fills.private")
        val lead = if (algorithm == null) {
            Messages.text("option.key.generator.intro.any")
        } else {
            Messages.text("option.key.generator.intro", algorithm)
        }
        return "<html>" + OptionForm.escape("$lead $fills") + "</html>"
    }

    private fun button(key: String, action: () -> Unit): JButton = JButton(Messages.text(key)).apply {
        toolTipText = Messages.text("$key.tooltip")
        accessibleContext.accessibleName = Messages.text(key)
        addActionListener { action() }
    }

    companion object {
        private const val GAP = 6
        private const val PREVIEW_ROWS = 6
        private const val PREVIEW_COLUMNS = 56

        fun copyToSystemClipboard(text: String) {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        }
    }
}

class KeyGeneratorDialog(parent: Component, context: KeyFieldContext) :
    JDialog(SwingUtilities.getWindowAncestor(parent), Messages.text("option.key.generator.title"), Dialog.ModalityType.APPLICATION_MODAL) {
    val panel = KeyGeneratorPanel(KeyGeneratorController(context))
    private var result: String? = null

    val useButton = JButton(Messages.text("option.key.generator.use")).apply {
        toolTipText = Messages.text("option.key.generator.use.tooltip")
        accessibleContext.accessibleName = Messages.text("option.key.generator.use")
        addActionListener { accept() }
    }
    val usePairButton = JButton(Messages.text("option.key.generator.usePair")).apply {
        toolTipText = Messages.text("option.key.generator.usePair.tooltip")
        accessibleContext.accessibleName = Messages.text("option.key.generator.usePair")
        addActionListener { acceptPair() }
    }
    private val cancelAction = object : AbstractAction(Messages.text("option.key.generator.cancel")) {
        override fun actionPerformed(event: ActionEvent?) = dispose()
    }

    init {
        val cancelButton = JButton(cancelAction).apply {
            accessibleContext.accessibleName = Messages.text("option.key.generator.cancel")
        }
        val buttons = JPanel(FlowLayout(FlowLayout.TRAILING)).apply {
            add(usePairButton)
            add(useButton)
            add(cancelButton)
        }
        usePairButton.isVisible = panel.hasPublicKey
        rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), CANCEL_KEY)
        rootPane.actionMap.put(CANCEL_KEY, cancelAction)
        rootPane.defaultButton = panel.generateButton
        defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        contentPane.layout = BorderLayout()
        contentPane.add(panel, BorderLayout.CENTER)
        contentPane.add(buttons, BorderLayout.SOUTH)
        useButton.isEnabled = false
        usePairButton.isEnabled = false
        panel.stateListener = {
            val resize = usePairButton.isVisible != panel.hasPublicKey
            useButton.isEnabled = panel.fieldText != null
            usePairButton.isEnabled = panel.pairText != null
            usePairButton.isVisible = panel.hasPublicKey
            if (resize) pack()
        }
        pack()
        DialogSupport.prepare(this, DialogSupport.windowOf(parent), panel.generateButton)
    }

    private fun accept() {
        result = panel.fieldText ?: return
        dispose()
    }

    private fun acceptPair() {
        result = panel.pairText ?: return
        dispose()
    }

    fun showAndWait(): String? {
        isVisible = true
        return result
    }

    companion object : KeyGeneratorPresenter {
        private const val CANCEL_KEY = "option.key.generator.cancel"

        override fun show(parent: Component, context: KeyFieldContext): String? = KeyGeneratorDialog(parent, context).showAndWait()
    }
}
