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
import java.awt.image.BufferedImage
import java.util.Collections
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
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
