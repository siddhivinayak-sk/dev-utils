package com.sk.devutils.ui.http

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.AppFileChooser
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.util.http.CollectionLocation
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.HttpWarning
import java.awt.Component
import java.awt.Font
import java.awt.Dimension
import java.awt.Insets
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.DefaultListCellRenderer
import javax.swing.JComboBox
import javax.swing.JButton
import javax.swing.JSplitPane
import javax.swing.JComponent
import javax.swing.JFileChooser
import javax.swing.JList
import javax.swing.JOptionPane
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.SwingUtilities

class FlagToken : CancellationToken {
    @Volatile
    var flag: Boolean = false

    override val cancelled: Boolean get() = flag
}

internal object HttpUi {

    fun iconButton(key: String, icon: String, action: () -> Unit): JButton =
        JButton(ActionIcons.icon(icon)).apply {
            name = key
            toolTipText = Messages.text(key)
            accessibleContext.accessibleName = toolTipText
            margin = Insets(4, 4, 4, 4)
            putClientProperty("JButton.buttonType", "toolBarButton")
            addActionListener { action() }
        }

    fun splitPane(orientation: Int, first: JComponent, second: JComponent, ratio: Double = 0.5): JSplitPane =
        JSplitPane(orientation, first, second).apply {
            resizeWeight = ratio
            isContinuousLayout = true
            isOneTouchExpandable = true
            addComponentListener(object : ComponentAdapter() {
                override fun componentResized(e: ComponentEvent) {
                    val extent = if (orientation == JSplitPane.VERTICAL_SPLIT) height else width
                    if (extent <= 0) return
                    setDividerLocation(ratio)
                    removeComponentListener(this)
                }
            })
        }

    data class CollectionDestination(val location: CollectionLocation, val label: String) {
        override fun toString(): String = label
    }

    fun destinationBox(
        choices: List<Pair<CollectionLocation, String>>,
        initial: CollectionLocation? = null
    ): JComboBox<CollectionDestination> =
        JComboBox(choices.map { CollectionDestination(it.first, it.second) }.toTypedArray()).apply {
            choices.indexOfFirst { it.first == initial }.takeIf { it >= 0 }?.let { selectedIndex = it }
            maximumRowCount = 16
            preferredSize = Dimension(preferredSize.width.coerceIn(320, 560), preferredSize.height)
            accessibleContext.accessibleName = Messages.text("http.collections.destination")
            addActionListener { toolTipText = selectedItem?.toString() }
            toolTipText = selectedItem?.toString()
        }

    fun <T : Enum<T>> choiceLabels(box: JComboBox<T>, group: String) {
        box.renderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>?,
                value: Any?,
                index: Int,
                isSelected: Boolean,
                cellHasFocus: Boolean
            ): Component {
                val text = (value as? Enum<*>)?.let { Messages.textOrNull("http.choice.$group.${it.name.lowercase()}") ?: it.name }
                return super.getListCellRendererComponent(list, text.orEmpty(), index, isSelected, cellHasFocus)
            }
        }
    }

    fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
    }

    fun confirmBlocking(parent: Component?, message: String, title: String): Boolean {
        var answer = false
        val ask = {
            answer = DialogSupport.confirm(
                parent, message, title, JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE
            ) == JOptionPane.OK_OPTION
        }
        if (SwingUtilities.isEventDispatchThread()) ask() else SwingUtilities.invokeAndWait(ask)
        return answer
    }

    fun hook(parent: Component?): HttpSafetyHook = HttpSafetyHook { warning ->
        confirmBlocking(parent, warningText(warning), Messages.text("http.warning.title"))
    }

    fun warningText(warning: HttpWarning): String = when (warning) {
        is HttpWarning.PlainHttpCredentials -> Messages.text("http.warning.plainCredentials", warning.uri)
        is HttpWarning.PlainHttp -> Messages.text("http.warning.plain", warning.uri)
        is HttpWarning.PrivateAddress -> Messages.text("http.warning.private", warning.host)
    }

    fun error(parent: Component?, message: String) {
        onEdt {
            DialogSupport.message(parent, message, Messages.text("http.error.title"), JOptionPane.ERROR_MESSAGE)
        }
    }

    fun info(parent: Component?, message: String) {
        onEdt {
            DialogSupport.message(parent, message, Messages.text("http.title"), JOptionPane.INFORMATION_MESSAGE)
        }
    }

    fun readOnlyArea(accessibleName: String, rows: Int = 0): JTextArea {
        val area = JTextArea(rows, 0)
        area.isEditable = false
        area.font = Font(Font.MONOSPACED, Font.PLAIN, area.font.size)
        area.accessibleContext.accessibleName = accessibleName
        return area
    }

    fun editArea(accessibleName: String, rows: Int = 0): JTextArea {
        val area = JTextArea(rows, 0)
        area.font = Font(Font.MONOSPACED, Font.PLAIN, area.font.size)
        area.accessibleContext.accessibleName = accessibleName
        return area
    }

    fun scroll(component: JComponent): JScrollPane = JScrollPane(component)

    fun chooseOpen(parent: Component?): Path? {
        val chooser = AppFileChooser()
        return if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile.toPath() else null
    }

    fun chooseSave(parent: Component?, suggested: String): Path? {
        val chooser = AppFileChooser()
        chooser.selectedFile = java.io.File(suggested)
        return if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile.toPath() else null
    }

    fun saveText(parent: Component?, text: String, suggested: String): Boolean {
        val path = chooseSave(parent, suggested) ?: return false
        return try {
            Files.writeString(path, text, StandardCharsets.UTF_8)
            true
        } catch (e: java.io.IOException) {
            error(parent, e.message ?: e.javaClass.simpleName)
            false
        }
    }

    fun background(name: String, block: () -> Unit): Thread =
        Thread(block, name).apply {
            isDaemon = true
            start()
        }

    fun failureText(e: Throwable): String = e.message ?: e.javaClass.simpleName
}
