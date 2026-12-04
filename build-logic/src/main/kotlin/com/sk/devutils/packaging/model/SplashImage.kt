package com.sk.devutils.packaging.model

import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage

object SplashImage {

    const val FILE_NAME: String = "splash.png"
    const val HIGH_DPI_FILE_NAME: String = "splash@2x.png"
    const val WIDTH: Int = 480
    const val HEIGHT: Int = 270
    const val STARTING_TEXT: String = "Starting..."
    const val RESOURCE_DIRECTORY: String = "splash"

    private const val HIGH_DPI_SCALE = 2
    private const val MARGIN = 36
    private const val LOGO_SIZE = 128
    private const val LOGO_GAP = 16
    private const val FOOTER_HEIGHT = 40
    private const val TITLE_SIZE = 46
    private const val VERSION_SIZE = 18
    private const val STATUS_SIZE = 14

    private val GRADIENT_START = Color(0x25, 0x63, 0xEB)
    private val GRADIENT_END = Color(0x0D, 0x94, 0x88)
    private val FOOTER = Color(0x0F, 0x17, 0x2A)
    private val TEXT = Color.WHITE
    private val SECONDARY_TEXT = Color(0xE2, 0xE8, 0xF0)

    fun javaOption(fileName: String = FILE_NAME): String = "-splash:\$APPDIR/$fileName"

    fun render(appName: String, version: String, scale: Int = 1, logo: BufferedImage? = null): BufferedImage {
        require(scale >= 1) { "Splash scale must be at least 1: $scale" }
        val image = BufferedImage(WIDTH * scale, HEIGHT * scale, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
            g.scale(scale.toDouble(), scale.toDouble())
            paintBackground(g)
            paintLogo(g, logo)
            paintTexts(g, appName, version, if (logo != null) LOGO_SIZE + LOGO_GAP else 0)
        } finally {
            g.dispose()
        }
        return image
    }

    fun renderHighDpi(appName: String, version: String, logo: BufferedImage? = null): BufferedImage =
        render(appName, version, HIGH_DPI_SCALE, logo)

    private fun paintBackground(g: Graphics2D) {
        g.paint = GradientPaint(0f, 0f, GRADIENT_START, WIDTH.toFloat(), HEIGHT.toFloat(), GRADIENT_END)
        g.fillRect(0, 0, WIDTH, HEIGHT)
        g.color = FOOTER
        g.fillRect(0, HEIGHT - FOOTER_HEIGHT, WIDTH, FOOTER_HEIGHT)
    }

    /** Draws [logo] square, vertically centred above the footer, against the right margin. */
    private fun paintLogo(g: Graphics2D, logo: BufferedImage?) {
        logo ?: return
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        val x = WIDTH - MARGIN - LOGO_SIZE
        val y = (HEIGHT - FOOTER_HEIGHT - LOGO_SIZE) / 2
        g.drawImage(logo, x, y, LOGO_SIZE, LOGO_SIZE, null)
    }
    private fun paintTexts(g: Graphics2D, appName: String, version: String, reservedRight: Int) {
        val textWidth = WIDTH - 2 * MARGIN - reservedRight
        drawFitted(g, appName, Font.BOLD, TITLE_SIZE, TEXT, textWidth, HEIGHT / 2)
        drawFitted(g, "Version $version", Font.PLAIN, VERSION_SIZE, SECONDARY_TEXT, textWidth, HEIGHT / 2 + 34)
        drawFitted(g, STARTING_TEXT, Font.PLAIN, STATUS_SIZE, SECONDARY_TEXT, WIDTH - 2 * MARGIN, HEIGHT - FOOTER_HEIGHT / 2 + 5)
    }

    private fun drawFitted(g: Graphics2D, text: String, style: Int, size: Int, color: Color, maxWidth: Int, baseline: Int) {
        var font = Font(Font.SANS_SERIF, style, size)
        val width = g.getFontMetrics(font).stringWidth(text)
        if (width > maxWidth) font = font.deriveFont(size * maxWidth.toFloat() / width)
        g.font = font
        g.color = color
        g.drawString(text, MARGIN, baseline)
    }
}
