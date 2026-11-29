package com.sk.devutils.ui.preset

import com.sk.devutils.app.MasterPasswordControl
import com.sk.devutils.app.PresetService
import com.sk.devutils.app.ProtectionState
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.persist.Preset
import com.sk.devutils.ui.shell.UtilityTab
import java.awt.Component
import java.util.concurrent.CompletableFuture
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

data class SavePresetDefaults(
    val key: String,
    val description: String,
    val includeInput: Boolean,
    val includeInputEnabled: Boolean,
    val note: String? = null,
    val securityLink: SaveSecurityLink? = null
)

class SaveSecurityLink(val applies: () -> Boolean, val open: (Component) -> Unit)

class PresetSecurity(
    val unlock: UnlockPrompt,
    val openSettings: (Component) -> Unit
) {
    val control: MasterPasswordControl get() = unlock.control

    val unprotected: Boolean get() = control.state == ProtectionState.OFF
}

data class SavePresetInput(val key: String, val description: String, val includeInput: Boolean) {
    override fun toString(): String = "SavePresetInput(key=$key, includeInput=$includeInput)"
}

sealed interface SavePresetResult {
    data class Saved(val preset: Preset) : SavePresetResult

    data class Rejected(val message: String) : SavePresetResult
}

interface PresetPrompts {
    fun confirmUpdate(parent: Component, key: String): Boolean

    fun saveAs(
        parent: Component,
        defaults: SavePresetDefaults,
        submit: (SavePresetInput) -> CompletableFuture<SavePresetResult>
    )

    fun inform(parent: Component, message: String)
}

class PresetSupport(
    val service: PresetService,
    val retitle: (UtilityTab, String) -> Unit,
    val prompts: PresetPrompts = SwingPresetPrompts(),
    val security: PresetSecurity? = null
)

class SwingPresetPrompts : PresetPrompts {

    override fun confirmUpdate(parent: Component, key: String): Boolean =
        DialogSupport.confirm(
            parent,
            Messages.text("preset.confirm.update.message", key),
            Messages.text("preset.confirm.update.title"),
            JOptionPane.YES_NO_OPTION,
            JOptionPane.QUESTION_MESSAGE
        ) == JOptionPane.YES_OPTION

    override fun saveAs(
        parent: Component,
        defaults: SavePresetDefaults,
        submit: (SavePresetInput) -> CompletableFuture<SavePresetResult>
    ) {
        val dialog = SavePresetDialog(SwingUtilities.getWindowAncestor(parent), SavePresetController(defaults, submit))
        dialog.setLocationRelativeTo(parent)
        dialog.isVisible = true
    }

    override fun inform(parent: Component, message: String) {
        DialogSupport.message(parent, message, Messages.text("preset.save.title"), JOptionPane.INFORMATION_MESSAGE)
    }
}
