package com.sk.devutils.ui.tab

import com.formdev.flatlaf.FlatClientProperties
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.UtilityOption
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.BoxLayout
import javax.swing.JCheckBox
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.ScrollPaneConstants
import javax.swing.JTextField
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class CheckListField(
    val option: UtilityOption.MultiChoice,
    labelOf: (String) -> String,
    private val onChange: (String) -> Unit
) : JPanel(BorderLayout()) {
    private val boxes: Map<String, JCheckBox>
    private var updating = false

    val scrollPane: JScrollPane
    val filterField: JTextField? = if (option.values.size > OptionFormBuilder.FILTER_THRESHOLD) JTextField() else null

    val value: String
        get() = UtilityOption.MultiChoice.format(option.values.filter { boxes.getValue(it).isSelected })

    init {
        isOpaque = false
        val list = JPanel()
        list.layout = BoxLayout(list, BoxLayout.Y_AXIS)
        boxes = option.values.associateWith { entry ->
            val label = labelOf(entry)
            JCheckBox(label).apply {
                accessibleContext.accessibleName = label
                addItemListener { if (!updating) onChange(this@CheckListField.value) }
                list.add(this)
            }
        }
        val scrolls = option.values.size > MAX_VISIBLE_ROWS
        scrollPane = object : JScrollPane(list) {
            override fun getPreferredSize(): Dimension {
                val size = super.getPreferredSize()
                if (!scrolls) return size
                val row = boxes.values.firstOrNull()?.preferredSize?.height ?: return size
                val edge = insets
                val limit = row * MAX_VISIBLE_ROWS + edge.top + edge.bottom
                return Dimension(size.width, minOf(size.height, limit))
            }
        }
        scrollPane.verticalScrollBarPolicy = if (scrolls) {
            ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS
        } else {
            ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER
        }
        scrollPane.horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        boxes.values.firstOrNull()?.let { scrollPane.verticalScrollBar.unitIncrement = it.preferredSize.height }
        filterField?.let { filter ->
            filter.accessibleContext.accessibleName = Messages.text("option.multiChoice.filter", option.label)
            filter.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, Messages.text("option.multiChoice.filter", option.label))
            filter.document.addDocumentListener(object : DocumentListener {
                override fun insertUpdate(event: DocumentEvent) = applyFilter()
                override fun removeUpdate(event: DocumentEvent) = applyFilter()
                override fun changedUpdate(event: DocumentEvent) = Unit
                private fun applyFilter() {
                    val query = filter.text.trim()
                    boxes.forEach { (entry, box) ->
                        box.isVisible = entry.contains(query, ignoreCase = true) ||
                            box.text.contains(query, ignoreCase = true)
                    }
                    list.revalidate()
                    list.repaint()
                }
            })
            add(filter, BorderLayout.NORTH)
        }
        add(scrollPane, BorderLayout.CENTER)
    }

    fun box(entry: String): JCheckBox? = boxes[entry]

    fun setValue(text: String) {
        val chosen = option.selectionOf(text).toSet()
        updating = true
        try {
            boxes.forEach { (entry, box) -> box.isSelected = entry in chosen }
        } finally {
            updating = false
        }
    }

    companion object {
        const val MAX_VISIBLE_ROWS = 6
    }
}
