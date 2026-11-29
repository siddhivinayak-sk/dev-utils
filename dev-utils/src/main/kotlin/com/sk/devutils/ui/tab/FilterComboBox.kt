package com.sk.devutils.ui.tab

import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import javax.swing.AbstractListModel
import javax.swing.ComboBoxModel
import javax.swing.JComboBox
import javax.swing.JTextField
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.event.PopupMenuEvent
import javax.swing.event.PopupMenuListener
import javax.swing.plaf.basic.BasicComboBoxEditor

class FilterComboBox(
    val values: List<String>,
    labelOf: (String) -> String
) : JComboBox<String>(FilterChoiceModel(values, labelOf)) {
    private val choices: FilterChoiceModel = model as FilterChoiceModel
    private val labelEditor = LabelEditor(labelOf)
    private var refreshingPopup = false

    val editorField: JTextField
        get() = labelEditor.field

    val committedValue: String?
        get() = choices.selectedItem as? String

    val shownValues: List<String>
        get() = choices.shownValues

    val filterText: String
        get() = choices.filter

    init {
        choices.keepFilter = { isPopupVisible }
        renderer = ChoiceCellRenderer(labelOf)
        setEditor(labelEditor)
        setEditable(true)
        labelEditor.field.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = typed()
            override fun removeUpdate(event: DocumentEvent) = typed()
            override fun changedUpdate(event: DocumentEvent) = Unit
        })
        labelEditor.field.addFocusListener(object : FocusAdapter() {
            override fun focusLost(event: FocusEvent) {
                if (!event.isTemporary) commitText()
            }
        })
        labelEditor.addActionListener { commitText() }
        addPopupMenuListener(object : PopupMenuListener {
            override fun popupMenuWillBecomeVisible(event: PopupMenuEvent) = Unit
            override fun popupMenuWillBecomeInvisible(event: PopupMenuEvent) {
                if (!refreshingPopup) labelEditor.frozen { choices.clearFilter() }
            }
            override fun popupMenuCanceled(event: PopupMenuEvent) = Unit
        })
        labelEditor.setItem(choices.selectedItem)
    }

    fun select(value: String?) {
        choices.selectedItem = value?.takeIf { it in values }
        labelEditor.setItem(choices.selectedItem)
    }

    fun commitText() {
        choices.selectedItem = labelEditor.field.text
        labelEditor.setItem(choices.selectedItem)
    }

    private fun typed() {
        if (labelEditor.settingText) return
        val text = labelEditor.field.text
        labelEditor.frozen { choices.filterBy(text) }
        if (isShowing) refreshPopup()
    }

    private fun refreshPopup() {
        refreshingPopup = true
        try {
            if (isPopupVisible) hidePopup()
            if (choices.size > 0) showPopup()
        } finally {
            refreshingPopup = false
        }
    }

    private class LabelEditor(private val labelOf: (String) -> String) : BasicComboBoxEditor() {
        private var frozenDepth = 0

        var settingText = false
            private set

        val field: JTextField
            get() = editor

        override fun setItem(anObject: Any?) {
            if (frozenDepth > 0) return
            val shown = (anObject as? String)?.let(labelOf).orEmpty()
            if (editor.text == shown) return
            settingText = true
            try {
                editor.text = shown
            } finally {
                settingText = false
            }
        }

        override fun getItem(): Any = editor.text

        fun frozen(block: () -> Unit) {
            frozenDepth++
            try {
                block()
            } finally {
                frozenDepth--
            }
        }
    }
}

internal class FilterChoiceModel(
    private val values: List<String>,
    labelOf: (String) -> String
) : AbstractListModel<String>(), ComboBoxModel<String> {
    private val labels: Map<String, String> = values.associateWith(labelOf)
    private var selected: String? = null
    private var shown: List<String> = values

    var keepFilter: () -> Boolean = { false }

    var filter: String = ""
        private set

    val shownValues: List<String>
        get() = shown

    override fun getSize(): Int = shown.size

    override fun getElementAt(index: Int): String? = shown.getOrNull(index)

    override fun getSelectedItem(): Any? = selected

    override fun setSelectedItem(item: Any?) {
        val text = item?.toString()
        if (text == null) {
            selected = null
        } else {
            resolve(text)?.let { selected = it }
        }
        if (!keepFilter()) resetFilter()
        fireContentsChanged(this, -1, -1)
    }

    fun filterBy(text: String) {
        val query = text.trim()
        if (query == filter) return
        filter = query
        shown = matches(query)
        fireContentsChanged(this, 0, maxOf(values.size - 1, 0))
    }

    fun clearFilter() {
        if (filter.isEmpty()) return
        resetFilter()
        fireContentsChanged(this, 0, maxOf(values.size - 1, 0))
    }

    fun matches(query: String): List<String> {
        val needle = query.trim()
        if (needle.isEmpty()) return values
        return values.filter { value ->
            value.contains(needle, ignoreCase = true) || labels.getValue(value).contains(needle, ignoreCase = true)
        }
    }

    fun resolve(text: String): String? {
        val query = text.trim()
        if (query.isEmpty()) return null
        values.firstOrNull { it == query }?.let { return it }
        values.firstOrNull { it.equals(query, ignoreCase = true) }?.let { return it }
        values.firstOrNull { labels.getValue(it).equals(query, ignoreCase = true) }?.let { return it }
        return matches(query).singleOrNull()
    }

    private fun resetFilter() {
        filter = ""
        shown = values
    }
}
