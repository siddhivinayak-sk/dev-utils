package com.sk.devutils.ui.tab

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Component
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.util.Locale
import javax.swing.Icon

class FileTypeIcon(extension: String, mediaType: String, private val size: Int = DEFAULT_SIZE) : Icon {
    val label: String = extension.uppercase(Locale.ROOT).take(MAX_LABEL_LENGTH)
    val accent: Color = accentFor(mediaType)

    override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
        val painter = graphics.create() as Graphics2D
        try {
            painter.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            painter.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            val width = size * PAGE_WIDTH_NUMERATOR / PAGE_WIDTH_DENOMINATOR
            val left = x + (size - width) / 2
            val fold = size / FOLD_DIVISOR
            val page = Path2D.Float()
            page.moveTo(left.toFloat(), y.toFloat())
            page.lineTo((left + width - fold).toFloat(), y.toFloat())
            page.lineTo((left + width).toFloat(), (y + fold).toFloat())
            page.lineTo((left + width).toFloat(), (y + size - 1).toFloat())
            page.lineTo(left.toFloat(), (y + size - 1).toFloat())
            page.closePath()
            painter.color = PAGE_FILL
            painter.fill(page)
            painter.stroke = BasicStroke(STROKE_WIDTH)
            painter.color = PAGE_BORDER
            painter.draw(page)
            val corner = Path2D.Float()
            corner.moveTo((left + width - fold).toFloat(), y.toFloat())
            corner.lineTo((left + width - fold).toFloat(), (y + fold).toFloat())
            corner.lineTo((left + width).toFloat(), (y + fold).toFloat())
            painter.draw(corner)
            val bandHeight = size / BAND_DIVISOR
            val bandTop = y + size - bandHeight - size / BAND_MARGIN_DIVISOR
            painter.color = accent
            painter.fillRect(left - BAND_OVERHANG, bandTop, width + 2 * BAND_OVERHANG, bandHeight)
            painter.font = (component?.font ?: painter.font).deriveFont(Font.BOLD, bandHeight * TEXT_SCALE)
            val metrics = painter.fontMetrics
            val textX = left + (width - metrics.stringWidth(label)) / 2
            val textY = bandTop + (bandHeight - metrics.height) / 2 + metrics.ascent
            painter.color = Color.WHITE
            painter.drawString(label, textX, textY)
        } finally {
            painter.dispose()
        }
    }

    override fun getIconWidth(): Int = size

    override fun getIconHeight(): Int = size

    companion object {
        const val DEFAULT_SIZE = 64
        private const val MAX_LABEL_LENGTH = 4
        private const val PAGE_WIDTH_NUMERATOR = 3
        private const val PAGE_WIDTH_DENOMINATOR = 4
        private const val FOLD_DIVISOR = 4
        private const val BAND_DIVISOR = 4
        private const val BAND_MARGIN_DIVISOR = 8
        private const val BAND_OVERHANG = 4
        private const val TEXT_SCALE = 0.6f
        private const val STROKE_WIDTH = 1.5f
        private val PAGE_FILL = Color(0xF8F9FA)
        private val PAGE_BORDER = Color(0x868E96)
        private val IMAGE_ACCENT = Color(0x2F9E44)
        private val ARCHIVE_ACCENT = Color(0xE8590C)
        private val DOCUMENT_ACCENT = Color(0xC92A2A)
        private val CERTIFICATE_ACCENT = Color(0x7048E8)
        private val OTHER_ACCENT = Color(0x1971C2)
        private val ARCHIVE_TYPES = setOf("application/gzip", "application/zip", "application/x-gzip")

        fun accentFor(mediaType: String): Color {
            val normalized = mediaType.lowercase(Locale.ROOT)
            return when {
                normalized.startsWith("image/") -> IMAGE_ACCENT
                normalized in ARCHIVE_TYPES -> ARCHIVE_ACCENT
                normalized == "application/pdf" -> DOCUMENT_ACCENT
                normalized.startsWith("application/pkix") -> CERTIFICATE_ACCENT
                else -> OTHER_ACCENT
            }
        }
    }
}
