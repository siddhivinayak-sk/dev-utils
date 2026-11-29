package com.sk.devutils.ui.preset

import com.sk.devutils.app.PresetService
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.PresetBundleCodec
import com.sk.devutils.persist.PresetSummary
import com.sk.devutils.persist.RecipeStore
import com.sk.devutils.ui.settings.PasswordDialogs
import com.sk.devutils.ui.shell.AppFileChooser
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.util.spi.UtilityDescriptor
import java.awt.Color
import java.awt.Component
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Window
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.filechooser.FileNameExtensionFilter

class SwingPresetTransfer(
    private val service: PresetService,
    private val utilityName: (String) -> String,
    private val descriptorFor: (String) -> UtilityDescriptor?,
    private val recipeStore: RecipeStore?,
    private val unlock: UnlockPrompt?,
    private val codec: PresetBundleCodec = PresetBundleCodec(),
    private val files: BundleFileChooser = BundleFileChooser(),
    private val importPrompts: ImportPrompts = SwingImportPrompts(files),
    private val exportPrompts: ExportPrompts = SwingExportPrompts(files)
) : PresetTransfer {

    override fun exportPresets(parent: Component?, presets: List<PresetSummary>) {
        val store = recipeStore
        val controller = ExportPresetsController(
            service = service,
            utilityName = utilityName,
            recipes = store?.let { source -> { source.list() } },
            unlock = unlock,
            codec = codec
        )
        ExportPresetsDialog.show(windowOf(parent), controller, presets.map { it.preset.id }, exportPrompts)
    }

    override fun importPresets(parent: Component?): CompletableFuture<Unit> =
        ImportPresetsController(
            service = service,
            descriptorFor = descriptorFor,
            recipeStore = recipeStore,
            unlock = unlock,
            prompts = importPrompts,
            codec = codec
        ).run(parent).thenApply { }
}

class BundleFileChooser {

    private var directory: File? = null

    fun chooseSave(parent: Component?, defaultName: String): Path? {
        val chooser = chooser(Messages.text("preset.export.file.title"))
        chooser.selectedFile = File(directory ?: chooser.currentDirectory, defaultName)
        while (true) {
            if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) return null
            val chosen = chooser.selectedFile?.toPath() ?: return null
            val path = ExportPresetsController.withExtension(chosen)
            directory = path.parent?.toFile()
            if (!Files.exists(path) || confirmReplace(parent, path)) return path
        }
    }

    fun chooseOpen(parent: Component?): Path? {
        val chooser = chooser(Messages.text("preset.import.file.title"))
        directory?.let { chooser.currentDirectory = it }
        if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return null
        val path = chooser.selectedFile?.toPath() ?: return null
        directory = path.parent?.toFile()
        return path
    }

    private fun chooser(title: String): JFileChooser =
        AppFileChooser().apply {
            dialogTitle = title
            fileFilter = FileNameExtensionFilter(Messages.text("preset.file.filter"), YAML, YML)
            isAcceptAllFileFilterUsed = true
            accessibleContext.accessibleName = title
        }

    private fun confirmReplace(parent: Component?, path: Path): Boolean =
        DialogSupport.confirm(
            parent,
            Messages.text("preset.export.file.replace", path.fileName?.toString() ?: path.toString()),
            Messages.text("preset.export.title"),
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE
        ) == JOptionPane.YES_OPTION

    private companion object {
        const val YAML = "yaml"
        const val YML = "yml"
    }
}

class SwingExportPrompts(private val files: BundleFileChooser = BundleFileChooser()) : ExportPrompts {

    override fun chooseFile(parent: Component?, defaultName: String): Path? = files.chooseSave(parent, defaultName)

    override fun inform(parent: Component?, message: String) {
        DialogSupport.message(parent, message, Messages.text("preset.export.title"), JOptionPane.INFORMATION_MESSAGE)
    }
}

class SwingImportPrompts(private val files: BundleFileChooser = BundleFileChooser()) : ImportPrompts {

    override fun chooseFile(parent: Component?): Path? = files.chooseOpen(parent)

    override fun askPassphrase(parent: Component?, secretCount: Int, wrong: Boolean): PassphraseReply {
        val field = JPasswordField(FIELD_COLUMNS)
        field.accessibleContext.accessibleName = Messages.text("preset.import.passphrase.accessible")
        val label = JLabel(Messages.text("preset.import.passphrase")).apply { labelFor = field }
        val panel = JPanel(GridBagLayout())
        val message = Messages.text("preset.import.passphrase.message", secretCount)
        panel.add(JLabel(message).apply { accessibleContext.accessibleName = message }, span(0))
        if (wrong) {
            val problem = Messages.text("preset.import.passphrase.wrong")
            panel.add(
                JLabel(problem).apply {
                    foreground = UIManager.getColor(ERROR_COLOR_KEY) ?: FALLBACK_ERROR_COLOR
                    accessibleContext.accessibleName = problem
                },
                span(1)
            )
        }
        panel.add(label, cell(0, 2, 0.0))
        panel.add(field, cell(1, 2, 1.0))
        val choices = arrayOf<Any>(
            Messages.text(if (wrong) "preset.import.passphrase.retry" else "preset.import.passphrase.ok"),
            Messages.text("preset.import.passphrase.skip"),
            Messages.text("preset.import.passphrase.cancel")
        )
        val pane = JOptionPane(panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, choices, choices[0])
        val title = Messages.text("preset.import.passphrase.title")
        val dialog = DialogSupport.create(pane, PasswordDialogs.owner(parent), title)
        dialog.accessibleContext.accessibleName = title
        dialog.addWindowFocusListener(object : WindowAdapter() {
            override fun windowGainedFocus(event: WindowEvent?) {
                field.requestFocusInWindow()
            }
        })
        try {
            dialog.isVisible = true
        } finally {
            dialog.dispose()
        }
        val reply = when (pane.value) {
            choices[0] -> PassphraseReply.Entered(field.password)
            choices[1] -> PassphraseReply.WithoutSecrets
            else -> PassphraseReply.Cancel
        }
        field.text = ""
        return reply
    }

    override fun showError(parent: Component?, message: String) {
        DialogSupport.message(parent, message, Messages.text("preset.import.title"), JOptionPane.WARNING_MESSAGE)
    }

    override fun preview(parent: Component?, preview: ImportPreview) {
        val owner = windowOf(parent)
        val dialog = ImportPresetsDialog(owner, preview)
        dialog.isVisible = true
        if (!preview.finished.isDone) preview.cancel()
        preview.finished.getNow(null)?.let { showSummary(parent, it) }
    }

    override fun showSummary(parent: Component?, summary: ImportSummary) {
        DialogSupport.message(parent, summary.text(), Messages.text("preset.import.summary.title"), JOptionPane.INFORMATION_MESSAGE)
    }

    private fun span(row: Int): GridBagConstraints = cell(0, row, 1.0).apply { gridwidth = 2 }

    private fun cell(column: Int, row: Int, weight: Double): GridBagConstraints =
        GridBagConstraints().apply {
            gridx = column
            gridy = row
            weightx = weight
            anchor = GridBagConstraints.LINE_START
            fill = if (weight > 0) GridBagConstraints.HORIZONTAL else GridBagConstraints.NONE
            insets = Insets(GAP, GAP, GAP, GAP)
        }

    private companion object {
        const val FIELD_COLUMNS = 24
        const val GAP = 4
        const val ERROR_COLOR_KEY = "Component.error.focusedBorderColor"
        val FALLBACK_ERROR_COLOR = Color(0xC0, 0x30, 0x30)
    }
}

internal fun windowOf(parent: Component?): Window? =
    when (parent) {
        null -> null
        is Window -> parent
        else -> SwingUtilities.getWindowAncestor(parent)
    }
