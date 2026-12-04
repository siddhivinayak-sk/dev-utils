package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage

class SplashImageTest {

    private fun BufferedImage.hasLightPixelInColumns(columns: IntRange): Boolean =
        (0 until height).any { y ->
            columns.any { x ->
                val rgb = getRGB(x, y)
                (rgb shr 16 and 0xFF) > 0xF0 && (rgb shr 8 and 0xFF) > 0xF0 && (rgb and 0xFF) > 0xF0
            }
        }

    @Test
    fun `render produces the standard and the high dpi canvas`() {
        val standard = SplashImage.render("Dev Utils", "1.1.0")
        val highDpi = SplashImage.renderHighDpi("Dev Utils", "1.1.0")

        assertEquals(480 to 270, standard.width to standard.height)
        assertEquals(960 to 540, highDpi.width to highDpi.height)
    }

    @Test
    fun `render draws text over the background`() {
        val image = SplashImage.render("Dev Utils", "1.1.0")

        assertTrue(image.hasLightPixelInColumns(0 until image.width))
    }

    @Test
    fun `a long application name is scaled to stay inside the margin`() {
        val image = SplashImage.render("Dev Utils ".repeat(12), "1.1.0")

        assertTrue(!image.hasLightPixelInColumns(image.width - 30 until image.width))
    }

    @Test
    fun `logo is drawn at the right side and the text stays on the left`() {
        val logo = BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB).apply {
            val g = createGraphics(); g.color = java.awt.Color.RED; g.fillRect(0, 0, 64, 64); g.dispose()
        }
        val image = SplashImage.render("Dev Utils", "1.1.0", logo = logo)
        val red = image.getRGB(image.width - 36 - 64, (image.height - 40) / 2)
        assertEquals(0xFFFF0000.toInt(), red)
        assertEquals(0xFFFF0000.toInt(), image.getRGB(image.width - 40, image.height / 2 - 4))
        assertTrue(!image.hasLightPixelInColumns(image.width - 36 - 128 - 10 until image.width - 36 - 128))
    }

    @Test
    fun `scale below one is rejected`() {
        assertThrows(IllegalArgumentException::class.java) { SplashImage.render("Dev Utils", "1.1.0", 0) }
    }

    @Test
    fun `java option points the launcher at the app directory`() {
        assertEquals("-splash:\$APPDIR/splash.png", SplashImage.javaOption())
        assertEquals("-splash:\$APPDIR/other.png", SplashImage.javaOption("other.png"))
    }
}
