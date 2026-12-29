package com.sk.devutils.ui.tab

import java.awt.Dimension
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ImagePreviewPanelTest {
    @Test
    fun fitZoomAndClipboardKeepTheOriginalImagePixels() {
        SwingUtilities.invokeAndWait {
            val image = BufferedImage(800, 400, BufferedImage.TYPE_INT_ARGB)
            image.setRGB(20, 10, 0x7f336699)
            var clipboard: Transferable? = null
            val panel = ImagePreviewPanel(image, clipboardWriter = { clipboard = it })
            panel.view.size = Dimension(200, 200)
            assertEquals(ImageZoom.FIT, panel.view.zoom)
            assertEquals(Dimension(200, 100), panel.view.displayedSize())
            panel.zoomInButton.doClick(0)
            assertEquals(Dimension(250, 125), panel.view.preferredSize)
            panel.zoomOutButton.doClick(0)
            assertEquals(Dimension(200, 100), panel.view.preferredSize)
            panel.actualButton.doClick(0)
            assertEquals(Dimension(800, 400), panel.view.preferredSize)
            panel.copyButton.doClick(0)
            val transfer = requireNotNull(clipboard)
            assertTrue(transfer.isDataFlavorSupported(DataFlavor.imageFlavor))
            val copied = transfer.getTransferData(DataFlavor.imageFlavor) as BufferedImage
            assertSame(image, copied)
            assertEquals(0x7f336699, copied.getRGB(20, 10))
            assertFailsWith<UnsupportedFlavorException> { transfer.getTransferData(DataFlavor.stringFlavor) }
            panel.fitButton.doClick(0)
            assertEquals(ImageZoom.FIT, panel.view.zoom)
            panel.setImage(null)
            assertTrue(!panel.copyButton.isEnabled)
        }
    }
}
