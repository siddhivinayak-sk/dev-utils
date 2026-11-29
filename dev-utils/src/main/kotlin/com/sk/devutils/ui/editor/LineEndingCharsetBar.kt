package com.sk.devutils.ui.editor

import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import java.awt.Component
import java.awt.FlowLayout
import java.nio.charset.Charset
import javax.swing.DefaultListCellRenderer
import javax.swing.JComboBox
import javax.swing.JList
import javax.swing.JPanel

class LineEndingCharsetBar(
    private val onLineEnding: (LineEnding) -> Unit,
    private val onCharset: (Charset) -> Boolean
) : JPanel(FlowLayout(FlowLayout.RIGHT, GAP, 0)) {

    private val lineEndingBox = JComboBox(LineEnding.entries.toTypedArray())
    private val charsetBox = JComboBox(EditorCharsets.selectable.toTypedArray())
    private var updating = false
    private var shownCharset: Charset = Charsets.UTF_8

    init {
        isOpaque = false
        lineEndingBox.renderer = labelRenderer { value, list -> lineEndingLabel(value as? LineEnding, list) }
        charsetBox.renderer = labelRenderer { value, _ -> (value as? Charset)?.name().orEmpty() }
        lineEndingBox.toolTipText = Messages.text("editor.lineEnding.label")
        charsetBox.toolTipText = Messages.text("editor.charset.label")
        lineEndingBox.addActionListener { lineEndingSelected() }
        charsetBox.addActionListener { charsetSelected() }
        lineEndingBox.accessibleContext.accessibleName = Messages.text("editor.lineEnding.accessible")
        charsetBox.accessibleContext.accessibleName = Messages.text("editor.charset.accessible")
        add(lineEndingBox)
        add(charsetBox)
    }

    val selectedLineEnding: LineEnding
        get() = lineEndingBox.selectedItem as? LineEnding ?: LineEnding.LF

    val selectedCharset: Charset
        get() = shownCharset

    var detectedText: String = ""
        private set

    fun display(lineEnding: LineEnding, detectedLineEnding: LineEnding, charset: Charset, detectedCharset: Charset) {
        updating = true
        try {
            lineEndingBox.selectedItem = lineEnding
            if ((0 until charsetBox.itemCount).none { charsetBox.getItemAt(it) == charset }) charsetBox.addItem(charset)
            charsetBox.selectedItem = charset
            shownCharset = charset
            detectedText = Messages.text("editor.detected", detectedLineEnding.name, detectedCharset.name())
            lineEndingBox.toolTipText = Messages.text(
                "editor.lineEnding.tooltip",
                lineEndingLabel(lineEnding, list = true),
                lineEndingLabel(detectedLineEnding, list = true)
            )
            charsetBox.toolTipText = Messages.text("editor.charset.tooltip", charset.name(), detectedCharset.name())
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

    private fun lineEndingLabel(value: LineEnding?, list: Boolean): String = when {
        value == null -> ""
        list -> Messages.text("editor.lineEnding." + value.name.lowercase())
        else -> value.name
    }

    private fun labelRenderer(label: (Any?, Boolean) -> String): DefaultListCellRenderer = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component = super.getListCellRendererComponent(list, label(value, index >= 0), index, isSelected, cellHasFocus)
    }

    private companion object {
        const val GAP = 6
    }
}
