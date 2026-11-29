package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.editor.EditorCharsets
import com.sk.devutils.ui.shell.AppFileChooser
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.BorderLayout
import java.awt.Component
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Path
import java.util.Locale
import javax.swing.BorderFactory
import javax.swing.JComboBox
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.filechooser.FileNameExtensionFilter

data class FileChoice(val path: Path, val charset: Charset)

interface TabFileDialogs {
    fun chooseLoad(parent: Component, defaultCharset: Charset, withCharset: Boolean): FileChoice?
    fun chooseSave(parent: Component, defaultCharset: Charset): FileChoice?
    fun chooseSaveBinary(parent: Component, suggestedName: String, extension: String): Path?
    fun confirmOverwrite(parent: Component, fileName: String): Boolean
}

class SwingTabFileDialogs : TabFileDialogs {
    private var lastDirectory: File? = null

    override fun chooseLoad(parent: Component, defaultCharset: Charset, withCharset: Boolean): FileChoice? {
        val chooser = chooser("tab.file.load.title")
        val selector = if (withCharset) charsetSelector(defaultCharset).also { chooser.accessory = it.first } else null
        if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return null
        return choiceOf(chooser, selector?.second?.selectedItem as? Charset ?: defaultCharset)
    }

    override fun chooseSave(parent: Component, defaultCharset: Charset): FileChoice? {
        val chooser = chooser("tab.file.save.title")
        val selector = charsetSelector(defaultCharset)
        chooser.accessory = selector.first
        if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) return null
        return choiceOf(chooser, selector.second.selectedItem as? Charset ?: defaultCharset)
    }

    override fun chooseSaveBinary(parent: Component, suggestedName: String, extension: String): Path? {
        val chooser = chooser("tab.file.save.title")
        val suffix = extension.trim().trimStart('.')
        val filter = if (suffix.isEmpty()) {
            null
        } else {
            FileNameExtensionFilter(Messages.text("tab.file.save.filter", suffix.uppercase(Locale.ROOT), suffix), suffix)
        }
        filter?.let {
            chooser.addChoosableFileFilter(it)
            chooser.fileFilter = it
        }
        chooser.selectedFile = File(lastDirectory ?: chooser.currentDirectory, suggestedName)
        if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) return null
        val file = chooser.selectedFile ?: return null
        lastDirectory = file.parentFile
        val named = if (filter != null && chooser.fileFilter === filter && file.extension.isEmpty()) {
            File(file.parentFile, file.name + "." + suffix)
        } else {
            file
        }
        return named.toPath()
    }

    override fun confirmOverwrite(parent: Component, fileName: String): Boolean =
        DialogSupport.confirm(
            parent,
            Messages.text("editor.save.overwrite", fileName),
            Messages.text("tab.file.save.title"),
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE
        ) == JOptionPane.YES_OPTION

    private fun chooser(titleKey: String): JFileChooser {
        val chooser = AppFileChooser(lastDirectory)
        chooser.dialogTitle = Messages.text(titleKey)
        chooser.isMultiSelectionEnabled = false
        return chooser
    }

    private fun choiceOf(chooser: JFileChooser, charset: Charset): FileChoice? {
        val file = chooser.selectedFile ?: return null
        lastDirectory = file.parentFile
        return FileChoice(file.toPath(), charset)
    }

    private fun charsetSelector(defaultCharset: Charset): Pair<JPanel, JComboBox<Charset>> {
        val choices = (listOf(defaultCharset) + EditorCharsets.selectable).distinct()
        val combo = JComboBox(choices.toTypedArray())
        combo.selectedItem = defaultCharset
        val label = JLabel(Messages.text("editor.charset.label"))
        label.labelFor = combo
        val panel = JPanel(BorderLayout(0, ACCESSORY_GAP))
        panel.border = BorderFactory.createEmptyBorder(0, ACCESSORY_GAP, 0, 0)
        panel.add(label, BorderLayout.NORTH)
        panel.add(combo, BorderLayout.CENTER)
        return panel to combo
    }

    private companion object {
        const val ACCESSORY_GAP = 6
    }
}
