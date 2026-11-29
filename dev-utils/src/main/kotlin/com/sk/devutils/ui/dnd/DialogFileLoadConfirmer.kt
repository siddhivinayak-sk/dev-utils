package com.sk.devutils.ui.dnd

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.Component
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

class DialogFileLoadConfirmer(private val parent: Component?) : FileLoadConfirmer {
    override fun confirmLargeFile(fileName: String, sizeBytes: Long, thresholdBytes: Long): Boolean {
        if (SwingUtilities.isEventDispatchThread()) return ask(fileName, sizeBytes, thresholdBytes)
        val answer = AtomicBoolean(false)
        return try {
            SwingUtilities.invokeAndWait { answer.set(ask(fileName, sizeBytes, thresholdBytes)) }
            answer.get()
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } catch (failure: InvocationTargetException) {
            false
        }
    }

    private fun ask(fileName: String, sizeBytes: Long, thresholdBytes: Long): Boolean {
        val choice = DialogSupport.confirm(
            parent,
            DropNotices.largeFilePrompt(fileName, sizeBytes, thresholdBytes),
            Messages.text("drop.confirm.title"),
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE
        )
        return choice == JOptionPane.YES_OPTION
    }
}
