package com.sk.devutils.ui.diff

import com.formdev.flatlaf.FlatLaf
import com.sk.devutils.app.UtilityLimits
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.error.ErrorNotice
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.ui.settings.AppearanceService
import com.sk.devutils.ui.settings.EditorAppearance
import com.sk.devutils.util.compare.DiffGranularity
import com.sk.devutils.util.compare.DiffOptions
import com.sk.devutils.util.compare.DiffOutcome
import com.sk.devutils.util.compare.DiffReport
import com.sk.devutils.util.compare.DiffRun
import com.sk.devutils.util.compare.DiffRunner
import com.sk.devutils.util.compare.InlineRow
import com.sk.devutils.util.compare.InlineView
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridLayout
import java.awt.Point
import java.awt.event.ActionEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeoutException
import javax.swing.AbstractAction
import javax.swing.BoundedRangeModel
import javax.swing.ButtonGroup
import javax.swing.DefaultListCellRenderer
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JToggleButton
import javax.swing.JToolBar
import javax.swing.JViewport
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.border.EmptyBorder

fun interface DiffOutcomeListener {
    fun diffFinished(outcome: DiffOutcome, notice: ErrorNotice?)
}

class DiffViewer(
    private val appearanceService: AppearanceService? = null,
    private val runner: DiffRunner = DiffRunner(),
    private val utilityId: String = DEFAULT_UTILITY_ID
) : JPanel(BorderLayout()), AutoCloseable {

    var operationTimeoutMillis: Long? = UtilityLimits.DEFAULT_TIMEOUT_MILLIS
        set(value) {
            require(value == null || value > 0) { "operationTimeoutMillis must be positive when set" }
            field = value
        }

    var options: DiffOptions = DiffOptions()
        set(value) {
            if (field == value) return
            field = value
            syncControls()
            recompute()
        }

    var viewMode: DiffViewMode = DiffViewMode.SIDE_BY_SIDE
        set(value) {
            field = value
            syncControls()
            showViewMode()
        }

    var report: DiffReport = DiffReport.EMPTY
        private set

    var currentDifference: Int = NO_DIFFERENCE
        private set

    val differenceCount: Int
        get() = report.hunks.size

    val comparing: Boolean
        get() = activeRun != null

    private val leftArea = DiffTextArea()
    private val rightArea = DiffTextArea()
    private val inlineArea = DiffTextArea()
    private val leftGutter = DiffLineGutter(leftArea)
    private val rightGutter = DiffLineGutter(rightArea)
    private val inlineGutter = DiffLineGutter(inlineArea)
    private val leftScroll = scrollPaneFor(leftArea, leftGutter)
    private val rightScroll = scrollPaneFor(rightArea, rightGutter)
    private val inlineScroll = scrollPaneFor(inlineArea, inlineGutter)
    private val cards = CardLayout()
    private val viewPanel = JPanel(cards)
    private val sideBySideButton = JToggleButton(Messages.text("diff.view.sideBySide"))
    private val inlineButton = JToggleButton(Messages.text("diff.view.inline"))
    private val granularityBox = JComboBox(DiffGranularity.entries.toTypedArray())
    private val ignoreWhitespaceBox = JCheckBox(Messages.text("diff.ignoreWhitespace"))
    private val ignoreCaseBox = JCheckBox(Messages.text("diff.ignoreCase"))
    private val previousButton = JButton(Messages.text("diff.previous"))
    private val nextButton = JButton(Messages.text("diff.next"))
    private val cancelButton = JButton(Messages.text("diff.cancel"))
    private val countsLabel = JLabel()
    private val positionLabel = JLabel()
    private val statusLabel = JLabel()
    private val outcomeListeners = CopyOnWriteArrayList<DiffOutcomeListener>()
    private var appearanceHandle: AutoCloseable? = null
    private var activeRun: DiffRun? = null
    private var inline: InlineView = DiffReport.EMPTY.inlineView()
    private var leftText: String = ""
    private var rightText: String = ""
    private var hasInput = false
    private var mirroring = false
    private var updatingControls = false

    init {
        ActionButtons.configure(previousButton, ActionIcons.PREVIOUS)
        ActionButtons.configure(nextButton, ActionIcons.NEXT)
        ActionButtons.configure(cancelButton, ActionIcons.CANCEL)
        ActionButtons.configure(sideBySideButton, ActionIcons.SIDE_BY_SIDE)
        ActionButtons.configure(inlineButton, ActionIcons.INLINE)
        leftArea.accessibleContext.accessibleName = Messages.text("diff.left")
        rightArea.accessibleContext.accessibleName = Messages.text("diff.right")
        inlineArea.accessibleContext.accessibleName = Messages.text("diff.view.inline")
        viewPanel.add(sideBySidePanel(), SIDE_BY_SIDE_CARD)
        viewPanel.add(inlineScroll, INLINE_CARD)
        add(toolbar(), BorderLayout.NORTH)
        add(viewPanel, BorderLayout.CENTER)
        add(statusPanel(), BorderLayout.SOUTH)
        linkScrolling(leftScroll.verticalScrollBar.model, rightScroll.verticalScrollBar.model)
        linkScrolling(leftScroll.horizontalScrollBar.model, rightScroll.horizontalScrollBar.model)
        installControlListeners()
        installKeyBindings()
        applyAppearance(initialAppearance())
        appearanceHandle = appearanceService?.addEditorListener { appearance ->
            runOnEdt { applyAppearance(appearance) }
        }
        cancelButton.isVisible = false
        syncControls()
        showViewMode()
        updateCounts()
        updateNavigation()
    }

    fun compare(left: String, right: String): DiffRun {
        leftText = left
        rightText = right
        hasInput = true
        return startComparison()
    }

    fun cancelComparison() {
        activeRun?.cancel()
    }

    fun nextDifference(): Boolean =
        goToDifference(if (currentDifference == NO_DIFFERENCE) 0 else currentDifference + 1)

    fun previousDifference(): Boolean = goToDifference(currentDifference - 1)

    fun goToDifference(index: Int): Boolean {
        if (index !in report.hunks.indices) return false
        currentDifference = index
        markCurrentDifference()
        scrollToCurrentDifference()
        updateNavigation()
        return true
    }

    fun addOutcomeListener(listener: DiffOutcomeListener): AutoCloseable {
        outcomeListeners.add(listener)
        return AutoCloseable { outcomeListeners.remove(listener) }
    }

    override fun close() {
        activeRun?.cancel()
        activeRun = null
        appearanceHandle?.close()
        appearanceHandle = null
        outcomeListeners.clear()
    }

    private fun recompute() {
        if (hasInput) startComparison()
    }

    private fun startComparison(): DiffRun {
        activeRun?.cancel()
        val run = runner.start(leftText, rightText, options, operationTimeoutMillis)
        activeRun = run
        statusLabel.text = Messages.text("diff.comparing")
        cancelButton.isVisible = true
        run.outcome.whenComplete { outcome, error ->
            SwingUtilities.invokeLater { finishComparison(run, outcome ?: DiffOutcome.Failed(error)) }
        }
        return run
    }

    private fun finishComparison(run: DiffRun, outcome: DiffOutcome) {
        if (run !== activeRun) return
        activeRun = null
        cancelButton.isVisible = false
        val notice = when (outcome) {
            is DiffOutcome.Completed -> null
            is DiffOutcome.Cancelled -> null
            is DiffOutcome.TimedOut -> RemediationCatalog.noticeFor(utilityId, TimeoutException(), null)
            is DiffOutcome.Failed -> RemediationCatalog.noticeFor(utilityId, outcome.error, null)
        }
        when (outcome) {
            is DiffOutcome.Completed -> display(outcome.report)
            is DiffOutcome.Cancelled -> Unit
            else -> display(DiffReport.EMPTY)
        }
        statusLabel.text = statusText(outcome, notice)
        outcomeListeners.forEach { it.diffFinished(outcome, notice) }
    }

    private fun statusText(outcome: DiffOutcome, notice: ErrorNotice?): String = when {
        notice != null -> notice.message + " " + notice.remediation
        outcome is DiffOutcome.Cancelled -> Messages.text("diff.cancelled")
        outcome is DiffOutcome.Completed && outcome.report.identical -> Messages.text("diff.identical")
        else -> ""
    }

    private fun display(next: DiffReport) {
        report = next
        inline = next.inlineView()
        currentDifference = NO_DIFFERENCE
        val digits = maxOf(next.leftLineCount, next.rightLineCount, 1).toString().length
        leftArea.showRows(
            next.rows.map { it.left?.text.orEmpty() },
            next.rows.map { row -> DiffRowStyle(row.left?.let { row.kind }, row.left?.spans.orEmpty()) }
        )
        rightArea.showRows(
            next.rows.map { it.right?.text.orEmpty() },
            next.rows.map { row -> DiffRowStyle(row.right?.let { row.kind }, row.right?.spans.orEmpty()) }
        )
        inlineArea.showRows(inline.rows.map { it.text }, inline.rows.map { DiffRowStyle(it.kind, it.spans) })
        leftGutter.showLabels(next.rows.map { it.left?.number?.toString().orEmpty() })
        rightGutter.showLabels(next.rows.map { it.right?.number?.toString().orEmpty() })
        inlineGutter.showLabels(inline.rows.map { inlineLabel(it, digits) })
        updateCounts()
        updateNavigation()
    }

    private fun inlineLabel(row: InlineRow, digits: Int): String {
        val marker = when {
            row.leftNumber != null && row.rightNumber == null -> REMOVED_MARKER
            row.leftNumber == null && row.rightNumber != null -> ADDED_MARKER
            else -> EQUAL_MARKER
        }
        val leftNumber = row.leftNumber?.toString().orEmpty().padStart(digits)
        val rightNumber = row.rightNumber?.toString().orEmpty().padStart(digits)
        return "$leftNumber $rightNumber $marker"
    }

    private fun markCurrentDifference() {
        val hunk = report.hunks.getOrNull(currentDifference)
        val rows = hunk?.let { it.firstRow until it.endRow } ?: IntRange.EMPTY
        leftArea.currentRows = rows
        rightArea.currentRows = rows
        inlineArea.currentRows = inline.hunkRanges.getOrNull(currentDifference) ?: IntRange.EMPTY
    }

    private fun scrollToCurrentDifference() {
        val hunk = report.hunks.getOrNull(currentDifference) ?: return
        when (viewMode) {
            DiffViewMode.SIDE_BY_SIDE -> {
                scrollToRow(leftArea, hunk.firstRow)
                scrollToRow(rightArea, hunk.firstRow)
            }
            DiffViewMode.INLINE -> {
                val range = inline.hunkRanges.getOrNull(currentDifference) ?: return
                scrollToRow(inlineArea, range.first)
            }
        }
    }

    private fun scrollToRow(area: DiffTextArea, row: Int) {
        val viewport = SwingUtilities.getAncestorOfClass(JViewport::class.java, area) as? JViewport ?: return
        val bounds = area.rowRectangle(row) ?: return
        area.caretPosition = area.getLineStartOffset(row)
        val extent = viewport.extentSize.height
        val maxTop = (area.height - extent).coerceAtLeast(0)
        val top = (bounds.y - extent / SCROLL_CONTEXT_DIVISOR).coerceIn(0, maxTop)
        viewport.viewPosition = Point(0, top)
    }

    private fun updateCounts() {
        countsLabel.text = Messages.text("diff.counts", report.added, report.removed, report.changed)
    }

    private fun updateNavigation() {
        previousButton.isEnabled = currentDifference > 0
        nextButton.isEnabled = currentDifference < report.hunks.size - 1
        positionLabel.text = if (currentDifference == NO_DIFFERENCE) {
            ""
        } else {
            Messages.text("diff.position", currentDifference + 1, report.hunks.size)
        }
    }

    private fun showViewMode() {
        cards.show(viewPanel, if (viewMode == DiffViewMode.INLINE) INLINE_CARD else SIDE_BY_SIDE_CARD)
        SwingUtilities.invokeLater { scrollToCurrentDifference() }
    }

    private fun syncControls() {
        updatingControls = true
        try {
            sideBySideButton.isSelected = viewMode == DiffViewMode.SIDE_BY_SIDE
            inlineButton.isSelected = viewMode == DiffViewMode.INLINE
            granularityBox.selectedItem = options.granularity
            ignoreWhitespaceBox.isSelected = options.ignoreWhitespace
            ignoreCaseBox.isSelected = options.ignoreCase
        } finally {
            updatingControls = false
        }
    }

    private fun installControlListeners() {
        sideBySideButton.addActionListener { if (!updatingControls) viewMode = DiffViewMode.SIDE_BY_SIDE }
        inlineButton.addActionListener { if (!updatingControls) viewMode = DiffViewMode.INLINE }
        granularityBox.addActionListener {
            val selected = granularityBox.selectedItem as? DiffGranularity
            if (!updatingControls && selected != null) options = options.copy(granularity = selected)
        }
        ignoreWhitespaceBox.addActionListener {
            if (!updatingControls) options = options.copy(ignoreWhitespace = ignoreWhitespaceBox.isSelected)
        }
        ignoreCaseBox.addActionListener {
            if (!updatingControls) options = options.copy(ignoreCase = ignoreCaseBox.isSelected)
        }
        previousButton.addActionListener { previousDifference() }
        nextButton.addActionListener { nextDifference() }
        cancelButton.addActionListener { cancelComparison() }
        granularityBox.renderer = GranularityRenderer()
    }

    private fun installKeyBindings() {
        val inputs = getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
        inputs.put(KeyStroke.getKeyStroke(KeyEvent.VK_F7, 0), NEXT_ACTION_KEY)
        inputs.put(KeyStroke.getKeyStroke(KeyEvent.VK_F7, InputEvent.SHIFT_DOWN_MASK), PREVIOUS_ACTION_KEY)
        actionMap.put(NEXT_ACTION_KEY, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent) {
                nextDifference()
            }
        })
        actionMap.put(PREVIOUS_ACTION_KEY, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent) {
                previousDifference()
            }
        })
    }

    private fun toolbar(): JToolBar {
        val bar = JToolBar()
        bar.isFloatable = false
        ButtonGroup().apply {
            add(sideBySideButton)
            add(inlineButton)
        }
        val granularityLabel = JLabel(Messages.text("diff.granularity.label"))
        granularityLabel.labelFor = granularityBox
        granularityBox.maximumSize = granularityBox.preferredSize
        previousButton.toolTipText = Messages.text("diff.previous.shortcut")
        nextButton.toolTipText = Messages.text("diff.next.shortcut")
        bar.add(sideBySideButton)
        bar.add(inlineButton)
        bar.addSeparator()
        bar.add(granularityLabel)
        bar.add(granularityBox)
        bar.add(ignoreWhitespaceBox)
        bar.add(ignoreCaseBox)
        bar.addSeparator()
        bar.add(previousButton)
        bar.add(nextButton)
        bar.add(cancelButton)
        return bar
    }

    private fun statusPanel(): JPanel {
        val panel = JPanel(FlowLayout(FlowLayout.LEADING, STATUS_GAP, 0))
        panel.border = EmptyBorder(STATUS_INSET, STATUS_INSET, STATUS_INSET, STATUS_INSET)
        panel.add(countsLabel)
        panel.add(positionLabel)
        panel.add(statusLabel)
        return panel
    }

    private fun sideBySidePanel(): JPanel {
        val panel = JPanel(GridLayout(1, 2, SIDE_GAP, 0))
        panel.add(leftScroll)
        panel.add(rightScroll)
        return panel
    }

    private fun scrollPaneFor(area: DiffTextArea, gutter: DiffLineGutter): JScrollPane {
        val pane = JScrollPane(area)
        pane.setRowHeaderView(gutter)
        pane.verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_ALWAYS
        pane.horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_ALWAYS
        return pane
    }

    private fun linkScrolling(first: BoundedRangeModel, second: BoundedRangeModel) {
        first.addChangeListener { mirror(first, second) }
        second.addChangeListener { mirror(second, first) }
    }

    private fun mirror(source: BoundedRangeModel, target: BoundedRangeModel) {
        if (mirroring || target.value == source.value) return
        mirroring = true
        try {
            target.value = source.value
        } finally {
            mirroring = false
        }
    }

    private fun initialAppearance(): EditorAppearance? = appearanceService?.editorAppearance()

    private fun applyAppearance(appearance: EditorAppearance?) {
        val font = appearance?.font ?: fallbackFont()
        val palette = DiffPalette.forDarkTheme(appearance?.darkTheme ?: FlatLaf.isLafDark())
        listOf(leftArea, rightArea, inlineArea).forEach { area ->
            area.font = font
            area.palette = palette
        }
        listOf(leftGutter, rightGutter, inlineGutter).forEach { gutter ->
            gutter.revalidate()
            gutter.repaint()
        }
    }

    private fun fallbackFont(): Font {
        val size = UIManager.getFont("TextArea.font")?.size ?: FALLBACK_FONT_SIZE
        return Font(Font.MONOSPACED, Font.PLAIN, size)
    }

    private fun runOnEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
    }

    private class GranularityRenderer : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component {
            val label = (value as? DiffGranularity)?.let { granularityLabel(it) } ?: value
            return super.getListCellRendererComponent(list, label, index, isSelected, cellHasFocus)
        }

        private fun granularityLabel(granularity: DiffGranularity): String = when (granularity) {
            DiffGranularity.LINE -> Messages.text("diff.granularity.line")
            DiffGranularity.WORD -> Messages.text("diff.granularity.word")
            DiffGranularity.CHARACTER -> Messages.text("diff.granularity.character")
        }
    }

    companion object {
        const val DEFAULT_UTILITY_ID = "text-compare"
        const val NO_DIFFERENCE = -1
        private const val SIDE_BY_SIDE_CARD = "side-by-side"
        private const val INLINE_CARD = "inline"
        private const val NEXT_ACTION_KEY = "diff.next"
        private const val PREVIOUS_ACTION_KEY = "diff.previous"
        private const val REMOVED_MARKER = "-"
        private const val ADDED_MARKER = "+"
        private const val EQUAL_MARKER = " "
        private const val SCROLL_CONTEXT_DIVISOR = 3
        private const val SIDE_GAP = 4
        private const val STATUS_GAP = 12
        private const val STATUS_INSET = 4
        private const val FALLBACK_FONT_SIZE = 13
    }
}
