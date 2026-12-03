package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PdfOcrToolTest {

    private fun request(input: ByteArray, options: Map<String, String> = emptyMap()) = UtilityRequest(
        input, null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED
    )

    @Test
    fun `invisible text layer round trips words in order`() {
        val words = listOf(
            OcrWord("Hello", 300.0, 300.0, 400.0, 80.0, 95.0),
            OcrWord("OCR", 760.0, 300.0, 250.0, 80.0, 90.0),
            OcrWord("world", 300.0, 500.0, 420.0, 80.0, 88.0)
        )
        val bytes = PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PdfOcrTextLayer.add(doc, page, words, 300)
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }
        val text = Loader.loadPDF(bytes).use { PDFTextStripper().apply { sortByPosition = true }.getText(it) }
        assertEquals(listOf("Hello", "OCR", "world"), text.split(Regex("\\s+")).filter { it.isNotEmpty() })
    }

    @Test
    fun `tsv parsing keeps word rows with boxes and confidence`() {
        val tsv = "level\tpage_num\tblock_num\tpar_num\tline_num\tword_num\tleft\ttop\twidth\theight\tconf\ttext\n" +
            "4\t1\t1\t1\t1\t0\t10\t10\t100\t20\t-1\t\n" +
            "5\t1\t1\t1\t1\t1\t10\t10\t50\t20\t91.5\tHi\n"
        val words = TesseractEngine.parseTsv(tsv)
        assertEquals(1, words.size)
        assertEquals("Hi", words[0].text)
        assertEquals(91.5, words[0].confidence)
        assertEquals(50.0, words[0].width)
    }

    @Test
    fun `missing engine reports unavailable with remediation`() {
        val tool = PdfOcrTool(provider = { OcrEngineResolution.Missing("not found", TesseractLocator.remediation()) })
        val readiness = tool.readiness()
        assertIs<UtilityReadiness.Unavailable>(readiness)
        assertTrue(readiness.remediation.contains("Tesseract"))
        val findings = tool.validate(request(byteArrayOf(1, 2, 3)))
        assertTrue(findings.isNotEmpty())
    }

    @Test
    fun `recognizes rendered text when tesseract is installed`() {
        val resolution = TesseractLocator.locate(null)
        if (resolution !is OcrEngineResolution.Found || "eng" !in resolution.engine.languages) return
        val image = BufferedImage(1200, 400, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = Color.WHITE
        g.fillRect(0, 0, 1200, 400)
        g.color = Color.BLACK
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 120)
        g.drawString("Hello World", 80, 240)
        g.dispose()
        val png = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        val tool = PdfOcrTool(provider = { resolution })
        val result = tool.run(request(png, mapOf(PdfOcrTool.OUTPUT to PdfOcrTool.OUTPUT_TEXT)))
        assertTrue(String(result.output, Charsets.UTF_8).contains("Hello", ignoreCase = true))
        val pdf = tool.run(request(png))
        val text = Loader.loadPDF(pdf.output).use { PDFTextStripper().getText(it) }
        assertTrue(text.contains("World", ignoreCase = true))
    }
}
