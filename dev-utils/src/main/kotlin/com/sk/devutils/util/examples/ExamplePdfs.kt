package com.sk.devutils.util.examples

import com.sk.devutils.util.spi.ExampleBinary
import java.io.ByteArrayOutputStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts

internal object ExamplePdfs {

    private const val FONT_SIZE = 14f
    private const val LEFT = 72f
    private const val TOP = 720f
    private val lines = listOf(
        "Dev Utils sample page 1. Contact ada@example.com for details.",
        "Dev Utils sample page 2."
    )
    private val sampleBytes by lazy { build(lines) }

    fun sample(): ExampleBinary = ExampleBinary("sample.pdf", sampleBytes.copyOf())

    fun blank(): ExampleBinary = ExampleBinary("blank.pdf", blankBytes())

    fun compliant(): ExampleBinary? {
        val stream = ExamplePdfs::class.java.getResourceAsStream(COMPLIANT_RESOURCE) ?: return null
        return stream.use { ExampleBinary("sample-pdfa.pdf", it.readBytes()) }
    }

    private fun blankBytes(): ByteArray =
        PDDocument().use { document ->
            document.addPage(PDPage())
            val buffer = ByteArrayOutputStream()
            document.save(buffer)
            buffer.toByteArray()
        }

    private fun build(pages: List<String>): ByteArray =
        PDDocument().use { document ->
            val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
            for (text in pages) {
                val page = PDPage()
                document.addPage(page)
                PDPageContentStream(document, page).use { content ->
                    content.beginText()
                    content.setFont(font, FONT_SIZE)
                    content.newLineAtOffset(LEFT, TOP)
                    content.showText(text)
                    content.endText()
                }
            }
            val buffer = ByteArrayOutputStream()
            document.save(buffer)
            buffer.toByteArray()
        }

    const val COMPLIANT_RESOURCE: String = "/examples/sample-pdfa.pdf"
}
