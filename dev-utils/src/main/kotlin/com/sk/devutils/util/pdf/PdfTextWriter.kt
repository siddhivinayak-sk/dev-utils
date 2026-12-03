package com.sk.devutils.util.pdf

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType0Font
import java.io.IOException

import java.nio.file.Path
import java.util.concurrent.CancellationException

class PdfTextOutcome(val uncovered: List<Int>)

class PdfTextWriter(
    private val document: PDDocument,
    private val resolver: PdfFontResolver,
    private val family: String,
    private val fontSize: Float,
    private val pageSize: PDRectangle,
    private val margin: Float,
    private val cancelled: () -> Boolean = { false }
) {
    private val fonts = ArrayList<PDFont>()
    private var fallbackIndex = 0
    private val uncovered = LinkedHashSet<Int>()

    init {
        fonts += resolver.load(document, family)
    }

    fun write(text: String): PdfTextOutcome {
        val lines = layout(text)
        val leading = fontSize * LEADING
        val top = pageSize.height - margin
        val perPage = maxOf(1, ((top - margin) / leading).toInt())
        val chunks = if (lines.isEmpty()) listOf(emptyList()) else lines.chunked(perPage)
        for (chunk in chunks) {
            if (cancelled()) throw CancellationException(PdfCreatorTool.ID)
            val page = PDPage(pageSize)
            document.addPage(page)
            PDPageContentStream(document, page).use { content ->
                var y = top - fontSize
                for (line in chunk) {
                    drawLine(content, line, y)
                    y -= leading
                }
            }
        }
        return PdfTextOutcome(uncovered.toList())
    }

    private class Glyph(val codePoint: Int, val font: PDFont, val text: String, val width: Float)

    private fun layout(text: String): List<List<Glyph>> {
        val maxWidth = pageSize.width - 2 * margin
        val lines = ArrayList<List<Glyph>>()
        for (rawLine in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            var current = ArrayList<Glyph>()
            var width = 0f
            var lastSpace = -1
            val codePoints = rawLine.replace("\t", "    ").codePoints().toArray()
            for (cp in codePoints) {
                if (Character.isISOControl(cp)) continue
                val glyph = glyphFor(cp)
                if (width + glyph.width > maxWidth && current.isNotEmpty()) {
                    if (lastSpace >= 0 && lastSpace < current.size - 1) {
                        val head = current.subList(0, lastSpace + 1).toList()
                        val tail = ArrayList(current.subList(lastSpace + 1, current.size))
                        lines += head
                        current = tail
                    } else {
                        lines += current
                        current = ArrayList()
                    }
                    width = current.sumOf { it.width.toDouble() }.toFloat()
                    lastSpace = -1
                }
                current += glyph
                width += glyph.width
                if (cp == SPACE) lastSpace = current.size - 1
            }
            lines += current
        }
        return lines
    }

    private fun glyphFor(codePoint: Int): Glyph {
        val text = String(Character.toChars(codePoint))
        val font = fontCovering(text)
        if (font != null) return Glyph(codePoint, font, text, widthOf(font, text))
        uncovered += codePoint
        val replacement = fontCovering(REPLACEMENT) ?: fonts.first()
        return Glyph(codePoint, replacement, REPLACEMENT, widthOf(replacement, REPLACEMENT))
    }

    private fun fontCovering(text: String): PDFont? {
        fonts.firstOrNull { covers(it, text) }?.let { return it }
        while (nextFallback()) {
            if (covers(fonts.last(), text)) return fonts.last()
        }
        return null
    }

    private fun nextFallback(): Boolean {
        while (fallbackIndex < PdfFallbackFonts.FAMILIES.size) {
            val name = PdfFallbackFonts.FAMILIES[fallbackIndex++]
            val file = resolver.embeddedFile(name) ?: continue
            try {
                fonts += PDType0Font.load(document, file.toFile())
                return true
            } catch (_: IOException) {
            } catch (_: RuntimeException) {
            }
        }
        return false
    }

    private fun covers(font: PDFont, text: String): Boolean =
        try {
            font.encode(text)
            true
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: IOException) {
            false
        }

    private fun widthOf(font: PDFont, text: String): Float =
        try {
            font.getStringWidth(text) / WIDTH_UNITS * fontSize
        } catch (_: IllegalArgumentException) {
            0f
        }

    private fun drawLine(content: PDPageContentStream, line: List<Glyph>, y: Float) {
        if (line.isEmpty()) return
        content.beginText()
        content.newLineAtOffset(margin, y)
        var index = 0
        var previousWidth = 0f
        while (index < line.size) {
            val font = line[index].font
            val run = StringBuilder()
            var runWidth = 0f
            while (index < line.size && line[index].font === font) {
                run.append(line[index].text)
                runWidth += line[index].width
                index++
            }
            content.setFont(font, fontSize)
            content.newLineAtOffset(previousWidth, 0f)
            content.showText(run.toString())
            previousWidth = runWidth
        }
        content.endText()
    }

    private companion object {
        const val SPACE = 0x20
        const val LEADING = 1.3f
        const val WIDTH_UNITS = 1000f
        const val REPLACEMENT = "?"
   }
}

object PdfFallbackFonts {
    val FAMILIES: List<String> = listOf(
        "dejavusans", "notosans", "arialunicodems", "arial", "segoeui", "freesans",
        "liberationsans", "seguisym", "msyh", "simsun", "malgun", "yugothic"
    )

    fun firstAvailable(resolver: PdfFontResolver): Path? =
        FAMILIES.firstNotNullOfOrNull { resolver.embeddedFile(it) }
}
