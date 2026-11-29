package com.sk.devutils.ui.editor

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Container
import java.awt.Dialog
import java.awt.Frame
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.beans.PropertyChangeEvent
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.border.EmptyBorder
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.text.JTextComponent
import org.fife.rsta.ui.search.AbstractFindReplaceDialog
import org.fife.rsta.ui.search.FindDialog
import org.fife.rsta.ui.search.ReplaceDialog
import org.fife.rsta.ui.search.SearchEvent
import org.fife.rsta.ui.search.SearchListener
import org.fife.ui.rsyntaxtextarea.DocumentRange
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea
import org.fife.ui.rtextarea.SearchContext

data class SearchReport(val message: String, val error: Boolean)

class EditorFindReplace(
    private val textArea: RSyntaxTextArea,
    private val report: (SearchReport) -> Unit
) : SearchListener {

    private val context = SearchContext().apply {
        markAll = true
        searchWrap = true
    }
    private val statusLabels = mutableMapOf<AbstractFindReplaceDialog, JLabel>()
    private var findDialog: FindDialog? = null
    private var replaceDialog: ReplaceDialog? = null
    private var activeDialog: AbstractFindReplaceDialog? = null
    private var previewedQuery: SearchQuery? = null
    private var previewScheduled = false

    init {
        context.addPropertyChangeListener(::contextChanged)
    }

    fun showFind() {
        replaceDialog?.isVisible = false
        open(findDialog ?: createFindDialog().also { install(it); findDialog = it })
    }

    fun showReplace() {
        findDialog?.isVisible = false
        open(replaceDialog ?: createReplaceDialog().also { install(it); replaceDialog = it })
    }

    fun hide() {
        findDialog?.isVisible = false
        replaceDialog?.isVisible = false
    }

    fun close() {
        findDialog?.dispose()
        replaceDialog?.dispose()
        findDialog = null
        replaceDialog = null
        statusLabels.clear()
        textArea.clearMarkAllHighlights()
    }

    fun find(query: SearchQuery, forward: Boolean, wrap: Boolean): SearchReport =
        publish(locate(query, forward, wrap))

    fun replace(query: SearchQuery, replacement: String, forward: Boolean, wrap: Boolean): SearchReport {
        if (!textArea.isEditable) return publish(SearchReport(Messages.text("editor.search.readOnly"), true))
        val spans = when (val outcome = TextSearch.findAll(textArea.text, query)) {
            is FindOutcome.Found -> outcome.spans
            else -> return publish(failure(outcome))
        }
        val current = TextSearch.indexOfSpan(spans, textArea.selectionStart, textArea.selectionEnd)
        if (current < 0) return publish(locate(query, forward, wrap))
        return when (val outcome = TextSearch.replaceOne(textArea.text, query, spans[current], replacement)) {
            is ReplaceOutcome.Single -> {
                textArea.select(outcome.span.start, outcome.span.end)
                textArea.replaceSelection(outcome.value)
                val next = locate(query, forward, wrap)
                val replaced = Messages.text("editor.search.replaced", 1)
                publish(SearchReport("$replaced. ${next.message}", next.error))
            }
            is ReplaceOutcome.NoMatch -> publish(locate(query, forward, wrap))
            else -> publish(replaceFailure(outcome))
        }
    }

    fun replaceAll(query: SearchQuery, replacement: String): SearchReport {
        if (!textArea.isEditable) return publish(SearchReport(Messages.text("editor.search.readOnly"), true))
        return when (val outcome = TextSearch.replaceAll(textArea.text, query, replacement)) {
            is ReplaceOutcome.All -> {
                val caret = textArea.caretPosition
                textArea.beginAtomicEdit()
                try {
                    textArea.replaceRange(outcome.text, 0, textArea.document.length)
                } finally {
                    textArea.endAtomicEdit()
                }
                textArea.caretPosition = caret.coerceAtMost(textArea.document.length)
                markOnly(query)
                publish(SearchReport(Messages.text("editor.search.replaced", outcome.count), false))
            }
            is ReplaceOutcome.NoMatch -> publish(SearchReport(Messages.text("editor.search.replaced", 0), false))
            else -> publish(replaceFailure(outcome))
        }
    }

    fun preview(query: SearchQuery): SearchReport {
        previewedQuery = query
        if (query.text.isEmpty()) {
            textArea.clearMarkAllHighlights()
            return publish(SearchReport(Messages.text("editor.search.blank"), false))
        }
        return when (val outcome = TextSearch.findAll(textArea.text, query)) {
            is FindOutcome.Found -> {
                mark(outcome.spans)
                val index = TextSearch.indexOfSpan(outcome.spans, textArea.selectionStart, textArea.selectionEnd)
                publish(foundReport(outcome, index))
            }
            else -> {
                textArea.clearMarkAllHighlights()
                publish(failure(outcome))
            }
        }
    }

    override fun searchEvent(event: SearchEvent) {
        val searchContext = event.searchContext ?: context
        val query = queryOf(searchContext.searchFor.orEmpty(), searchContext)
        previewedQuery = query
        when (event.type) {
            SearchEvent.Type.MARK_ALL -> preview(query)
            SearchEvent.Type.FIND -> find(query, searchContext.searchForward, searchContext.searchWrap)
            SearchEvent.Type.REPLACE ->
                replace(query, searchContext.replaceWith.orEmpty(), searchContext.searchForward, searchContext.searchWrap)
            SearchEvent.Type.REPLACE_ALL -> replaceAll(query, searchContext.replaceWith.orEmpty())
            null -> Unit
        }
    }

    override fun getSelectedText(): String? = textArea.selectedText?.takeIf { it.isNotEmpty() && '\n' !in it }

    private fun locate(query: SearchQuery, forward: Boolean, wrap: Boolean): SearchReport {
        if (query.text.isEmpty()) return SearchReport(Messages.text("editor.search.blank"), false)
        val outcome = TextSearch.findAll(textArea.text, query)
        if (outcome !is FindOutcome.Found) {
            textArea.clearMarkAllHighlights()
            return failure(outcome)
        }
        mark(outcome.spans)
        val offset = if (forward) textArea.selectionEnd else textArea.selectionStart
        val index = TextSearch.nextIndex(outcome.spans, offset, forward, wrap)
        if (index < 0) return foundReport(outcome, -1)
        val span = outcome.spans[index]
        textArea.caretPosition = span.start
        textArea.moveCaretPosition(span.end)
        return foundReport(outcome, index)
    }

    private fun markOnly(query: SearchQuery) {
        val outcome = TextSearch.findAll(textArea.text, query)
        if (outcome is FindOutcome.Found) mark(outcome.spans) else textArea.clearMarkAllHighlights()
    }

    private fun mark(spans: List<MatchSpan>) {
        if (spans.isEmpty()) {
            textArea.clearMarkAllHighlights()
        } else {
            textArea.markAll(spans.map { DocumentRange(it.start, it.end) })
        }
    }

    private fun foundReport(outcome: FindOutcome.Found, index: Int): SearchReport {
        val total = outcome.spans.size
        val base = if (index >= 0 && total > 0) {
            Messages.text("editor.search.position", index + 1, total)
        } else {
            Messages.text("editor.search.count", total)
        }
        val message = if (outcome.truncated) "$base. " + Messages.text("editor.search.truncated", total) else base
        return SearchReport(message, false)
    }

    private fun failure(outcome: FindOutcome): SearchReport = when (outcome) {
        is FindOutcome.Invalid -> SearchReport(invalidPattern(outcome.reason, outcome.index), true)
        is FindOutcome.TimedOut -> SearchReport(Messages.text("editor.search.timeout"), true)
        is FindOutcome.Found -> foundReport(outcome, -1)
    }

    private fun replaceFailure(outcome: ReplaceOutcome): SearchReport = when (outcome) {
        is ReplaceOutcome.InvalidPattern -> SearchReport(invalidPattern(outcome.reason, outcome.index), true)
        is ReplaceOutcome.InvalidReplacement ->
            SearchReport(Messages.text("editor.search.invalidReplacement", outcome.reason), true)
        is ReplaceOutcome.TimedOut -> SearchReport(Messages.text("editor.search.timeout"), true)
        is ReplaceOutcome.NoMatch -> SearchReport(Messages.text("editor.search.replaced", 0), false)
        is ReplaceOutcome.Single -> SearchReport(Messages.text("editor.search.replaced", 1), false)
        is ReplaceOutcome.All -> SearchReport(Messages.text("editor.search.replaced", outcome.count), false)
    }

    private fun invalidPattern(reason: String, index: Int): String =
        if (index >= 0) {
            Messages.text("editor.search.invalidPatternAt", reason, index + 1)
        } else {
            Messages.text("editor.search.invalidPattern", reason)
        }

    private fun publish(searchReport: SearchReport): SearchReport {
        statusLabels.values.forEach { label ->
            label.text = searchReport.message
            label.foreground = if (searchReport.error) errorForeground() else UIManager.getColor("Label.foreground")
        }
        report(searchReport)
        return searchReport
    }

    private fun createFindDialog(): FindDialog = when (val window = owner()) {
        is Frame -> FindDialog(window, this)
        is Dialog -> FindDialog(window, this)
        else -> FindDialog(null as Frame?, this)
    }

    private fun createReplaceDialog(): ReplaceDialog = when (val window = owner()) {
        is Frame -> ReplaceDialog(window, this)
        is Dialog -> ReplaceDialog(window, this)
        else -> ReplaceDialog(null as Frame?, this)
    }

    private fun open(dialog: AbstractFindReplaceDialog) {
        activeDialog = dialog
        if (!dialog.isVisible) DialogSupport.prepare(dialog, DialogSupport.windowOf(textArea))
        dialog.isVisible = true
        previewedQuery = null
        schedulePreview()
    }

    private fun install(dialog: AbstractFindReplaceDialog) {
        dialog.searchContext = context
        val label = JLabel(" ")
        label.border = EmptyBorder(LABEL_INSET, LABEL_SIDE, LABEL_INSET, LABEL_SIDE)
        val wrapper = JPanel(BorderLayout())
        wrapper.add(dialog.contentPane, BorderLayout.CENTER)
        wrapper.add(label, BorderLayout.SOUTH)
        dialog.contentPane = wrapper
        statusLabels[dialog] = label
        listenToInputs(wrapper)
        dialog.addComponentListener(object : ComponentAdapter() {
            override fun componentHidden(event: ComponentEvent) {
                if (findDialog?.isVisible != true && replaceDialog?.isVisible != true) {
                    textArea.clearMarkAllHighlights()
                    previewedQuery = null
                }
            }
        })
        dialog.pack()
    }

    private fun listenToInputs(container: Container) {
        container.components.forEach { component ->
            when (component) {
                is JTextComponent -> component.document.addDocumentListener(PreviewTrigger())
                is JCheckBox -> component.addActionListener { schedulePreview() }
            }
            if (component is Container) listenToInputs(component)
        }
    }

    private fun contextChanged(event: PropertyChangeEvent) {
        if (event.propertyName in FLAG_PROPERTIES) schedulePreview()
    }

    private fun schedulePreview() {
        if (previewScheduled) return
        previewScheduled = true
        SwingUtilities.invokeLater {
            previewScheduled = false
            val dialog = activeDialog?.takeIf { it.isVisible } ?: return@invokeLater
            val query = queryOf(dialog.searchString.orEmpty(), context)
            if (query != previewedQuery) preview(query)
        }
    }

    private fun queryOf(text: String, searchContext: SearchContext): SearchQuery =
        SearchQuery(text, searchContext.matchCase, searchContext.wholeWord, searchContext.isRegularExpression)

    private fun owner(): Window? = SwingUtilities.getWindowAncestor(textArea)

    private fun errorForeground(): Color =
        UIManager.getColor("Component.error.focusedBorderColor") ?: UIManager.getColor("Actions.Red") ?: FALLBACK_ERROR

    private inner class PreviewTrigger : DocumentListener {
        override fun insertUpdate(event: DocumentEvent) = schedulePreview()
        override fun removeUpdate(event: DocumentEvent) = schedulePreview()
        override fun changedUpdate(event: DocumentEvent) = Unit
    }

    private companion object {
        const val LABEL_INSET = 4
        const val LABEL_SIDE = 10
        val FALLBACK_ERROR = Color(0xC6, 0x28, 0x28)
        val FLAG_PROPERTIES = setOf(
            SearchContext.PROPERTY_MATCH_CASE,
            SearchContext.PROPERTY_MATCH_WHOLE_WORD,
            SearchContext.PROPERTY_USE_REGEX
        )
    }
}
