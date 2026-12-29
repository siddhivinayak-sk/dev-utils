package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.UtilityRequest
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import org.apache.pdfbox.pdmodel.common.PDPageLabelRange
import org.apache.pdfbox.pdmodel.common.PDPageLabels
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PdfExtractorToolTest {

    private val tool = PdfExtractorTool()

    private fun sample(password: String? = null): ByteArray {
        PDDocument().use { doc ->
            doc.documentInformation.title = "Sample Title"
            val first = PDPage()
            val second = PDPage()
            doc.addPage(first)
            doc.addPage(second)
            PDPageContentStream(doc, first).use {
                it.beginText()
                it.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                it.newLineAtOffset(50f, 700f)
                it.showText("Hello extractor")
                it.endText()
                it.drawImage(LosslessFactory.createFromImage(doc, BufferedImage(4, 3, BufferedImage.TYPE_INT_RGB)), 50f, 500f)
            }
            val outline = PDDocumentOutline()
            doc.documentCatalog.documentOutline = outline
            outline.addLast(PDOutlineItem().also { it.title = "Chapter"; it.destination = org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination().also { d -> d.page = first } })
            val spec = PDComplexFileSpecification()
            spec.file = "note.txt"
            spec.embeddedFile = PDEmbeddedFile(doc, ByteArrayInputStream("attached".toByteArray())).also { it.subtype = "text/plain" }
            val tree = PDEmbeddedFilesNameTreeNode()
            tree.names = mapOf("note.txt" to spec)
            doc.documentCatalog.names = PDDocumentNameDictionary(doc.documentCatalog).also { it.embeddedFiles = tree }
            val labels = PDPageLabels(doc)
            labels.setLabelItem(0, PDPageLabelRange().also { it.style = PDPageLabelRange.STYLE_ROMAN_LOWER })
            doc.documentCatalog.pageLabels = labels
            if (password != null) {
                doc.protect(StandardProtectionPolicy(password, password, org.apache.pdfbox.pdmodel.encryption.AccessPermission()))
            }
            return ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }
    }

    private fun request(input: ByteArray, vararg options: Pair<String, String>) =
        UtilityRequest(input, null, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun run(input: ByteArray, action: String, vararg options: Pair<String, String>) =
        tool.run(request(input, PdfExtractorTool.ACTION to action, *options))

    @Test
    fun infoShowsMetadataPagesAndEncryption() {
        val text = run(sample(), "info").output.toString(Charsets.UTF_8)
        assertContains(text, "title: Sample Title")
        assertContains(text, "pages: 2")
        assertContains(text, "encrypted: false")
    }

    @Test
    fun textByRangeReportsPagesWithoutTextLayerAndOcrHint() {
        val result = run(sample(), "text")
        val text = result.output.toString(Charsets.UTF_8)
        assertContains(text, "Hello extractor")
        assertEquals("2", result.details[PdfExtractorTool.DETAIL_NO_TEXT_PAGES])
        assertTrue(result.warnings.any { it.contains("PDF OCR") })
        val onlyFirst = run(sample(), "text", PdfExtractorTool.PAGES to "1").details
        assertTrue(PdfExtractorTool.DETAIL_NO_TEXT_PAGES !in onlyFirst)
    }

    @Test
    fun listsImagesAttachmentsBookmarksFontsAndLabels() {
        val pdf = sample()
        assertContains(run(pdf, "images").output.toString(Charsets.UTF_8), "1\t1\t4\t3")
        assertContains(run(pdf, "attachments").output.toString(Charsets.UTF_8), "note.txt")
        assertContains(run(pdf, "bookmarks").output.toString(Charsets.UTF_8), "Chapter\t1")
        assertContains(run(pdf, "fonts").output.toString(Charsets.UTF_8), "false")
        assertContains(run(pdf, "labels").output.toString(Charsets.UTF_8), "1\ti")
    }

    @Test
    fun savesAttachmentAndImages() {
        val pdf = sample()
        assertEquals("attached", String(run(pdf, "save-attachment", PdfExtractorTool.ITEM to "1").output))
        val image = run(pdf, "save-image", PdfExtractorTool.ITEM to "1")
        assertEquals(OutputKind.BINARY, image.outputKind)
        assertEquals("png", image.fileExtension)
        val all = run(pdf, "save-image")
        assertEquals("png", all.fileExtension)
        assertTrue(all.output.contentEquals(image.output))
    }

    @Test
    fun jsonExportContainsAllSections() {
        val json = run(sample(), "json").output.toString(Charsets.UTF_8)
        for (key in listOf("info", "pages", "noTextLayerPages", "images", "attachments", "bookmarks", "links", "annotations", "fonts", "pageLabels")) {
            assertContains(json, "\"$key\":")
        }
    }

    @Test
    fun passwordProtectedPdfRequestsPasswordAndExtractsNothingWithoutIt() {
        val pdf = sample("secret")
        val findings = tool.validate(request(pdf, PdfExtractorTool.ACTION to "text"))
        assertEquals(PdfPasswordOption.KEY, findings.single().optionKey)
        val ok = run(pdf, "info", PdfPasswordOption.KEY to "secret")
        assertContains(ok.output.toString(Charsets.UTF_8), "encrypted: true")
    }

    @Test
    fun invalidRangeAndExceededLimitAreFindings() {
        val pdf = sample()
        assertEquals(PdfExtractorTool.PAGES, tool.validate(request(pdf, PdfExtractorTool.PAGES to "5")).single().optionKey)
        assertEquals(PdfExtractorTool.PAGES, tool.validate(request(pdf, PdfExtractorTool.PAGES to "x-y")).single().optionKey)
        val limited = PdfExtractorTool(PdfDocumentLimits(maxPages = 1)).validate(request(pdf))
        assertContains(limited.single().reason, "1 pages")
    }

    @Test
    fun runRejectsInvalidRequestsWithValidationReasons() {
        val pdf = sample()
        val protectedPdf = sample("secret")
        val requests = listOf(
            request(byteArrayOf(), PdfExtractorTool.ACTION to "unknown"),
            request(byteArrayOf()),
            request("not a pdf".toByteArray()),
            request(pdf, PdfExtractorTool.PAGES to "5"),
            request(protectedPdf),
            request(protectedPdf, PdfPasswordOption.KEY to "wrong")
        )
        for (request in requests) {
            val expected = tool.validate(request).single().reason
            assertEquals(expected, assertFailsWith<IllegalArgumentException> { tool.run(request) }.message)
        }
        val limited = PdfExtractorTool(PdfDocumentLimits(maxPages = 1))
        val request = request(pdf)
        val expected = limited.validate(request).single().reason
        assertEquals(expected, assertFailsWith<IllegalArgumentException> { limited.run(request) }.message)
    }

    @Test
    fun xmpAbsentIsReported() {
        assertNotNull(run(sample(), "xmp").warnings.firstOrNull())
    }
}
