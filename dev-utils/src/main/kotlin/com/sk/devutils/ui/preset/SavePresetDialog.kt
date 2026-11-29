package com.sk.devutils.ui.preset

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.Preset
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Window
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.util.concurrent.CompletableFuture
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.WindowConstants

class SavePresetController(
    val defaults: SavePresetDefaults,
    private val submitter: (SavePresetInput) -> CompletableFuture<SavePresetResult>
) {
    private val listeners = ArrayList<() -> Unit>()

    var open: Boolean = true
        private set

    var busy: Boolean = false
        private set

    var message: String? = null
        private set

    var saved: Preset? = null
        private set

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun submit(input: SavePresetInput): CompletableFuture<SavePresetResult> {
        check(open) { "The save dialog is closed" }
        busy = true
        message = null
        changed()
        val pending = try {
            submitter(input)
        } catch (failure: RuntimeException) {
            CompletableFuture.failedFuture(failure)
        }
        val done = CompletableFuture<SavePresetResult>()
        pending.whenComplete { result, failure ->
            onEventThread {
                val outcome = result ?: failed(failure)
                finish(outcome)
                done.complete(outcome)
            }
        }
        return done
    }

    fun cancel() {
        if (!open) return
        open = false
        changed()
    }

    private fun finish(result: SavePresetResult) {
        busy = false
        when (result) {
            is SavePresetResult.Saved -> {
                saved = result.preset
                open = false
            }
            is SavePresetResult.Rejected -> message = result.message
        }
        changed()
    }

    private fun failed(failure: Throwable?): SavePresetResult {
        AppLogger.warn("component=presets stage=save-dialog error=${failure?.javaClass?.name}")
        return SavePresetResult.Rejected(Messages.text("preset.save.failed"))
    }

    private fun changed() {
        listeners.toList().forEach { it() }
    }

    private fun onEventThread(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
    }
}

class SavePresetDialog(
    owner: Window?,
    val controller: SavePresetController
) : JDialog(owner, Messages.text("preset.save.title"), ModalityType.APPLICATION_MODAL) {

    private val defaults = controller.defaults
    val keyField = JTextField(defaults.key, FIELD_COLUMNS)
    val descriptionField = JTextField(defaults.description, FIELD_COLUMNS)
    val includeInput = JCheckBox(Messages.text("preset.save.includeInput"), defaults.includeInput)
    val messageLabel = JLabel(" ")
    private val okButton = JButton(Messages.text("preset.save.ok"))
    private val cancelButton = JButton(Messages.text("preset.save.cancel"))
    val noteLabel: JLabel? = defaults.note?.let { note ->
        JLabel(note).apply { accessibleContext.accessibleName = note }
    }
    val securityLinkButton: JButton? = defaults.securityLink?.takeIf { defaults.note != null }?.let { link ->
        JButton(Messages.text("preset.save.unencrypted.link")).apply {
            isBorderPainted = false
            isContentAreaFilled = false
            foreground = UIManager.getColor(LINK_COLOR_KEY) ?: foreground
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = Messages.text("preset.save.unencrypted.link.tooltip")
            accessibleContext.accessibleName = Messages.text("preset.save.unencrypted.link.accessible")
            addActionListener { link.open(this@SavePresetDialog) }
        }
    }
    private val notePanel: JPanel? = noteLabel?.let { label ->
        JPanel(FlowLayout(FlowLayout.LEADING, 0, 0)).apply {
            isOpaque = false
            add(label)
            securityLinkButton?.let { add(it) }
        }
    }

    init {
        defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        includeInput.isEnabled = defaults.includeInputEnabled
        if (!defaults.includeInputEnabled) includeInput.isSelected = false
        keyField.accessibleContext.accessibleName = Messages.text("preset.save.key.accessible")
        descriptionField.accessibleContext.accessibleName = Messages.text("preset.save.description.accessible")
        messageLabel.foreground = UIManager.getColor(ERROR_COLOR_KEY) ?: Color.RED
        okButton.addActionListener { submit() }
        cancelButton.addActionListener { controller.cancel() }
        controller.addListener { sync() }
        addWindowListener(object : WindowAdapter() {
            override fun windowClosing(event: WindowEvent?) = controller.cancel()

            override fun windowActivated(event: WindowEvent?) = refreshNote()
        })
        contentPane = buildContent()
        rootPane.defaultButton = okButton
        rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), CANCEL_KEY)
        rootPane.actionMap.put(CANCEL_KEY, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent?) = controller.cancel()
        })
        pack()
        DialogSupport.prepare(this, owner, okButton)
        keyField.selectAll()
    }

    private fun buildContent(): JComponent {
        val form = JPanel(GridBagLayout())
        val keyLabel = JLabel(Messages.text("preset.save.key")).apply { labelFor = keyField }
        val descriptionLabel = JLabel(Messages.text("preset.save.description")).apply { labelFor = descriptionField }
        form.add(keyLabel, cell(0, 0, GridBagConstraints.NONE))
        form.add(keyField, cell(1, 0, GridBagConstraints.HORIZONTAL))
        form.add(descriptionLabel, cell(0, 1, GridBagConstraints.NONE))
        form.add(descriptionField, cell(1, 1, GridBagConstraints.HORIZONTAL))
        form.add(includeInput, cell(1, 2, GridBagConstraints.NONE))
        notePanel?.let { form.add(it, cell(1, 3, GridBagConstraints.HORIZONTAL)) }
        form.add(messageLabel, cell(1, 4, GridBagConstraints.HORIZONTAL))
        val buttons = JPanel(FlowLayout(FlowLayout.TRAILING))
        buttons.add(okButton)
        buttons.add(cancelButton)
        val content = JPanel(BorderLayout())
        content.border = BorderFactory.createEmptyBorder(GAP * 2, GAP * 2, GAP, GAP * 2)
        content.add(form, BorderLayout.CENTER)
        content.add(buttons, BorderLayout.SOUTH)
        return content
    }

    private fun cell(x: Int, y: Int, fill: Int): GridBagConstraints =
        GridBagConstraints().apply {
            gridx = x
            gridy = y
            this.fill = fill
            weightx = if (x == 1) 1.0 else 0.0
            anchor = GridBagConstraints.LINE_START
            insets = Insets(GAP, GAP, GAP, GAP)
        }

    private fun refreshNote() {
        val panel = notePanel ?: return
        val shown = defaults.securityLink?.applies?.invoke() ?: true
        if (panel.isVisible == shown) return
        panel.isVisible = shown
        panel.parent?.revalidate()
    }

    private fun submit() {
        if (controller.busy || !controller.open) return
        controller.submit(SavePresetInput(keyField.text, descriptionField.text, includeInput.isSelected))
    }

    private fun sync() {
        if (!controller.open) {
            dispose()
            return
        }
        val busy = controller.busy
        okButton.isEnabled = !busy
        keyField.isEnabled = !busy
        descriptionField.isEnabled = !busy
        messageLabel.text = if (busy) Messages.text("preset.save.saving") else controller.message ?: " "
        if (!busy && controller.message != null) {
            keyField.requestFocusInWindow()
            keyField.selectAll()
        }
    }

    private companion object {
        const val FIELD_COLUMNS = 28
        const val GAP = 4
        const val CANCEL_KEY = "dev-utils.preset.save.cancel"
        const val ERROR_COLOR_KEY = "Component.error.focusedBorderColor"
        const val LINK_COLOR_KEY = "Component.linkColor"
    }
}
