package com.sk.devutils.packaging.model

import java.awt.BasicStroke
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage

/**
 * Renders the placeholder App_Icon_Set source image (`packaging/icons/devutils-source.png`).
 *
 * The design is a rounded square with a blue-to-teal diagonal gradient and a white `</>` glyph drawn as thick
 * round-capped strokes. The glyph is geometry rather than a font, so the output does not depend on the fonts
 * installed on the build machine, and its stroke stays about one pixel wide at 16 px. The corners outside the
 * rounded square are fully transparent.
 *
 * All coordinates are fractions of [size], so the design scales to any canvas. Replace the committed source PNG
 * with real artwork at any time; `generateIconSet` derives the `.ico`, `.icns`, and `.png` from whatever source
 * image is present.
 */
object PlaceholderIcon {

    const val DEFAULT_SIZE: Int = 1024

    private val GRADIENT_START = Color(0x25, 0x63, 0xEB) // blue
    private val GRADIENT_END = Color(0x0D, 0x94, 0x88) // teal

    fun render(size: Int = DEFAULT_SIZE): BufferedImage {
        require(size >= 16) { "Placeholder icon size must be at least 16 px: $size" }
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            val s = size.toDouble()
            fun at(fraction: Double) = fraction * s

            val inset = at(0.0625)
            val body = s - 2 * inset
            val arc = body * 0.42
            g.paint = GradientPaint(
                inset.toFloat(), inset.toFloat(), GRADIENT_START,
                (inset + body).toFloat(), (inset + body).toFloat(), GRADIENT_END,
            )
            g.fill(RoundRectangle2D.Double(inset, inset, body, body, arc, arc))

            val glyph = Path2D.Double().apply {
                // "<"
                moveTo(at(0.371), at(0.332)); lineTo(at(0.225), at(0.5)); lineTo(at(0.371), at(0.668))
                // ">"
                moveTo(at(0.629), at(0.332)); lineTo(at(0.775), at(0.5)); lineTo(at(0.629), at(0.668))
                // "/"
                moveTo(at(0.553), at(0.293)); lineTo(at(0.447), at(0.707))
            }
            g.color = Color.WHITE
            g.stroke = BasicStroke(at(0.074).toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(glyph)
        } finally {
            g.dispose()
        }
        return image
    }
}
