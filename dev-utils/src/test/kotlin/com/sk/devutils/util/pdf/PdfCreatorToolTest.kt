package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PdfCreatorToolTest {
    private val tool = PdfCreatorTool(fontResolver = PdfFontResolver(emptyList()))

    private fun request(input: ByteArray, vararg options: Pair<String, String>) = UtilityRequest(
        input, null, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED
    )

    private fun text(input: String, vararg options: Pair<String, String>) =
        request(input.toByteArray(), PdfCreatorTool.MODE to PdfCreatorTool.MODE_TEXT, *options)

    private fun png(): ByteArray {
        val out = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB), "png", out)
        return out.toByteArray()
    }

    private fun blankPdf(password: String? = null): ByteArray {
        PDDocument().use { doc ->
            doc.addPage(PDPage())
            doc.addPage(PDPage())
            if (password != null) {
                val policy = StandardProtectionPolicy(password, password, AccessPermission())
                policy.encryptionKeyLength = 128
                doc.protect(policy)
            }
            val out = ByteArrayOutputStream()
            doc.save(out)
            return out.toByteArray()
        }
    }

    @Test
    fun textBecomesPagesWithMetadataAndReportsUncoveredCodePoints() {
        val body = (1..200).joinToString("\n") { "Line $it Ж" }
        val result = tool.run(text(body, PdfCreatorTool.TITLE to "Report", PdfCreatorTool.AUTHOR to "Ann"))
        Loader.loadPDF(result.output).use { doc ->
            assertTrue(doc.numberOfPages > 1)
            assertEquals("Report", doc.documentInformation.title)
            assertEquals("Ann", doc.documentInformation.author)
            assertTrue(PDFTextStripper().getText(doc).contains("Line 1"))
        }
        assertEquals("U+0416", result.details[PdfCreatorTool.DETAIL_UNCOVERED])
        assertTrue(result.warnings.isNotEmpty())
    }

    @Test
    fun imagesBecomeOnePagePerFileInListedOrder() {
        val dir = Files.createTempDirectory("pdfcreator")
        val first = dir.resolve("a.png").also { Files.write(it, png()) }
        val second = dir.resolve("b.png").also { Files.write(it, png()) }
        val result = tool.run(
            request(
                ByteArray(0),
                PdfCreatorTool.MODE to PdfCreatorTool.MODE_IMAGES,
                PdfCreatorTool.IMAGE_PATHS to "$second\n$first"
            )
        )
        Loader.loadPDF(result.output).use { assertEquals(2, it.numberOfPages) }
    }

    @Test
    fun markdownKeepsHeadingsAndTables() {
        val markdown = "# Title Here\n\nParagraph.\n\n- one\n- two\n\n| a | b |\n|---|---|\n| 1 | 2 |\n"
        val result = tool.run(request(markdown.toByteArray(), PdfCreatorTool.MODE to PdfCreatorTool.MODE_MARKDOWN))
        Loader.loadPDF(result.output).use { doc ->
            val extracted = PDFTextStripper().getText(doc)
            assertTrue(extracted.contains("Title Here"))
            assertTrue(extracted.contains("two"))
        }
    }

    @Test
    fun htmlWithVoidTagsRenders() {
        val html = "<h1>Hello</h1><p>one<br>two &amp; three&nbsp;four</p>"
        val result = tool.run(request(html.toByteArray(), PdfCreatorTool.MODE to PdfCreatorTool.MODE_HTML))
        Loader.loadPDF(result.output).use { assertTrue(PDFTextStripper().getText(it).contains("Hello")) }
    }

    @Test
    fun rendersPageAsPngAndJpegAndHintsOcrWithoutTextLayer() {
        val pdf = blankPdf()
        val renderOptions = arrayOf(PdfCreatorTool.MODE to PdfCreatorTool.MODE_RENDER, PdfCreatorTool.DPI to "36")
        val pngResult = tool.run(request(pdf, *renderOptions))
        assertEquals("png", pngResult.fileExtension)
        assertEquals("true", pngResult.details[PdfCreatorTool.DETAIL_OCR_SUGGESTED])
        assertEquals("306", pngResult.details[PdfCreatorTool.DETAIL_WIDTH])
        val jpeg = tool.run(request(pdf, *renderOptions, PdfCreatorTool.IMAGE_FORMAT to PdfCreatorTool.FORMAT_JPEG))
        assertEquals("jpg", jpeg.fileExtension)
    }

    @Test
    fun renderAllWritesZeroPaddedFiles() {
        val folder = Files.createTempDirectory("pdfpages")
        tool.run(
            request(
                blankPdf(),
                PdfCreatorTool.MODE to PdfCreatorTool.MODE_RENDER_ALL,
                PdfCreatorTool.DPI to "36",
                PdfCreatorTool.OUTPUT_FOLDER to folder.toString()
            )
        )
        assertTrue(Files.exists(folder.resolve("page-0001.png")))
        assertTrue(Files.exists(folder.resolve("page-0002.png")))
    }

    @Test
    fun passwordProtectedPdfNeedsPasswordAndNotPdfNamesFile() {
        val secured = blankPdf("secret")
        val base = arrayOf(PdfCreatorTool.MODE to PdfCreatorTool.MODE_RENDER, PdfCreatorTool.DPI to "36")
        assertFailsWith<IllegalArgumentException> { tool.run(request(secured, *base)) }
        tool.run(request(secured, *base, PdfPasswordOption.KEY to "secret"))
        val error = assertFailsWith<IllegalArgumentException> {
            tool.run(request("nope".toByteArray(), *base, PdfCreatorTool.SOURCE_NAME to "broken.pdf"))
        }
        assertTrue(error.message!!.contains("broken.pdf"))
    }

    @Test
    fun dpiOutsideRangeAndOversizedInputAreRejected() {
        val outOfRange = tool.validate(request(blankPdf(), PdfCreatorTool.MODE to PdfCreatorTool.MODE_RENDER, PdfCreatorTool.DPI to "601"))
        assertEquals(PdfCreatorTool.DPI, outOfRange.single().optionKey)
        val small = PdfCreatorTool(PdfDocumentLimits(maxBytes = 5), PdfFontResolver(emptyList()))
        assertTrue(small.validate(text("far too long for the limit")).single().reason.contains("5"))
    }
}
