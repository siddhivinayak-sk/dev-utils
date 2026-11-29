package com.sk.devutils.ui.help

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.Component
import java.awt.Desktop
import java.awt.HeadlessException
import java.io.IOException
import java.net.URI
import javax.swing.JOptionPane

class HelpActions(
    val openUtility: (String) -> Unit = {},
    val loadExample: (String, String) -> Unit = { _, _ -> },
    val browse: (URI) -> Unit = HelpBrowser::browse,
    val confirmBrowse: (Component, URI) -> Boolean = HelpBrowser::confirm
)

object HelpBrowser {
    fun confirm(parent: Component, uri: URI): Boolean =
        DialogSupport.confirm(
            parent,
            Messages.text("help.browse.confirm", uri.toString()),
            Messages.text("help.browse.title"),
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.QUESTION_MESSAGE
        ) == JOptionPane.OK_OPTION

    fun browse(uri: URI) {
        try {
            if (!Desktop.isDesktopSupported()) return
            val desktop = Desktop.getDesktop()
            if (desktop.isSupported(Desktop.Action.BROWSE)) desktop.browse(uri)
        } catch (failure: IOException) {
            warn(failure)
        } catch (failure: UnsupportedOperationException) {
            warn(failure)
        } catch (failure: HeadlessException) {
            warn(failure)
        } catch (failure: SecurityException) {
            warn(failure)
        }
    }

    private fun warn(failure: Exception) {
        AppLogger.warn("component=help stage=browse error=${failure.javaClass.name}")
    }
}
