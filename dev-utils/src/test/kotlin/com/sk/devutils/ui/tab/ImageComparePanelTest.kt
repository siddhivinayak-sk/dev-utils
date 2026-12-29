package com.sk.devutils.ui.tab

import com.sk.devutils.util.spi.PreviewModel
import java.awt.Dimension
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import javax.swing.JLabel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ImageComparePanelTest {
    @Test
    fun headerShowsTheSignedChangeRelativeToTheOriginal() {
        assertEquals("\u221262% (91.0 KB \u2192 34.2 KB)", ImageComparePanel.header(comparison(93_184, 35_021)))
        assertEquals("+100% (1.0 KB \u2192 2.0 KB)", ImageComparePanel.header(comparison(1024, 2048)))
        assertEquals("0% (500 B \u2192 500 B)", ImageComparePanel.header(comparison(500, 500)))
        assertEquals("0 B \u2192 10 B", ImageComparePanel.header(comparison(0, 10)))
        assertEquals("0%", ImageComparePanel.percentChange(0, 0))
        assertEquals("\u22120.2%", ImageComparePanel.percentChange(1000, 998))
        assertEquals("+0.1%", ImageComparePanel.percentChange(100_000, 100_001))
        assertEquals("\u22121%", ImageComparePanel.percentChange(1000, 990))
        assertEquals("\u2212100%", ImageComparePanel.percentChange(10, 0))
    }

    @Test
    fun captionsNameTheSideFormatDimensionsAndSize() {
        val side = PreviewModel.ImageSide(PreviewModel.Image(ByteArray(0), 640, 480, "WEBP"), 35_021)
        assertEquals(
            "Result: WEBP, 640 \u00d7 480 pixels, 34.2 KB (35,021 bytes)",
            ImageComparePanel.caption("preview.compare.after", side)
        )
    }

    @Test
    fun fitScalesDownOnlyAndKeepsTheAspectRatio() {
        assertEquals(1.0, ImageCompareView.fitScale(100, 50, 400, 400))
        assertEquals(0.5, ImageCompareView.fitScale(800, 400, 400, 400))
        assertEquals(0.25, ImageCompareView.fitScale(400, 1600, 1000, 400))
        assertEquals(1.0, ImageCompareView.fitScale(100, 50, 0, 0))
    }

    @Test
    fun panelSynchronizesZoomAndNamesEveryControl() {
        onEdt {
            val panel = ImageComparePanel(
                PreviewModel.ImageComparison(
                    PreviewModel.ImageSide(PreviewModel.Image(png(800, 400), 800, 400, "PNG"), 9_000),
                    PreviewModel.ImageSide(PreviewModel.Image(png(400, 200), 400, 200, "JPG"), 3_000)
                )
            )
            assertEquals("\u221267% (8.8 KB \u2192 2.9 KB)", panel.headerLabel.text)
            assertEquals("Original: PNG, 800 \u00d7 400 pixels, 8.8 KB (9,000 bytes)", panel.beforeCaption.text)
            assertEquals("Image comparison", panel.accessibleContext.accessibleName)
            assertEquals("Fit images to the panel", panel.fitButton.accessibleContext.accessibleName)
            assertEquals("Show images at 100%", panel.actualButton.accessibleContext.accessibleName)
            assertEquals("Original image", panel.beforeScroll.accessibleContext.accessibleName)
            assertEquals("Result image", panel.afterView.accessibleContext.accessibleName)
            assertSame(panel.beforeView, panel.beforeScroll.viewport.view)
            assertEquals(ImageZoom.FIT, panel.zoom)
            assertTrue(panel.fitButton.isSelected)
            assertTrue(panel.beforeView.scrollableTracksViewportWidth)
            panel.beforeView.size = Dimension(200, 200)
            assertEquals(Dimension(200, 100), panel.beforeView.displayedSize())
            panel.actualButton.doClick()
            assertEquals(ImageZoom.ACTUAL, panel.zoom)
            assertFalse(panel.fitButton.isSelected)
            assertEquals(ImageZoom.ACTUAL, panel.beforeView.zoom)
            assertEquals(ImageZoom.ACTUAL, panel.afterView.zoom)
            assertEquals(Dimension(800, 400), panel.beforeView.preferredSize)
            assertEquals(Dimension(800, 400), panel.beforeView.displayedSize())
            panel.zoomInButton.doClick(0)
            assertEquals(ImageZoom.CUSTOM, panel.zoom)
            assertEquals(Dimension(1000, 500), panel.beforeView.preferredSize)
            assertEquals(Dimension(500, 250), panel.afterView.preferredSize)
            panel.fitButton.doClick()
            assertEquals(ImageZoom.FIT, panel.afterView.zoom)
        }
    }

    @Test
    fun undecodableSidesShowANotice() {
        onEdt {
            val panel = ImageComparePanel(comparison(10, 5))
            assertNull(panel.beforeView.image)
            val notice = assertIs<JLabel>(panel.afterScroll.viewport.view)
            assertEquals("No preview available", notice.text)
        }
    }

    @Test
    fun rendererShowsTheComparisonPanel() {
        onEdt {
            val rendered = PreviewRenderer(null).render(comparison(10, 5), "", null)
            assertNotNull(rendered.component as? ImageComparePanel)
        }
    }

    private fun comparison(before: Long, after: Long) = PreviewModel.ImageComparison(
        PreviewModel.ImageSide(PreviewModel.Image(ByteArray(0), 1, 1, "PNG"), before),
        PreviewModel.ImageSide(PreviewModel.Image(ByteArray(0), 1, 1, "PNG"), after)
    )

    private fun png(width: Int, height: Int): ByteArray {
        val buffer = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", buffer)
        return buffer.toByteArray()
    }

    private fun onEdt(block: () -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            }
        }
        failure?.let { throw it }
    }
}
