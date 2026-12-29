package com.sk.devutils.ui.tab

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridBagLayout
import java.awt.HeadlessException
import java.awt.Image
import java.awt.Toolkit
import java.awt.event.ActionEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Path
import java.util.concurrent.ExecutionException
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.ImageIcon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingConstants
import javax.swing.SwingWorker
import javax.swing.UIManager

class ImageInputPanel(
    private val onOpen: () -> Unit,
    private val onImage: (BinaryInput) -> Unit,
    private val onFiles: (List<Path>) -> Unit,
    private val onClear: () -> Unit,
    private val onReport: (String) -> Unit,
    private val clipboard: ClipboardSource = ClipboardImageReader.system,
    private val loader: (BinaryInput) -> LoadedImage = { ImageInputPreview.load(it) }
) : JPanel(CardLayout()), AutoCloseable {
    private val cards = layout as CardLayout
    private val dropZone = DropZone()
    val dropLabel = JLabel(Messages.text("image.input.drop"), SwingConstants.CENTER)
    val openButton = JButton(Messages.text("image.input.open"))
    val pasteButton = JButton(Messages.text("image.input.paste"))
    val thumbnailLabel = JLabel("", SwingConstants.CENTER)
    val imagePreview = ImagePreviewPanel(null, onReport)
    val nameLabel = JLabel()
    val formatLabel = JLabel()
    val dimensionsLabel = JLabel()
    val sizeLabel = JLabel()
    val replaceButton = JButton(Messages.text("image.input.replace"))
    val loadedPasteButton = JButton(Messages.text("image.input.paste"))
    val clearButton = JButton(Messages.text("image.input.clear"))
    private val pasteAction = object : AbstractAction(Messages.text("image.input.paste")) {
        override fun actionPerformed(event: ActionEvent?) = paste()
    }
    private var generation = 0L
    private var closed = false

    var input: BinaryInput? = null
        private set

    var metadata: ImageMetadata? = null
        private set

    val showingImage: Boolean
        get() = input != null

    init {
        isFocusable = true
        getAccessibleContext().accessibleName = Messages.text("image.input.panel")
        dropLabel.putClientProperty(STYLE_CLASS, HEADING_STYLE)
        nameLabel.putClientProperty(STYLE_CLASS, HEADING_STYLE)
        accessible(dropLabel, "image.input.drop")
        accessible(openButton, "image.input.open")
        accessible(pasteButton, "image.input.paste")
        accessible(replaceButton, "image.input.replace")
        accessible(loadedPasteButton, "image.input.paste")
        accessible(clearButton, "image.input.clear")
        ActionButtons.configure(openButton, ActionIcons.OPEN, primary = true)
        ActionButtons.configure(pasteButton, ActionIcons.PASTE)
        ActionButtons.configure(replaceButton, ActionIcons.OPEN)
        ActionButtons.configure(loadedPasteButton, ActionIcons.PASTE)
        ActionButtons.configure(clearButton, ActionIcons.CLEAR)
        accessible(thumbnailLabel, "image.input.thumbnail.empty")
        openButton.addActionListener { onOpen() }
        replaceButton.addActionListener { onOpen() }
        pasteButton.addActionListener { paste() }
        loadedPasteButton.addActionListener { paste() }
        clearButton.addActionListener { onClear() }
        add(buildEmpty(), EMPTY_CARD)
        add(buildLoaded(), LOADED_CARD)
        cards.show(this, EMPTY_CARD)
        bindPaste()
        addMouseListener(object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) {
                requestFocusInWindow()
            }
        })
    }

    fun show(loaded: BinaryInput) {
        if (closed) return
        val requested = ++generation
        input = loaded
        val pending = ImageMetadata(ImageInputPreview.displayName(loaded), null, null, null, loaded.size.toLong())
        metadata = pending
        showMetadata(pending, Messages.text("image.input.loading"))
        thumbnailLabel.icon = null
        imagePreview.setImage(null)
        accessible(thumbnailLabel, "image.input.thumbnail.loading")
        cards.show(this, LOADED_CARD)
        revalidate()
        repaint()
        val worker = object : SwingWorker<LoadedImage, Unit>() {
            override fun doInBackground(): LoadedImage = loader(loaded)

            override fun done() {
                if (closed || requested != generation) return
                apply(resultOf(this, pending))
            }
        }
        worker.execute()
    }

    fun clear() {
        generation++
        input = null
        metadata = null
        thumbnailLabel.icon = null
        imagePreview.setImage(null)
        accessible(thumbnailLabel, "image.input.thumbnail.empty")
        cards.show(this, EMPTY_CARD)
        revalidate()
        repaint()
    }

    fun paste() {
        if (closed) return
        when (val content = ClipboardImageReader.read(clipboard)) {
            is ClipboardImage.Picture -> encode(content.image)
            is ClipboardImage.Files -> onFiles(content.paths)
            ClipboardImage.Empty -> onReport(Messages.text("image.input.clipboard.empty"))
            is ClipboardImage.Unreadable -> unreadable(content.error)
        }
    }

    override fun close() {
        closed = true
        generation++
        imagePreview.setImage(null)
    }

    private fun encode(image: Image) {
        val worker = object : SwingWorker<BinaryInput, Unit>() {
            override fun doInBackground(): BinaryInput = ClipboardImageReader.toInput(image)

            override fun done() {
                if (closed) return
                val pasted = try {
                    get()
                } catch (failure: ExecutionException) {
                    unreadable(failure.cause ?: failure)
                    return
                } catch (failure: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
                onImage(pasted)
                onReport(Messages.text("image.input.clipboard.pasted"))
            }
        }
        worker.execute()
    }

    private fun unreadable(error: Throwable) {
        AppLogger.warn("component=image-input error=${error.javaClass.name} stage=clipboard")
        onReport(Messages.text("image.input.clipboard.unreadable"))
    }

    private fun apply(loaded: LoadedImage) {
        imagePreview.setImage(loaded.image)
        metadata = loaded.metadata
        showMetadata(loaded.metadata, null)
        val thumbnail = loaded.thumbnail
        if (thumbnail == null) {
            thumbnailLabel.icon = null
            thumbnailLabel.text = Messages.text("image.input.thumbnail.unavailable")
            accessible(thumbnailLabel, "image.input.thumbnail.unavailable")
            imagePreview.status.text = Messages.text("image.input.thumbnail.unavailable")
        } else {
            thumbnailLabel.text = ""
            thumbnailLabel.icon = ImageIcon(thumbnail)
            thumbnailLabel.accessibleContext.accessibleName =
                Messages.text("image.input.thumbnail", loaded.metadata.displayName)
        }
        revalidate()
        repaint()
    }

    private fun showMetadata(details: ImageMetadata, pendingText: String?) {
        val lines = details.lines()
        nameLabel.text = lines[0]
        formatLabel.text = pendingText ?: lines[1]
        dimensionsLabel.text = if (pendingText == null) lines[2] else ""
        sizeLabel.text = lines[3]
        thumbnailLabel.text = pendingText.orEmpty()
        listOf(nameLabel, formatLabel, dimensionsLabel, sizeLabel).forEach {
            it.accessibleContext.accessibleName = it.text
        }
    }

    private fun buildEmpty(): JComponent {
        val content = JPanel()
        content.layout = BoxLayout(content, BoxLayout.Y_AXIS)
        content.isOpaque = false
        dropLabel.alignmentX = Component.CENTER_ALIGNMENT
        content.add(dropLabel)
        content.add(Box.createVerticalStrut(GAP * 2))
        val buttons = JPanel(FlowLayout(FlowLayout.CENTER, GAP, 0))
        buttons.isOpaque = false
        buttons.alignmentX = Component.CENTER_ALIGNMENT
        buttons.add(openButton)
        buttons.add(pasteButton)
        content.add(buttons)
        dropZone.add(content)
        val outer = JPanel(BorderLayout())
        outer.border = BorderFactory.createEmptyBorder(GAP * 2, GAP * 2, GAP * 2, GAP * 2)
        outer.add(dropZone, BorderLayout.CENTER)
        return outer
    }

    private fun buildLoaded(): JComponent {
        thumbnailLabel.preferredSize = Dimension(ImageInputPreview.THUMBNAIL_SIZE, ImageInputPreview.THUMBNAIL_SIZE)
        thumbnailLabel.minimumSize = thumbnailLabel.preferredSize
        thumbnailLabel.verticalAlignment = SwingConstants.CENTER
        val text = JPanel()
        text.layout = BoxLayout(text, BoxLayout.Y_AXIS)
        text.isOpaque = false
        listOf(nameLabel, formatLabel, dimensionsLabel, sizeLabel).forEach { label ->
            label.alignmentX = Component.LEFT_ALIGNMENT
            text.add(label)
            text.add(Box.createVerticalStrut(LINE_GAP))
        }
        val buttons = JPanel(WrapLayout(FlowLayout.LEADING, GAP, 0))
        buttons.isOpaque = false
        buttons.alignmentX = Component.LEFT_ALIGNMENT
        listOf(replaceButton, loadedPasteButton, clearButton).forEach(buttons::add)
        text.add(Box.createVerticalStrut(LINE_GAP))
        text.add(buttons)
        val north = JPanel(BorderLayout(GAP * 2, 0))
        north.add(text, BorderLayout.CENTER)
        val loaded = JPanel(BorderLayout())
        loaded.border = BorderFactory.createEmptyBorder(GAP * 2, GAP * 2, GAP * 2, GAP * 2)
        loaded.add(north, BorderLayout.NORTH)
        loaded.add(imagePreview, BorderLayout.CENTER)
        return loaded
    }

    private fun bindPaste() {
        val mask = try {
            Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
        } catch (headless: HeadlessException) {
            InputEvent.CTRL_DOWN_MASK
        }
        val stroke = KeyStroke.getKeyStroke(KeyEvent.VK_V, mask)
        getInputMap(WHEN_FOCUSED).put(stroke, PASTE_KEY)
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(stroke, PASTE_KEY)
        actionMap.put(PASTE_KEY, pasteAction)
    }

    private fun resultOf(worker: SwingWorker<LoadedImage, Unit>, pending: ImageMetadata): LoadedImage =
        try {
            worker.get()
        } catch (failure: ExecutionException) {
            AppLogger.warn("component=image-input error=${(failure.cause ?: failure).javaClass.name} stage=thumbnail")
            LoadedImage(pending, null)
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            LoadedImage(pending, null)
        }

    private fun accessible(component: JComponent, key: String) {
        component.accessibleContext.accessibleName = Messages.text(key)
    }

    private class DropZone : JPanel(GridBagLayout()) {
        init {
            isOpaque = false
            applyBorder()
        }

        override fun updateUI() {
            super.updateUI()
            applyBorder()
        }

        private fun applyBorder() {
            val color = UIManager.getColor("Component.borderColor") ?: UIManager.getColor("controlShadow") ?: Color.GRAY
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createDashedBorder(color, DASH_THICKNESS, DASH_LENGTH, DASH_SPACING, true),
                BorderFactory.createEmptyBorder(GAP * 4, GAP * 4, GAP * 4, GAP * 4)
            )
        }
    }

    private companion object {
        const val EMPTY_CARD = "empty"
        const val LOADED_CARD = "loaded"
        const val PASTE_KEY = "dev-utils.image.paste"
        const val STYLE_CLASS = "FlatLaf.styleClass"
        const val HEADING_STYLE = "h3"
        const val GAP = 6
        const val LINE_GAP = 4
        const val DASH_THICKNESS = 2f
        const val DASH_LENGTH = 6f
        const val DASH_SPACING = 4f
    }
}
