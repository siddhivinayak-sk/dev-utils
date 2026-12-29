package com.sk.devutils.ui.convert

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.editor.EditorRole
import com.sk.devutils.ui.editor.RichEditor
import com.sk.devutils.ui.tab.UtilityExampleTarget
import com.sk.devutils.util.convert.ColorCodec
import com.sk.devutils.util.spi.UtilityExample
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import javax.swing.JColorChooser
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class ColorPanel : JPanel(BorderLayout(8, 8)), UtilityExampleTarget, AutoCloseable {
    val input = JTextField("#336699")
    val chooser = JColorChooser(Color(0x33, 0x66, 0x99))
    val output = RichEditor(EditorRole.OUTPUT, withExample = false).apply { preferredSize = Dimension(0, 180) }
    val error = JLabel()
    private var updating = false

    init {
        val label = JLabel(Messages.text("utility.color.input"))
        label.labelFor = input
        input.accessibleContext.accessibleName = label.text
        val entry = JPanel(BorderLayout(8, 0))
        entry.add(label, BorderLayout.WEST)
        entry.add(input, BorderLayout.CENTER)
        val bottom = JPanel(BorderLayout(0, 4))
        output.textArea.accessibleContext.accessibleName = Messages.text("utility.color.output")
        bottom.add(error, BorderLayout.NORTH)
        bottom.add(output, BorderLayout.CENTER)
        add(entry, BorderLayout.NORTH)
        add(chooser, BorderLayout.CENTER)
        add(bottom, BorderLayout.SOUTH)
        input.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = updateFromInput()
            override fun removeUpdate(event: DocumentEvent) = updateFromInput()
            override fun changedUpdate(event: DocumentEvent) = Unit
        })
        chooser.selectionModel.addChangeListener {
            if (!updating) {
                updating = true
                try {
                    input.text = ColorCodec.formats(chooser.color).getValue("HEXA")
                    showColor(chooser.color)
                } finally {
                    updating = false
                }
            }
        }
        updateFromInput()
    }

    private fun updateFromInput() {
        if (updating) return
        val color = ColorCodec.parse(input.text)
        if (color == null) {
            output.text = ""
            error.text = Messages.text("utility.color.error.input")
            return
        }
        updating = true
        try {
            chooser.color = color
            showColor(color)
        } finally {
            updating = false
        }
    }

    private fun showColor(color: Color) {
        error.text = ""
        output.text = ColorCodec.formats(color).entries.joinToString("\n") { (name, value) -> "$name: $value" }
    }

    override fun close() = output.close()

    override fun loadExample(example: UtilityExample): Boolean {
        if (ColorCodec.parse(example.input) == null) return false
        input.text = example.input
        return true
    }
}
