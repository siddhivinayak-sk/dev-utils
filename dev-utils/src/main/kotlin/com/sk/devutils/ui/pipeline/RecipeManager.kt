package com.sk.devutils.ui.pipeline

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.PipelineStep
import com.sk.devutils.persist.Recipe
import com.sk.devutils.persist.RecipeStore
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.FlowLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel

class RecipeManager(
    private val store: RecipeStore,
    private val steps: () -> List<PipelineStep>,
    private val onLoad: (Recipe) -> Unit
) : JPanel(FlowLayout(FlowLayout.LEADING)) {

    private val names = DefaultComboBoxModel<String>()
    private val nameBox = JComboBox(names)
    private val saveButton = JButton(Messages.text("recipe.save"))
    private val loadButton = JButton(Messages.text("recipe.load"))
    private val deleteButton = JButton(Messages.text("recipe.delete"))
    private val statusLabel = JLabel()

    init {
        nameBox.isEditable = true
        nameBox.prototypeDisplayValue = NAME_PROTOTYPE
        val label = JLabel(Messages.text("recipe.label"))
        label.labelFor = nameBox
        nameBox.accessibleContext.accessibleName = Messages.text("recipe.label")
        add(label)
        add(nameBox)
        add(saveButton)
        add(loadButton)
        add(deleteButton)
        add(statusLabel)
        saveButton.addActionListener { save() }
        loadButton.addActionListener { load() }
        deleteButton.addActionListener { delete() }
        refresh()
    }

    val status: String get() = statusLabel.text.orEmpty()

    fun refresh() {
        val typed = currentName()
        val available = guarded("list") { store.names() } ?: return
        names.removeAllElements()
        available.forEach { names.addElement(it) }
        nameBox.selectedItem = typed.ifEmpty { null }
    }

    fun save() {
        val name = currentName()
        if (name.isEmpty()) return report(Messages.text("recipe.name.blank"))
        val current = steps()
        if (current.size < PipelineDraft.MIN_STEPS) {
            return report(Messages.text("recipe.minimum", PipelineDraft.MIN_STEPS.toString()))
        }
        val saved = guarded("save") { store.save(name, current) }
        if (saved == null) return report(Messages.text("recipe.save.failed", name))
        refresh()
        nameBox.selectedItem = saved.name
        report(Messages.text("recipe.saved", saved.name))
    }

    fun load() {
        val name = currentName()
        if (name.isEmpty()) return report(Messages.text("recipe.name.blank"))
        val recipe = guarded("load") { store.load(name) }
        if (recipe == null) return report(Messages.text("recipe.missing", name))
        onLoad(recipe)
        report(Messages.text("recipe.loaded", recipe.name))
    }

    fun delete() {
        val name = currentName()
        if (name.isEmpty()) return report(Messages.text("recipe.name.blank"))
        if (!confirmDelete(name)) return
        val deleted = guarded("delete") { store.delete(name) } ?: false
        if (!deleted) return report(Messages.text("recipe.delete.failed", name))
        nameBox.selectedItem = null
        refresh()
        report(Messages.text("recipe.deleted", name))
    }

    private fun confirmDelete(name: String): Boolean =
        DialogSupport.confirm(
            this,
            Messages.text("recipe.delete.confirm.message", name),
            Messages.text("recipe.delete.confirm.title"),
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE
        ) == JOptionPane.YES_OPTION

    private fun currentName(): String {
        val edited = nameBox.editor?.item?.toString()
        return (edited ?: nameBox.selectedItem?.toString()).orEmpty().trim()
    }

    private fun report(message: String) {
        statusLabel.text = message
    }

    private inline fun <T> guarded(stage: String, block: () -> T): T? =
        try {
            block()
        } catch (failure: RuntimeException) {
            AppLogger.warn("error=${failure.javaClass.name} stage=recipe-$stage")
            null
        }

    private companion object {
        const val NAME_PROTOTYPE = "Recipe name placeholder text"
    }
}
