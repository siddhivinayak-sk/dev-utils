package com.sk.devutils.ui.help

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.Dialog
import java.awt.Dimension
import java.awt.Window
import javax.swing.JDialog

class HelpSupport(val catalog: HelpCatalog, val actions: HelpActions = HelpActions())

object HelpDialog {
    private const val WIDTH = 680
    private const val HEIGHT = 560

    fun show(owner: Window?, support: HelpSupport, pageId: String = HelpCatalog.GETTING_STARTED_ID): JDialog {
        val dialog = JDialog(owner, Messages.text("help.dialog.title"), Dialog.ModalityType.MODELESS)
        val panel = HelpPanel(support.catalog, support.actions) { dialog.dispose() }
        panel.preferredSize = Dimension(WIDTH, HEIGHT)
        panel.show(pageId)
        dialog.contentPane = panel
        dialog.defaultCloseOperation = JDialog.DISPOSE_ON_CLOSE
        dialog.pack()
        DialogSupport.prepare(dialog, owner)
        dialog.isVisible = true
        return dialog
    }
}
