package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PdfRedactorToolTest {
    private val tool = PdfRedactorTool()

    private fun sample(): ByteArray {
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use {
                val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
                it.beginText()
                it.setFont(font, 12f)
                it.newLineAtOffset(50f, 700f)
                it.showText("Visible header line")
                it.newLineAtOffset(0f, -40f)
                it.showText("Secret code 12345 end")
                it.newLineAtOffset(0f, -40f)
                it.showText("Footer stays")
                it.endText()
            }
            return ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }
    }

    private fun run(input: ByteArray, vararg options: Pair<String, String>) =
        tool.run(
            UtilityRequest(input, null, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
        )

    private fun text(bytes: ByteArray): String = Loader.loadPDF(bytes).use { PDFTextStripper().getText(it) }

    @Test
    fun `text search removes the matched text from the content stream and verifies`() {
        val result = run(
            sample(),
            PdfRedactorTool.ACTION to PdfRedactorTool.ACTION_APPLY,
            PdfRedactorTool.CONFIRM to "true",
            PdfRedactorTool.SEARCH_TEXT to "Secret code 12345"
        )
        val extracted = text(result.output)
        assertFalse(extracted.contains("12345"))
        assertFalse(extracted.contains("Secret"))
        assertTrue(extracted.contains("Visible header line"))
        assertTrue(extracted.contains("Footer stays"))
        assertTrue(extracted.contains("end"))
        assertEquals("verified", result.details["verification"])
        assertEquals("17", result.details["charactersRemoved"])
        assertTrue(result.verdict?.valid == true)
    }

    @Test
    fun `regex search with a region mark removes both and preview changes nothing`() {
        val input = sample()
        val preview = run(
            input,
            PdfRedactorTool.SEARCH_TEXT to "\\d{5}",
            PdfRedactorTool.SEARCH_MODE to PdfRedactorTool.MODE_REGEX
        )
        assertEquals("1", preview.details["marks"])
        assertEquals("5", preview.details["characters"])
        val result = run(
            input,
            PdfRedactorTool.ACTION to PdfRedactorTool.ACTION_APPLY,
            PdfRedactorTool.CONFIRM to "true",
            PdfRedactorTool.SEARCH_TEXT to "\\d{5}",
            PdfRedactorTool.SEARCH_MODE to PdfRedactorTool.MODE_REGEX,
            PdfRedactorTool.REGIONS to "1|40|610|200|30",
            PdfRedactorTool.OVERLAY_TEXT to "X"
        )
        val extracted = text(result.output)
        assertFalse(extracted.contains("12345"))
        assertFalse(extracted.contains("Footer"))
        assertTrue(extracted.contains("Visible header line"))
        assertEquals("verified", result.details["verification"])
    }

    @Test
    fun `apply requires confirmation and refuses to overwrite the input path`() {
        val input = sample()
        val unconfirmed = tool.validate(
            UtilityRequest(
                input, null,
                mapOf(PdfRedactorTool.ACTION to PdfRedactorTool.ACTION_APPLY, PdfRedactorTool.SEARCH_TEXT to "Secret"),
                Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED
            )
        )
        assertEquals(PdfRedactorTool.CONFIRM, unconfirmed.single().optionKey)
        val file = Files.createTempFile("redact", ".pdf")
        try {
            val same = tool.validate(
                UtilityRequest(
                    input, null,
                    mapOf(
                        PdfRedactorTool.ACTION to PdfRedactorTool.ACTION_APPLY,
                        PdfRedactorTool.CONFIRM to "true",
                        PdfRedactorTool.SEARCH_TEXT to "Secret",
                        PdfRedactorTool.SOURCE_PATH to file.toString(),
                        PdfRedactorTool.TARGET to file.toString(),
                        PdfRedactorTool.OVERWRITE to "true"
                    ),
                    Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED
                )
            )
            assertEquals(PdfRedactorTool.TARGET, same.single().optionKey)
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `rasterized pages contain no extractable text`() {
        val result = run(
            sample(),
            PdfRedactorTool.ACTION to PdfRedactorTool.ACTION_APPLY,
            PdfRedactorTool.CONFIRM to "true",
            PdfRedactorTool.SEARCH_TEXT to "Secret",
            PdfRedactorTool.RASTERIZE to "true",
            PdfRedactorTool.DPI to "72"
        )
        assertTrue(text(result.output).isBlank())
        assertEquals("verified", result.details["verification"])
    }
}
