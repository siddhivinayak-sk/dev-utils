package com.sk.devutils.ui.shell

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.util.Collections
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import javax.imageio.ImageIO
import javax.swing.JFrame
import javax.swing.SwingUtilities

class AppIconsTest {

    private val logger = Logger.getLogger("com.sk.cryptoutils")
    private val records: MutableList<LogRecord> = Collections.synchronizedList(mutableListOf())
    private val capture = object : Handler() {
        override fun publish(record: LogRecord) {
            records.add(record)
        }

        override fun flush() = Unit

        override fun close() = Unit
    }

    @BeforeEach
    fun attachCapture() {
        capture.level = Level.ALL
        logger.addHandler(capture)
    }

    @AfterEach
    fun detachCapture() {
        logger.removeHandler(capture)
    }

    @Test
    fun `window images are rendered at every window size`() {
        val images = AppIcons.windowImages()

        assertEquals(listOf(16, 20, 24, 32, 40, 48, 64, 128, 256), images.map { it.getWidth(null) })
        assertEquals(images.map { it.getWidth(null) }, images.map { it.getHeight(null) })
        assertTrue(images.all { it is BufferedImage })
        assertTrue(images.any { hasOpaquePixel(it as BufferedImage) })
        assertTrue(warnings().isEmpty())
    }

    @Test
    fun `about icon is 64 pixels`() {
        val icon = AppIcons.aboutIcon()

        assertNotNull(icon) { "aboutIcon() returned null, warnings: ${warnings()}" }
        assertEquals(64, icon!!.iconWidth)
        assertEquals(64, icon.iconHeight)
        assertTrue(warnings().isEmpty())
    }

    @Test
    fun `about icon renders from high resolution artwork on scaled displays`() {
        val icon = requireNotNull(AppIcons.aboutIcon())
        val source = ImageIO.read(requireNotNull(javaClass.getResource(AppIcons.RESOURCE)))

        listOf(80, 128).forEach { size ->
            val actual = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val actualGraphics = actual.createGraphics()
            try {
                actualGraphics.scale(size / 64.0, size / 64.0)
                icon.paintIcon(null, actualGraphics, 0, 0)
            } finally {
                actualGraphics.dispose()
            }

            val expected = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val expectedGraphics = expected.createGraphics()
            try {
                expectedGraphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BICUBIC
                )
                expectedGraphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                expectedGraphics.drawImage(source, 0, 0, size, size, null)
            } finally {
                expectedGraphics.dispose()
            }

            assertTrue(
                expected.getRGB(0, 0, size, size, null, 0, size)
                    .contentEquals(actual.getRGB(0, 0, size, size, null, 0, size)),
                "About icon should use the $size-pixel artwork"
            )
        }
    }

    @Test
    fun `missing resource yields no window images and logs a warning`() {
        val images = AppIcons.windowImages(MISSING)

        assertTrue(images.isEmpty())
        assertEquals(
            listOf("component=icons error=missing-resource stage=window-images resource=$MISSING"),
            warnings(),
        )
    }

    @Test
    fun `missing resource yields no about icon and logs a warning`() {
        val icon = AppIcons.aboutIcon(MISSING)

        assertNull(icon)
        assertEquals(
            listOf("component=icons error=missing-resource stage=about-icon resource=$MISSING"),
            warnings(),
        )
    }

    @Test
    fun `install with a missing resource keeps the platform default icon`() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        var installed = true
        var iconImages: List<Image> = listOf()
        SwingUtilities.invokeAndWait {
            val frame = JFrame()
            try {
                installed = AppIcons.install(frame, MISSING)
                iconImages = frame.iconImages
            } finally {
                frame.dispose()
            }
        }

        assertFalse(installed)
        assertTrue(iconImages.isEmpty())
        assertEquals(
            listOf("component=icons error=missing-resource stage=window-images resource=$MISSING"),
            warnings(),
        )
    }

    private fun warnings(): List<String> =
        synchronized(records) {
            records.filter { it.level == Level.WARNING && it.message.startsWith("component=icons") }.map { it.message }
        }

    private fun hasOpaquePixel(image: BufferedImage): Boolean =
        (0 until image.height).any { y -> (0 until image.width).any { x -> image.getRGB(x, y) ushr 24 != 0 } }

    private companion object {
        const val MISSING = "/icons/app/does-not-exist.svg"
    }
}
