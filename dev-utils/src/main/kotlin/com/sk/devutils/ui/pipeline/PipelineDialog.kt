package com.sk.devutils.ui.pipeline

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.app.LargeInputConfirmer
import com.sk.devutils.app.PipelineControl
import com.sk.devutils.app.PipelineEngine
import com.sk.devutils.app.PipelineListener
import com.sk.devutils.app.PipelineOutcome
import com.sk.devutils.app.PipelineStepResult
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.PipelineStep
import com.sk.devutils.persist.RecipeStore
import com.sk.devutils.ui.dnd.DropNotices
import com.sk.devutils.ui.error.ErrorNoticePanel
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.ui.key.KeyFieldActions
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.tab.OptionFieldSupport
import com.sk.devutils.ui.tab.OptionForm
import com.sk.devutils.ui.tab.OptionFormBuilder
import com.sk.devutils.ui.tab.OptionFormState
import com.sk.devutils.ui.tab.OptionValidator
import com.sk.devutils.ui.tab.OptionsPanel
import com.sk.devutils.ui.tab.OutcomeInterpreter
import com.sk.devutils.ui.tab.OutcomeView
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.OneShotOptions
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dialog
import java.awt.FlowLayout
import java.awt.Window
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.lang.reflect.InvocationTargetException
import java.nio.charset.Charset
import java.util.concurrent.ExecutionException
import javax.swing.BorderFactory
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTabbedPane
import javax.swing.JTextArea
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.SwingWorker
import javax.swing.WindowConstants

class PipelineSeed(val bytes: ByteArray, val charset: Charset)

class PipelineDialog(
    owner: Window?,
    private val registry: UtilityRegistry,
    private val engine: PipelineEngine,
    recipeStore: RecipeStore?,
    private val seed: () -> PipelineSeed,
    initialSteps: List<PipelineStep> = emptyList()
) : JDialog(owner, Messages.text("pipeline.title"), Dialog.ModalityType.MODELESS) {

    private val draft = PipelineDraft(initialSteps.map(::resetOneShot))
    private val stepModel = DefaultListModel<String>()
    private val stepList = JList(stepModel)
    private val utilityBox = JComboBox(registry.listed().toTypedArray())
    private val addButton = JButton(Messages.text("pipeline.step.add"))
    private val removeButton = JButton(Messages.text("pipeline.step.remove"))
    private val upButton = JButton(Messages.text("pipeline.step.up"))
    private val downButton = JButton(Messages.text("pipeline.step.down"))
    private val optionsHolder = OptionsPanel(Messages.text("pipeline.step.options"))
    private val resultModel = DefaultListModel<String>()
    private val resultList = JList(resultModel)
    private val outputArea = JTextArea()
    private val resultTabs = JTabbedPane()
    private val statusLabel = JLabel()
    private val runButton = JButton(Messages.text("pipeline.run"))
    private val cancelButton = JButton(Messages.text("pipeline.cancel"))
    private val closeButton = JButton(Messages.text("pipeline.close"))
    private var control: PipelineControl? = null
    private var optionsSubscription: AutoCloseable? = null
    private var shownIndex = NO_STEP

    val noticePanel = ErrorNoticePanel()

    val recipeManager: RecipeManager? = recipeStore?.let { store ->
        RecipeManager(store, { draft.steps }) { recipe -> loadSteps(recipe.steps) }
    }

    val steps: List<PipelineStep> get() = draft.steps

    val running: Boolean get() = control != null

    val finalOutput: String get() = outputArea.text

    init {
        defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        utilityBox.renderer = UtilityRenderer()
        utilityBox.accessibleContext.accessibleName = Messages.text("pipeline.step.utility")
        stepList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        stepList.accessibleContext.accessibleName = Messages.text("pipeline.steps")
        stepList.addListSelectionListener { event ->
            if (event.valueIsAdjusting) return@addListSelectionListener
            if (stepList.selectedIndex != shownIndex) showOptions(stepList.selectedIndex)
            updateState()
        }
        outputArea.isEditable = false
        outputArea.accessibleContext.accessibleName = Messages.text("pipeline.output")
        resultList.accessibleContext.accessibleName = Messages.text("pipeline.results")
        addButton.addActionListener { addSelectedUtility() }
        removeButton.addActionListener { removeSelected() }
        upButton.addActionListener { moveSelected(-1) }
        downButton.addActionListener { moveSelected(1) }
        runButton.addActionListener { run() }
        cancelButton.addActionListener { cancel() }
        closeButton.addActionListener { dispose() }
        addWindowListener(object : WindowAdapter() {
            override fun windowClosed(event: WindowEvent?) = release()
        })
        contentPane.layout = BorderLayout()
        recipeManager?.let { contentPane.add(it, BorderLayout.NORTH) }
        contentPane.add(buildBody(), BorderLayout.CENTER)
        contentPane.add(buildFooter(), BorderLayout.SOUTH)
        statusLabel.text = Messages.text("pipeline.status.ready")
        refreshSteps(if (draft.size > 0) 0 else NO_STEP)
        setSize(DEFAULT_WIDTH, DEFAULT_HEIGHT)
        DialogSupport.prepare(this, owner, runButton)
    }

    fun loadSteps(steps: List<PipelineStep>) {
        if (running) return
        draft.replaceAll(steps.map(::resetOneShot))
        refreshSteps(if (draft.size > 0) 0 else NO_STEP)
    }

    fun addStep(utility: Utility) {
        if (running) return
        val descriptor = utility.descriptor
        refreshSteps(draft.add(descriptor.id, OptionValidator.defaults(descriptor.options)))
    }

    fun run(): Boolean {
        if (running || !draft.runnable) return false
        noticePanel.dismiss()
        resultModel.clear()
        outputArea.text = ""
        val input = try {
            seed()
        } catch (failure: Exception) {
            showSeedFailure(failure)
            return false
        }
        val planned = draft.steps
        draft.replaceAll(planned.map(::resetOneShot))
        refreshSteps(stepList.selectedIndex)
        val current = PipelineControl()
        control = current
        updateState()
        statusLabel.text = Messages.text("pipeline.status.ready")
        val worker = object : SwingWorker<PipelineOutcome, Unit>() {
            override fun doInBackground(): PipelineOutcome =
                engine.run(planned, input.bytes, input.charset, current, ProgressRelay(planned.size), confirmer())

            override fun done() = finish(current, input.charset, this)
        }
        worker.execute()
        return true
    }

    fun cancel() {
        control?.cancel()
    }

    private fun resetOneShot(step: PipelineStep): PipelineStep {
        val descriptor = registry.find(step.utilityId)?.descriptor ?: return step
        return step.copy(options = OneShotOptions.reset(descriptor, step.options))
    }

    private fun buildBody(): JComponent {
        val picker = JPanel(BorderLayout(GAP, 0)).apply {
            add(utilityBox, BorderLayout.CENTER)
            add(addButton, BorderLayout.EAST)
        }
        val moves = JPanel(FlowLayout(FlowLayout.LEADING)).apply {
            add(removeButton)
            add(upButton)
            add(downButton)
        }
        val stepsPanel = JPanel(BorderLayout(0, GAP)).apply {
            border = BorderFactory.createTitledBorder(Messages.text("pipeline.steps"))
            add(picker, BorderLayout.NORTH)
            add(JScrollPane(stepList), BorderLayout.CENTER)
            add(moves, BorderLayout.SOUTH)
        }
        val editor = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, stepsPanel, optionsHolder).apply {
            resizeWeight = HALF
            isContinuousLayout = true
        }
        resultTabs.addTab(Messages.text("pipeline.results"), JScrollPane(resultList))
        resultTabs.addTab(Messages.text("pipeline.output"), JScrollPane(outputArea))
        val results = JPanel(BorderLayout(0, GAP)).apply {
            add(noticePanel, BorderLayout.NORTH)
            add(resultTabs, BorderLayout.CENTER)
        }
        return JSplitPane(JSplitPane.VERTICAL_SPLIT, editor, results).apply {
            resizeWeight = HALF
            isContinuousLayout = true
        }
    }

    private fun buildFooter(): JComponent {
        val buttons = JPanel(FlowLayout(FlowLayout.TRAILING)).apply {
            add(runButton)
            add(cancelButton)
            add(closeButton)
        }
        return JPanel(BorderLayout()).apply {
            border = BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP)
            add(statusLabel, BorderLayout.CENTER)
            add(buttons, BorderLayout.EAST)
        }
    }

    private fun addSelectedUtility() {
        val utility = utilityBox.selectedItem as? Utility ?: return
        addStep(utility)
    }

    private fun removeSelected() {
        val index = stepList.selectedIndex
        if (running || index !in 0 until draft.size) return
        draft.remove(index)
        refreshSteps(minOf(index, draft.size - 1))
    }

    private fun moveSelected(offset: Int) {
        val index = stepList.selectedIndex
        if (running || index !in 0 until draft.size) return
        refreshSteps(draft.move(index, index + offset))
    }

    private fun refreshSteps(selected: Int) {
        stepModel.clear()
        draft.steps.forEachIndexed { index, step -> stepModel.addElement(stepLabel(index, step.utilityId)) }
        shownIndex = NO_STEP
        if (selected in 0 until draft.size) stepList.selectedIndex = selected else stepList.clearSelection()
        val current = stepList.selectedIndex
        if (current != shownIndex || current == NO_STEP) showOptions(current)
        updateState()
    }

    private fun showOptions(index: Int) {
        optionsSubscription?.close()
        optionsSubscription = null
        shownIndex = index
        val form = optionsForm(index)
        val content: JComponent = if (form == null) {
            JLabel(optionsPlaceholder(index))
        } else {
            JScrollPane(form).apply { border = BorderFactory.createEmptyBorder() }
        }
        optionsHolder.setContent(content, form)
    }

    private fun optionsForm(index: Int): OptionForm? {
        if (index !in 0 until draft.size) return null
        val step = draft[index]
        val descriptor = registry.find(step.utilityId)?.descriptor ?: return null
        if (descriptor.options.isEmpty()) return null
        val utility = registry.find(step.utilityId)
        val form = OptionFormBuilder.build(
            OptionFormState(descriptor.options, step.options),
            descriptor.id,
            OptionFieldSupport(secretActions = KeyFieldActions(utility))
        )
        draft.updateOptions(index, form.state.values)
        optionsSubscription = form.addChangeListener { draft.updateOptions(index, form.state.values) }
        return form
    }

    private fun optionsPlaceholder(index: Int): String {
        if (index !in 0 until draft.size) return Messages.text("pipeline.step.select")
        val step = draft[index]
        if (registry.find(step.utilityId) == null) return Messages.text("pipeline.step.unavailable", step.utilityId)
        return Messages.text("pipeline.step.noOptions")
    }

    private fun updateState() {
        val busy = running
        val selected = stepList.selectedIndex
        runButton.isEnabled = !busy && draft.runnable
        runButton.toolTipText = if (draft.runnable) null else minimumHint()
        cancelButton.isEnabled = busy
        addButton.isEnabled = !busy && utilityBox.itemCount > 0
        utilityBox.isEnabled = !busy
        removeButton.isEnabled = !busy && selected in 0 until draft.size
        upButton.isEnabled = !busy && selected > 0
        downButton.isEnabled = !busy && selected in 0 until draft.size - 1
        stepList.isEnabled = !busy
        if (!busy && !draft.runnable) statusLabel.text = minimumHint()
    }

    private fun minimumHint(): String = Messages.text("pipeline.minimum", PipelineDraft.MIN_STEPS.toString())

    private fun finish(current: PipelineControl, charset: Charset, worker: SwingWorker<PipelineOutcome, Unit>) {
        if (control === current) control = null
        when (val outcome = outcomeOf(worker)) {
            is PipelineOutcome.Completed -> showCompleted(outcome, charset)
            is PipelineOutcome.StepFailed -> showStepFailure(outcome)
            is PipelineOutcome.Cancelled -> {
                markResult(outcome.index, "pipeline.result.cancelled")
                statusLabel.text = Messages.text("pipeline.status.cancelled", (outcome.index + 1).toString())
            }
            null -> Unit
        }
        updateState()
    }

    private fun outcomeOf(worker: SwingWorker<PipelineOutcome, Unit>): PipelineOutcome? =
        try {
            worker.get()
        } catch (failure: ExecutionException) {
            showUnexpected(failure.cause ?: failure)
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            showUnexpected(failure)
        } catch (failure: RuntimeException) {
            showUnexpected(failure)
        }

    private fun showUnexpected(failure: Throwable): PipelineOutcome? {
        when (val view = OutcomeInterpreter.interpretError(PIPELINE_ID, failure)) {
            is OutcomeView.Failure -> {
                AppLogger.warn(view.logLine)
                noticePanel.showNotice(view.notice)
                statusLabel.text = Messages.text("status.failed")
            }
            else -> statusLabel.text = Messages.text("pipeline.status.ready")
        }
        return null
    }

    private fun showSeedFailure(failure: Exception) {
        val notice = RemediationCatalog.noticeFor(PIPELINE_ID, failure, null)
        AppLogger.warn(RemediationCatalog.failureLogLine(PIPELINE_ID, failure, notice.position))
        noticePanel.showNotice(notice)
        statusLabel.text = Messages.text("status.failed")
    }

    private fun showCompleted(outcome: PipelineOutcome.Completed, charset: Charset) {
        outputArea.text = OutputForwarder.decode(outcome.output, charset).text
        outputArea.caretPosition = 0
        resultTabs.selectedIndex = OUTPUT_TAB
        statusLabel.text = Messages.text(
            "pipeline.status.done",
            outcome.steps.size.toString(),
            outcome.elapsedMillis.toString()
        )
    }

    private fun showStepFailure(outcome: PipelineOutcome.StepFailed) {
        val failure = outcome.failure
        AppLogger.warn(failure.logLine)
        markResult(failure.index, "pipeline.result.failed", failure.displayName)
        noticePanel.showNotice(failure.notice)
        resultTabs.selectedIndex = RESULTS_TAB
        statusLabel.text = Messages.text("pipeline.status.failed", failure.stepNumber.toString(), failure.displayName)
        if (failure.index in 0 until draft.size) stepList.selectedIndex = failure.index
    }

    private fun markResult(index: Int, key: String, name: String? = null) {
        if (index < 0) return
        val label = name ?: displayNameOf(draft.steps.getOrNull(index)?.utilityId.orEmpty())
        val text = Messages.text(key, (index + 1).toString(), label)
        if (index < resultModel.size()) resultModel.set(index, text) else resultModel.addElement(text)
    }

    private fun stepLabel(index: Int, utilityId: String): String =
        Messages.text("pipeline.step.entry", (index + 1).toString(), displayNameOf(utilityId))

    private fun displayNameOf(utilityId: String): String =
        registry.find(utilityId)?.descriptor?.displayName ?: utilityId

    private fun confirmer(): LargeInputConfirmer = LargeInputConfirmer { request ->
        var answer = false
        try {
            SwingUtilities.invokeAndWait {
                answer = DialogSupport.confirm(
                    this,
                    Messages.text(
                        "pipeline.confirm.large",
                        (request.index + 1).toString(),
                        request.displayName,
                        DropNotices.formatSize(request.inputBytes),
                        DropNotices.formatSize(request.limitBytes)
                    ),
                    Messages.text("tab.confirm.large.title"),
                    JOptionPane.YES_NO_OPTION,
                    JOptionPane.WARNING_MESSAGE
                ) == JOptionPane.YES_OPTION
            }
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (failure: InvocationTargetException) {
            AppLogger.warn("error=${failure.javaClass.name} stage=pipeline-confirm")
        }
        answer
    }

    private fun release() {
        control?.cancel()
        optionsSubscription?.close()
        optionsSubscription = null
    }

    private inner class ProgressRelay(private val stepCount: Int) : PipelineListener {
        override fun stepStarted(index: Int, total: Int, descriptor: UtilityDescriptor) {
            SwingUtilities.invokeLater {
                markResult(index, "pipeline.result.running", descriptor.displayName)
                statusLabel.text = progressText(index, descriptor.displayName, null)
            }
        }

        override fun stepProgress(index: Int, percentComplete: Int) {
            SwingUtilities.invokeLater {
                val name = displayNameOf(draft.steps.getOrNull(index)?.utilityId.orEmpty())
                statusLabel.text = progressText(index, name, percentComplete)
            }
        }

        override fun stepFinished(result: PipelineStepResult) {
            SwingUtilities.invokeLater {
                val text = Messages.text(
                    "pipeline.result.done",
                    result.stepNumber.toString(),
                    result.displayName,
                    result.result.output.size.toString(),
                    result.elapsedMillis.toString()
                )
                if (result.index < resultModel.size()) resultModel.set(result.index, text) else resultModel.addElement(text)
            }
        }

        private fun progressText(index: Int, name: String, percent: Int?): String =
            if (percent == null) {
                Messages.text("pipeline.status.running", (index + 1).toString(), stepCount.toString(), name)
            } else {
                Messages.text("pipeline.status.progress", (index + 1).toString(), stepCount.toString(), name, percent.toString())
            }
    }

    private class UtilityRenderer : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component {
            val text = (value as? Utility)?.descriptor?.displayName ?: value?.toString().orEmpty()
            return super.getListCellRendererComponent(list, text, index, isSelected, cellHasFocus)
        }
    }

    companion object {
        private const val PIPELINE_ID = "pipeline"
        private const val NO_STEP = -1
        private const val GAP = 6
        private const val HALF = 0.5
        private const val RESULTS_TAB = 0
        private const val OUTPUT_TAB = 1
        private const val DEFAULT_WIDTH = 920
        private const val DEFAULT_HEIGHT = 660

        fun forTab(
            owner: Window?,
            view: UtilityTabView,
            registry: UtilityRegistry,
            engine: PipelineEngine,
            recipeStore: RecipeStore?
        ): PipelineDialog =
            PipelineDialog(owner, registry, engine, recipeStore, {
                PipelineSeed(view.currentInputBytes(), view.inputEditor.charset)
            })
    }
}
