package com.sk.devutils.ui.shell

import com.sk.cryptoutils.app.VersionInfo
import com.sk.devutils.persist.LineEnding
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.time.Duration
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JSeparator
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.Timer

class SwingStatusResetScheduler : StatusResetScheduler {
    override fun schedule(delay: Duration, action: () -> Unit): StatusResetHandle {
        val timer = Timer(delay.toMillis().coerceIn(0, Int.MAX_VALUE.toLong()).toInt()) { action() }
        timer.isRepeats = false
        timer.start()
        return StatusResetHandle { timer.stop() }
    }
}

class StatusIndicatorIcon(private val indicatorSize: Int = DEFAULT_INDICATOR_SIZE) : Icon {
    var indicatorColor: Color = Color(ApplicationStatus.READY.indicatorRgb)

    override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
        val painter = graphics.create() as Graphics2D
        try {
            painter.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            painter.color = indicatorColor
            painter.fillOval(x, y, indicatorSize, indicatorSize)
        } finally {
            painter.dispose()
        }
    }

    override fun getIconWidth(): Int = indicatorSize

    override fun getIconHeight(): Int = indicatorSize

    companion object {
        const val DEFAULT_INDICATOR_SIZE = 10
    }
}

class StatusBar(
    val statusModel: StatusModel = StatusModel(VersionInfo.applicationVersion, SwingStatusResetScheduler())
) : JPanel(BorderLayout()) {
    private val statusIndicatorIcon = StatusIndicatorIcon()
    private val statusLabel = JLabel("", statusIndicatorIcon, SwingConstants.LEADING)
    private val activeTabLabel = JLabel()
    val presetLabel = JLabel()
    val lastRunLabel = JLabel()
    private val messageLabel = JLabel()
    private val editorContextLabel = JLabel()
    private val versionLabel = JLabel()
    private val leadingSection = JPanel(FlowLayout(FlowLayout.LEADING, SECTION_GAP, 0))

    init {
        leadingSection.isOpaque = false
        leadingSection.add(statusLabel)
        leadingSection.add(activeTabLabel)
        leadingSection.add(presetLabel)
        leadingSection.add(lastRunLabel)
        leadingSection.add(messageLabel)
        val trailingSection = JPanel(FlowLayout(FlowLayout.TRAILING, SECTION_GAP, 0))
        trailingSection.isOpaque = false
        trailingSection.add(editorContextLabel)
        trailingSection.add(versionLabel)
        val contentRow = JPanel(BorderLayout())
        contentRow.isOpaque = false
        contentRow.border = BorderFactory.createEmptyBorder(VERTICAL_PADDING, 0, VERTICAL_PADDING, 0)
        contentRow.add(leadingSection, BorderLayout.WEST)
        contentRow.add(trailingSection, BorderLayout.EAST)
        add(JSeparator(), BorderLayout.NORTH)
        add(contentRow, BorderLayout.CENTER)
        statusLabel.iconTextGap = INDICATOR_TEXT_GAP
        getAccessibleContext().accessibleName = StatusBarText.statusBarAccessibleName()
        statusModel.addChangeListener { snapshot -> render(snapshot) }
        render(statusModel.snapshot)
    }

    fun addLeadingControl(component: JComponent) {
        leadingSection.add(component, 0)
        leadingSection.revalidate()
    }

    fun setStatus(status: ApplicationStatus) {
        onEventThread { statusModel.setStatus(status) }
    }

    fun setActiveTab(tabName: String, inputLength: Int, outputLength: Int) {
        onEventThread { statusModel.setActiveTab(tabName, inputLength, outputLength) }
    }

    fun notify(message: String) {
        onEventThread { statusModel.notify(message) }
    }

    fun clearActiveTab() {
        onEventThread { statusModel.clearActiveTab() }
    }

    fun setPreset(key: String?, modified: Boolean) {
        onEventThread { statusModel.setPreset(key, modified) }
    }

    fun setLastRun(lastRun: LastRunSummary?) {
        onEventThread { statusModel.setLastRun(lastRun) }
    }

    fun setEditorContext(
        caretLine: Int,
        caretColumn: Int,
        selectedLength: Int,
        charsetName: String,
        lineEnding: LineEnding
    ) {
        onEventThread {
            statusModel.setEditorContext(caretLine, caretColumn, selectedLength, charsetName, lineEnding)
        }
    }

    fun clearEditorContext() {
        onEventThread { statusModel.clearEditorContext() }
    }

    private fun render(snapshot: StatusSnapshot) {
        statusIndicatorIcon.indicatorColor = Color(snapshot.status.indicatorRgb)
        statusLabel.text = StatusBarText.statusLabel(snapshot.status)
        statusLabel.accessibleContext.accessibleName = StatusBarText.statusAccessibleName(snapshot.status)
        val activeTabText = StatusBarText.activeTabLabel(snapshot.activeTab)
        activeTabLabel.text = activeTabText
        activeTabLabel.isVisible = activeTabText.isNotEmpty()
        val presetText = StatusBarText.presetLabel(snapshot.preset)
        presetLabel.text = presetText
        presetLabel.toolTipText = StatusBarText.presetTooltip(snapshot.preset)
        presetLabel.accessibleContext.accessibleName = StatusBarText.presetAccessibleName(snapshot.preset)
        presetLabel.isVisible = presetText.isNotEmpty()
        val lastRunText = StatusBarText.lastRunLabel(snapshot.lastRun)
        lastRunLabel.text = lastRunText
        lastRunLabel.toolTipText = StatusBarText.lastRunTooltip(snapshot.lastRun)
        lastRunLabel.accessibleContext.accessibleName = StatusBarText.lastRunAccessibleName(snapshot.lastRun)
        lastRunLabel.isVisible = lastRunText.isNotEmpty()
        val messageText = snapshot.message.orEmpty()
        messageLabel.text = messageText
        messageLabel.accessibleContext.accessibleName = messageText
        messageLabel.isVisible = messageText.isNotEmpty()
        val editorContextText = StatusBarText.editorContextLabel(snapshot.editorContext)
        editorContextLabel.text = editorContextText
        editorContextLabel.isVisible = editorContextText.isNotEmpty()
        versionLabel.text = snapshot.versionLabel
        versionLabel.accessibleContext.accessibleName = StatusBarText.versionAccessibleName(snapshot.versionLabel)
        statusLabel.repaint()
    }

    private fun onEventThread(action: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) action() else SwingUtilities.invokeLater(action)
    }

    companion object {
        private const val SECTION_GAP = 12
        private const val VERTICAL_PADDING = 2
        private const val INDICATOR_TEXT_GAP = 6
    }
}
