package com.sk.devutils.ui.editor

import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import java.awt.Component
import java.awt.FlowLayout
import java.nio.charset.Charset
import javax.swing.DefaultListCellRenderer
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel

class LineEndingCharsetBar(
    private val onLineEnding: (LineEnding) -> Unit,
    private val onCharset: (Charset) -> Boolean
) : JPanel(FlowLayout(FlowLayout.RIGHT, GAP, 0)) {

    private val detectedLabel = JLabel()
    private val lineEndingBox = JComboBox(LineEnding.entries.toTypedArray())
    private val charsetBox = JComboBox(EditorCharsets.selectable.toTypedArray())
    private var updating = false
    private var shownCharset: Charset = Charsets.UTF_8

    init {
        isOpaque = false
        lineEndingBox.renderer = labelRenderer { value -> lineEndingLabel(value as? LineEnding) }
        charsetBox.renderer = labelRenderer { value -> (value as? Charset)?.name().orEmpty() }
        lineEndingBox.toolTipText = Messages.text("editor.lineEnding.label")
        charsetBox.toolTipText = Messages.text("editor.charset.label")
        lineEndingBox.addActionListener { lineEndingSelected() }
        charsetBox.addActionListener { charsetSelected() }
        lineEndingBox.accessibleContext.accessibleName = Messages.text("editor.lineEnding.accessible")
        charsetBox.accessibleContext.accessibleName = Messages.text("editor.charset.accessible")
        add(detectedLabel)
        add(JLabel(Messages.text("editor.lineEnding.label")).apply { labelFor = lineEndingBox })
        add(lineEndingBox)
        add(JLabel(Messages.text("editor.charset.label")).apply { labelFor = charsetBox })
        add(charsetBox)
    }

    val selectedLineEnding: LineEnding
        get() = lineEndingBox.selectedItem as? LineEnding ?: LineEnding.LF

    val selectedCharset: Charset
        get() = shownCharset

    fun display(lineEnding: LineEnding, detectedLineEnding: LineEnding, charset: Charset, detectedCharset: Charset) {
        updating = true
        try {
            lineEndingBox.selectedItem = lineEnding
            if ((0 until charsetBox.itemCount).none { charsetBox.getItemAt(it) == charset }) charsetBox.addItem(charset)
            charsetBox.selectedItem = charset
            shownCharset = charset
            detectedLabel.text = Messages.text("editor.detected", detectedLineEnding.name, detectedCharset.name())
        } finally {
            updating = false
        }
    }

    private fun lineEndingSelected() {
        if (updating) return
        onLineEnding(selectedLineEnding)
    }

    private fun charsetSelected() {
        if (updating) return
        val target = charsetBox.selectedItem as? Charset ?: return
        if (target == shownCharset) return
        if (onCharset(target)) {
            shownCharset = target
        } else {
            updating = true
            try {
                charsetBox.selectedItem = shownCharset
            } finally {
                updating = false
            }
        }
    }

    private fun lineEndingLabel(value: LineEnding?): String =
        value?.let { Messages.text("editor.lineEnding." + it.name.lowercase()) }.orEmpty()

    private fun labelRenderer(label: (Any?) -> String): DefaultListCellRenderer = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component = super.getListCellRendererComponent(list, label(value), index, isSelected, cellHasFocus)
    }

    private companion object {
        const val GAP = 6
    }
}
