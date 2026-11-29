package com.sk.devutils.ui.settings

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.app.McpControlState
import com.sk.devutils.app.McpControlStatus
import com.sk.devutils.app.McpServerController
import com.sk.devutils.i18n.Messages
import java.awt.BorderLayout
import java.awt.Color
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.HeadlessException
import java.awt.Insets
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.util.concurrent.CompletableFuture
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.SwingUtilities
import javax.swing.UIManager

class McpSettingsPanel(private val controller: McpServerController) : JPanel(BorderLayout()), AutoCloseable {

    private val enabledCheck = JCheckBox(Messages.text("settings.mcp.enabled"))
    private val startButton = JButton(Messages.text("settings.mcp.start"))
    private val stopButton = JButton(Messages.text("settings.mcp.stop"))
    private val stateLabel = JLabel(" ")
    private val transportLabel = JLabel(" ")
    private val bindingLabel = JLabel(" ")
    private val endpointField = JTextField(ENDPOINT_COLUMNS)
    private val copyButton = JButton(Messages.text("settings.mcp.copy"))
    private val form = JPanel(GridBagLayout())
    private val defaultForeground = stateLabel.foreground
    private var row = 0
    private var pending = 0
    private var updating = false
    private var closed = false
    private val subscription: AutoCloseable

    init {
        form.border = BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING)
        endpointField.isEditable = false
        endpointField.accessibleContext.accessibleName = Messages.text("settings.mcp.endpoint")
        section("settings.mcp.section.control")
        field(null, enabledCheck)
        field(null, startButton, stopButton)
        section("settings.mcp.section.status")
        field("settings.mcp.status", stateLabel)
        field("settings.mcp.transport", transportLabel)
        field("settings.mcp.binding", bindingLabel)
        field("settings.mcp.endpoint", endpointField, copyButton)
        field(null, JLabel(Messages.text("settings.mcp.note")))
        val filler = constraints(0, 2, 1.0)
        filler.weighty = 1.0
        form.add(JPanel(), filler)
        add(form, BorderLayout.CENTER)
        getAccessibleContext().accessibleName = Messages.text("settings.tab.mcp")
        enabledCheck.addActionListener { if (!updating) track(controller.setEnabled(enabledCheck.isSelected)) }
        startButton.addActionListener { track(controller.start()) }
        stopButton.addActionListener { track(controller.stop()) }
        copyButton.addActionListener { copyEndpoint() }
        subscription = controller.addStatusListener { status -> onEdt { render(status) } }
    }

    val statusText: String get() = stateLabel.text

    val endpointText: String get() = endpointField.text

    override fun close() {
        if (closed) return
        closed = true
        subscription.close()
    }

    private fun track(future: CompletableFuture<McpControlStatus>) {
        pending++
        render(controller.status)
        future.whenComplete { _, _ ->
            onEdt {
                pending--
                render(controller.status)
            }
        }
    }

    private fun render(status: McpControlStatus) {
        if (closed) return
        updating = true
        try {
            enabledCheck.isSelected = status.enabled
            stateLabel.text = McpStatusText.state(status)
            stateLabel.toolTipText = McpStatusText.summary(status)
            stateLabel.foreground = if (status.state == McpControlState.FAILED) errorColor() else defaultForeground
            transportLabel.text = McpStatusText.transport(status)
            bindingLabel.text = McpStatusText.binding(status)
            endpointField.text = status.endpointUrl
            val idle = pending == 0
            startButton.isEnabled = idle && !status.active && status.state != McpControlState.STOPPING
            stopButton.isEnabled = idle && (status.active || status.state == McpControlState.FAILED)
            enabledCheck.isEnabled = idle
        } finally {
            updating = false
        }
    }

    private fun copyEndpoint() {
        try {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(endpointField.text), null)
        } catch (failure: IllegalStateException) {
            AppLogger.warn("component=mcp-settings stage=copy error=${failure.javaClass.name}")
        } catch (failure: HeadlessException) {
            AppLogger.warn("component=mcp-settings stage=copy error=${failure.javaClass.name}")
        }
    }

    private fun section(key: String) {
        val label = JLabel(Messages.text(key))
        label.font = label.font.deriveFont(Font.BOLD)
        val constraints = constraints(0, 2, 1.0)
        constraints.insets = Insets(if (row == 0) 0 else SECTION_GAP, 0, GAP, 0)
        form.add(label, constraints)
        row++
    }

    private fun field(labelKey: String?, vararg components: JComponent) {
        if (labelKey != null) {
            val label = JLabel(Messages.text(labelKey))
            label.labelFor = components.first()
            form.add(label, constraints(0, 1, 0.0))
        }
        val holder = JPanel(FlowLayout(FlowLayout.LEADING, GAP, 0))
        components.forEach { holder.add(it) }
        form.add(holder, constraints(if (labelKey == null) 0 else 1, if (labelKey == null) 2 else 1, 1.0))
        row++
    }

    private fun constraints(column: Int, width: Int, weight: Double): GridBagConstraints =
        GridBagConstraints().apply {
            gridx = column
            gridy = row
            gridwidth = width
            weightx = weight
            anchor = GridBagConstraints.LINE_START
            fill = GridBagConstraints.NONE
            insets = Insets(GAP / 2, 0, GAP / 2, GAP)
        }

    private fun errorColor(): Color = UIManager.getColor("Component.error.focusedBorderColor") ?: FALLBACK_ERROR_COLOR

    private fun onEdt(action: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) action() else SwingUtilities.invokeLater(action)
    }

    private companion object {
        const val PADDING = 12
        const val GAP = 8
        const val SECTION_GAP = 16
        const val ENDPOINT_COLUMNS = 28
        val FALLBACK_ERROR_COLOR = Color(0xC0, 0x30, 0x30)
    }
}
