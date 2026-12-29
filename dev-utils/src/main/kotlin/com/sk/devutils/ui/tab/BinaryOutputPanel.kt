package com.sk.devutils.ui.tab

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.editor.EditorRole
import com.sk.devutils.ui.editor.RichEditor
import com.sk.devutils.ui.settings.AppearanceService
import com.sk.devutils.util.spi.OutputKinds
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityResult
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.HeadlessException
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.util.Base64
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.SwingConstants

class BinaryOutputPanel(
    appearanceService: AppearanceService? = null,
    private val onSave: () -> Unit = {},
    private val onReport: (String) -> Unit = {},
    private val onCopied: (Long) -> Unit = {}
) : JPanel(BorderLayout()), AutoCloseable {
    private val iconLabel = JLabel()
    val typeLabel = JLabel()
    val sizeLabel = JLabel()
    val dimensionsLabel = JLabel()
    val saveButton = JButton(Messages.text("output.binary.save"))
    val copyBase64Button = JButton(Messages.text("output.binary.copyBase64"))
    val copyDataUriButton = JButton(Messages.text("output.binary.copyDataUri"))
    val hexButton = JToggleButton(Messages.text("output.binary.hex"))
    val hexEditor = RichEditor(EditorRole.OUTPUT, appearanceService, SyntaxStyle.NONE)
    private val hexNote = JLabel()
    private val hexPanel = JPanel(BorderLayout())
    private var hexLoaded = false

    var result: UtilityResult? = null
        private set

    init {
        typeLabel.putClientProperty(STYLE_CLASS, HEADING_STYLE)
        iconLabel.verticalAlignment = SwingConstants.TOP
        accessible(saveButton, "output.binary.save")
        accessible(copyBase64Button, "output.binary.copyBase64")
        accessible(copyDataUriButton, "output.binary.copyDataUri")
        accessible(hexButton, "output.binary.hex")
        ActionButtons.configure(saveButton, ActionIcons.SAVE)
        ActionButtons.configure(copyBase64Button, ActionIcons.COPY_BASE64)
        ActionButtons.configure(copyDataUriButton, ActionIcons.COPY_DATA_URI)
        ActionButtons.configure(hexButton, ActionIcons.HEX)
        hexEditor.textArea.accessibleContext.accessibleName = Messages.text("output.binary.hex.view")
        hexEditor.accessibleContext.accessibleName = Messages.text("output.binary.hex.view")
        getAccessibleContext().accessibleName = Messages.text("output.binary.panel")
        saveButton.addActionListener { onSave() }
        copyBase64Button.addActionListener { copy(base64Text(), "output.binary.copied.base64") }
        copyDataUriButton.addActionListener { copy(dataUriText(), "output.binary.copied.dataUri") }
        hexButton.addActionListener { showHex(hexButton.isSelected) }
        add(buildHeader(), BorderLayout.NORTH)
        hexNote.isVisible = false
        hexNote.border = BorderFactory.createEmptyBorder(0, GAP, GAP, GAP)
        hexPanel.add(hexNote, BorderLayout.NORTH)
        hexPanel.add(hexEditor, BorderLayout.CENTER)
        hexPanel.isVisible = false
        add(hexPanel, BorderLayout.CENTER)
    }

    fun show(result: UtilityResult) {
        this.result = result
        val extension = OutputArea.extensionOf(result)
        val mediaType = mediaTypeOf(result)
        val icon = FileTypeIcon(extension, mediaType)
        iconLabel.icon = icon
        iconLabel.accessibleContext.accessibleName = Messages.text("output.binary.icon", icon.label)
        typeLabel.text = Messages.text("output.binary.type", icon.label, mediaType)
        sizeLabel.text = ByteSizes.describe(result.output.size)
        val dimensions = dimensionsOf(result)
        dimensionsLabel.text = dimensions?.let {
            Messages.text("output.binary.dimensions", it.first.toString(), it.second.toString())
        }.orEmpty()
        dimensionsLabel.isVisible = dimensions != null
        listOf(typeLabel, sizeLabel, dimensionsLabel).forEach { it.accessibleContext.accessibleName = it.text }
        hexLoaded = false
        hexEditor.clear()
        hexButton.isSelected = false
        showHex(false)
    }

    fun clear() {
        result = null
        hexLoaded = false
        hexEditor.clear()
        hexButton.isSelected = false
        showHex(false)
    }

    fun base64Text(): String = result?.let { Base64.getEncoder().encodeToString(it.output) }.orEmpty()

    fun dataUriText(): String = result?.let { dataUri(it.output, mediaTypeOf(it)) }.orEmpty()

    override fun close() {
        hexEditor.close()
    }

    private fun buildHeader(): JPanel {
        val text = JPanel()
        text.layout = BoxLayout(text, BoxLayout.Y_AXIS)
        text.isOpaque = false
        listOf(typeLabel, sizeLabel, dimensionsLabel).forEach { label ->
            label.alignmentX = Component.LEFT_ALIGNMENT
            text.add(label)
            text.add(Box.createVerticalStrut(LINE_GAP))
        }
        val buttons = JPanel(WrapLayout(FlowLayout.LEADING, BUTTON_GAP, 0))
        buttons.isOpaque = false
        buttons.alignmentX = Component.LEFT_ALIGNMENT
        listOf(saveButton, copyBase64Button, copyDataUriButton, hexButton).forEach(buttons::add)
        text.add(Box.createVerticalStrut(LINE_GAP))
        text.add(buttons)
        val header = JPanel(BorderLayout(GAP * 2, 0))
        header.border = BorderFactory.createEmptyBorder(GAP * 2, GAP * 2, GAP * 2, GAP * 2)
        header.add(iconLabel, BorderLayout.WEST)
        header.add(text, BorderLayout.CENTER)
        return header
    }

    private fun showHex(visible: Boolean) {
        if (visible && !hexLoaded) loadHex()
        hexPanel.isVisible = visible
        revalidate()
        repaint()
    }

    private fun loadHex() {
        val bytes = result?.output ?: ByteArray(0)
        hexEditor.text = HexDump.format(bytes, HexDump.DEFAULT_BYTES_PER_LINE)
        val truncated = HexDump.isTruncated(bytes.size)
        hexNote.text = if (truncated) {
            Messages.text(
                "output.binary.hex.truncated",
                ByteSizes.human(HexDump.MAX_BYTES.toLong()),
                ByteSizes.describe(bytes.size)
            )
        } else {
            ""
        }
        hexNote.isVisible = truncated
        hexLoaded = true
    }

    private fun copy(text: String, reportKey: String) {
        if (result == null) return
        try {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
            onReport(Messages.text(reportKey))
            onCopied(text.codePointCount(0, text.length).toLong())
        } catch (failure: IllegalStateException) {
            clipboardFailed(failure)
        } catch (failure: HeadlessException) {
            clipboardFailed(failure)
        }
    }

    private fun clipboardFailed(failure: Throwable) {
        AppLogger.warn("component=binary-output error=${failure.javaClass.name} stage=clipboard")
        onReport(Messages.text("output.binary.copy.failed"))
    }

    private fun accessible(component: JComponent, key: String) {
        component.accessibleContext.accessibleName = Messages.text(key)
    }

    companion object {
        private const val STYLE_CLASS = "FlatLaf.styleClass"
        private const val HEADING_STYLE = "h3"
        private const val GAP = 6
        private const val LINE_GAP = 4
        private const val BUTTON_GAP = 6
        private val DIMENSION_KEYS = listOf(
            "resultWidth" to "resultHeight",
            "imageWidth" to "imageHeight",
            "width" to "height"
        )

        fun mediaTypeOf(result: UtilityResult): String =
            result.mediaType?.trim()?.takeIf { it.isNotEmpty() } ?: OutputKinds.DEFAULT_BINARY_MEDIA_TYPE

        fun dataUri(bytes: ByteArray, mediaType: String): String =
            "data:" + mediaType + ";base64," + Base64.getEncoder().encodeToString(bytes)

        fun dimensionsOf(result: UtilityResult): Pair<Int, Int>? {
            val image = when (val preview = result.preview) {
                is PreviewModel.Image -> preview
                is PreviewModel.ImageComparison -> preview.after.image
                else -> null
            }
            if (image != null && image.width > 0 && image.height > 0) {
                return image.width to image.height
            }
            return DIMENSION_KEYS.firstNotNullOfOrNull { (widthKey, heightKey) ->
                val width = result.details[widthKey]?.toIntOrNull()
                val height = result.details[heightKey]?.toIntOrNull()
                if (width != null && height != null && width > 0 && height > 0) width to height else null
            }
        }
    }
}
