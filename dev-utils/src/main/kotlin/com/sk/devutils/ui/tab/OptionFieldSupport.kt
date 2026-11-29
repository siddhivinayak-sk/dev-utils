package com.sk.devutils.ui.tab

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.editor.EditorRole
import com.sk.devutils.ui.editor.RichEditor
import com.sk.devutils.ui.key.KeyFieldActions
import com.sk.devutils.ui.key.KeyOptionFileReader
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.util.spi.FileLoad
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dialog
import java.awt.FlowLayout
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ExecutionException
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.SwingWorker
import javax.swing.WindowConstants

sealed interface OptionFileContent {
    data class Loaded(val text: String) : OptionFileContent {
        override fun toString(): String = "Loaded(${text.length} chars)"
    }
    data class Rejected(val message: String) : OptionFileContent
    data object Cancelled : OptionFileContent
}

fun interface OptionFileReader {
    fun read(path: Path): OptionFileContent
}

interface OptionBackground {
    fun <T> run(work: () -> T, done: (Result<T>) -> Unit)

    object Immediate : OptionBackground {
        override fun <T> run(work: () -> T, done: (Result<T>) -> Unit) {
            done(runCatching(work))
        }
    }

    object Worker : OptionBackground {
        override fun <T> run(work: () -> T, done: (Result<T>) -> Unit) {
            val worker = object : SwingWorker<T, Unit>() {
                override fun doInBackground(): T = work()

                override fun done() {
                    done(outcome(this))
                }
            }
            worker.execute()
        }

        private fun <T> outcome(worker: SwingWorker<T, Unit>): Result<T> =
            try {
                Result.success(worker.get())
            } catch (failure: ExecutionException) {
                Result.failure(failure.cause ?: failure)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                Result.failure(interrupted)
            }
    }
}

class TextOptionFileReader(private val limitBytes: Long = DEFAULT_LIMIT_BYTES) : OptionFileReader {
    init {
        require(limitBytes in 0 until Int.MAX_VALUE) { "The file size limit must be from 0 to ${Int.MAX_VALUE - 1} bytes" }
    }

    override fun read(path: Path): OptionFileContent {
        val name = TabFileIo.nameOf(path)
        return try {
            val bytes = readLimited(path, limitBytes) ?: return tooLarge(name, limitBytes)
            OptionFileContent.Loaded(decodeUtf8(bytes))
        } catch (failure: CharacterCodingException) {
            OptionFileContent.Rejected(Messages.text("option.file.notText", name))
        } catch (failure: IOException) {
            AppLogger.warn("error=${failure.javaClass.name} stage=option-file-load")
            OptionFileContent.Rejected(Messages.text("option.file.failed", name))
        }
    }

    companion object {
        const val DEFAULT_LIMIT_BYTES: Long = 1024L * 1024L
        private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

        fun readLimited(path: Path, limitBytes: Long): ByteArray? {
            if (Files.size(path) > limitBytes) return null
            val bytes = Files.newInputStream(path).use { it.readNBytes(limitBytes.toInt() + 1) }
            return if (bytes.size > limitBytes) null else bytes
        }

        fun tooLarge(name: String, limitBytes: Long): OptionFileContent =
            OptionFileContent.Rejected(Messages.text("option.file.tooLarge", name, ByteSizes.human(limitBytes)))

        fun decodeUtf8(bytes: ByteArray): String {
            val start = if (hasBom(bytes)) BOM.size else 0
            return Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, start, bytes.size - start))
                .toString()
        }

        private fun hasBom(bytes: ByteArray): Boolean =
            bytes.size >= BOM.size && BOM.indices.all { bytes[it] == BOM[it] }
    }
}

fun interface SecretTextEditor {
    fun edit(parent: Component, title: String, text: String): String?
}

object DialogSecretTextEditor : SecretTextEditor {
    private const val WIDTH = 640
    private const val HEIGHT = 420
    private const val CANCEL_KEY = "option.secret.edit.cancel"

    override fun edit(parent: Component, title: String, text: String): String? {
        val dialog = JDialog(SwingUtilities.getWindowAncestor(parent), title, Dialog.ModalityType.APPLICATION_MODAL)
        val editor = RichEditor(EditorRole.INPUT)
        editor.text = text
        var result: String? = null
        val ok = JButton(Messages.text("option.secret.edit.ok"))
        ok.addActionListener {
            result = editor.text
            dialog.dispose()
        }
        val cancel = object : AbstractAction(Messages.text("option.secret.edit.cancel")) {
            override fun actionPerformed(event: ActionEvent?) = dialog.dispose()
        }
        val buttons = JPanel(FlowLayout(FlowLayout.TRAILING)).apply {
            add(ok)
            add(JButton(cancel))
        }
        dialog.rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), CANCEL_KEY)
        dialog.rootPane.actionMap.put(CANCEL_KEY, cancel)
        dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        dialog.contentPane.layout = BorderLayout()
        dialog.contentPane.add(editor, BorderLayout.CENTER)
        dialog.contentPane.add(buttons, BorderLayout.SOUTH)
        dialog.setSize(WIDTH, HEIGHT)
        DialogSupport.prepare(dialog, DialogSupport.windowOf(parent), ok)
        try {
            dialog.isVisible = true
        } finally {
            editor.close()
        }
        return result
    }
}

class OptionFieldSupport(
    val clipboard: ClipboardSource = ClipboardImageReader.system,
    val fileDialogs: TabFileDialogs = SwingTabFileDialogs(),
    val secretEditor: SecretTextEditor = DialogSecretTextEditor,
    val fileReaders: Map<FileLoad, OptionFileReader> = DEFAULT_READERS,
    val secretActions: (SecretBlockField) -> List<Action> = KeyFieldActions(null),
    val background: OptionBackground = OptionBackground.Worker
) {

    fun readerFor(mode: FileLoad): OptionFileReader =
        fileReaders[mode] ?: fileReaders[FileLoad.TEXT] ?: TextOptionFileReader()

    fun choose(parent: Component): Path? = fileDialogs.chooseLoad(parent, Charsets.UTF_8, false)?.path

    fun load(parent: Component, mode: FileLoad): OptionFileContent? {
        val path = choose(parent) ?: return null
        return readerFor(mode).read(path)
    }

    companion object {
        val DEFAULT_READERS: Map<FileLoad, OptionFileReader> =
            mapOf(FileLoad.TEXT to TextOptionFileReader(), FileLoad.KEY to KeyOptionFileReader())
    }
}
