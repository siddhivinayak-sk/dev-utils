package com.sk.devutils.ui.tab

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.HeadlessException
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane

class ImageTransferable(private val image: BufferedImage) : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.imageFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == DataFlavor.imageFlavor
    override fun getTransferData(flavor: DataFlavor): Any {
        if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
        return image
    }
}

class ImagePreviewPanel(
    image: BufferedImage?,
    private val onReport: (String) -> Unit = {},
    clipboardWriter: (Transferable) -> Unit = {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(it, null)
    }
) : JPanel(BorderLayout()) {
    var clipboardWriter: (Transferable) -> Unit = clipboardWriter
    val view = ImageCompareView(image)
    val scroll = JScrollPane(view)
    val status = JLabel()
    val fitButton = ActionButtons.button("preview.compare.fit", ActionIcons.FIT) { view.zoom = ImageZoom.FIT }
    val actualButton = ActionButtons.button("preview.compare.actual", ActionIcons.ACTUAL_SIZE) { view.zoom = ImageZoom.ACTUAL }
    val zoomInButton = ActionButtons.button("preview.image.zoomIn", ActionIcons.ZOOM_IN) { view.zoomBy(1.25) }
    val zoomOutButton = ActionButtons.button("preview.image.zoomOut", ActionIcons.ZOOM_OUT) { view.zoomBy(0.8) }
    val copyButton = ActionButtons.button("preview.image.copy", ActionIcons.COPY_IMAGE) { copyImage() }

    init {
        val controls = JPanel(WrapLayout(FlowLayout.LEADING, 4, 0))
        listOf(fitButton, actualButton, zoomOutButton, zoomInButton, copyButton).forEach(controls::add)
        view.accessibleContext.accessibleName = Messages.text("preview.image.view")
        add(controls, BorderLayout.NORTH)
        add(scroll, BorderLayout.CENTER)
        add(status, BorderLayout.SOUTH)
        setImage(image)
    }

    fun setImage(image: BufferedImage?) {
        view.image = image
        listOf(fitButton, actualButton, zoomInButton, zoomOutButton, copyButton).forEach { it.isEnabled = image != null }
        status.text = ""
    }

    fun copyImage() {
        val image = view.image ?: return
        try {
            clipboardWriter(ImageTransferable(image))
            report(Messages.text("preview.image.copied"))
        } catch (failure: IllegalStateException) {
            failed(failure)
        } catch (failure: HeadlessException) {
            failed(failure)
        }
    }

    private fun failed(failure: RuntimeException) {
        AppLogger.warn("component=image-preview error=${failure.javaClass.name} stage=clipboard")
        report(Messages.text("output.binary.copy.failed"))
    }

    private fun report(message: String) {
        status.text = message
        onReport(message)
    }
}
