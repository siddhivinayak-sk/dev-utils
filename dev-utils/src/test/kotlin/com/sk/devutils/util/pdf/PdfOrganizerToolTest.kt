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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PdfOrganizerToolTest {
    private val tool = PdfOrganizerTool()

    private fun sample(pages: Int, prefix: String = "Page"): ByteArray {
        PDDocument().use { doc ->
            for (i in 1..pages) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use {
                    it.beginText()
                    it.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                    it.newLineAtOffset(50f, 700f)
                    it.showText("$prefix $i")
                    it.endText()
                }
            }
            return ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }
    }

    private fun zipOf(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun request(input: ByteArray, secondary: ByteArray?, vararg options: Pair<String, String>) =
        UtilityRequest(input, secondary, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun run(input: ByteArray, action: String, vararg options: Pair<String, String>, secondary: ByteArray? = null) =
        tool.run(request(input, secondary, PdfOrganizerTool.ACTION to action, *options))

    private fun pageTexts(bytes: ByteArray): List<String> =
        Loader.loadPDF(bytes).use { doc ->
            (1..doc.numberOfPages).map { page ->
                PDFTextStripper().also { it.startPage = page; it.endPage = page }.getText(doc).trim()
            }
        }

    private fun unzip(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val found = mutableListOf<Pair<String, ByteArray>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                found += entry.name to zip.readAllBytes()
            }
        }
        return found
    }

    @Test
    fun mergeKeepsOrderAndAddsBookmarksPerFile() {
        val result = run(
            sample(2, "A"), "merge",
            PdfOrganizerTool.ADD_BOOKMARKS to "true",
            PdfOrganizerTool.FILE_NAME to "first.pdf",
            secondary = zipOf("second.pdf" to sample(1, "B"))
        )
        assertEquals(listOf("A 1", "A 2", "B 1"), pageTexts(result.output))
        Loader.loadPDF(result.output).use { doc ->
            val titles = doc.documentCatalog.documentOutline.children().map { it.title }
            assertEquals(listOf("first", "second"), titles)
        }
    }

    @Test
    fun splitIntoSinglePagesThenMergeRoundTrips() {
        val original = sample(3)
        val parts = unzip(run(original, "split-every", PdfOrganizerTool.EVERY to "1").output)
        assertEquals(3, parts.size)
        val merged = run(parts[0].second, "merge", secondary = zipOf(parts[1], parts[2])).output
        assertEquals(pageTexts(original), pageTexts(merged))
    }

    @Test
    fun splitByRangesWritesOneFilePerPart() {
        val parts = unzip(run(sample(5), "split-ranges", PdfOrganizerTool.PAGES to "1-2,5,4-").output)
        assertEquals(listOf(2, 1, 2), parts.map { pageTexts(it.second).size })
    }

    @Test
    fun invalidRangeIsReportedAndWritesNothing() {
        val findings = tool.validate(
            request(sample(3), null, PdfOrganizerTool.ACTION to "split-ranges", PdfOrganizerTool.PAGES to "1-9")
        )
        assertTrue(findings.single().reason.contains("9") && findings.single().reason.contains("3 pages"))
        assertFailsWith<IllegalArgumentException> {
            run(sample(3), "extract", PdfOrganizerTool.PAGES to "7")
        }
    }

    @Test
    fun reorderDeleteAndRotateApplyChanges() {
        val pdf = sample(3)
        assertEquals(listOf("Page 3", "Page 1", "Page 2"), pageTexts(run(pdf, "reorder", PdfOrganizerTool.ORDER to "3").output))
        assertEquals(listOf("Page 1", "Page 3"), pageTexts(run(pdf, "delete", PdfOrganizerTool.PAGES to "2").output))
        val rotated = run(pdf, "rotate", PdfOrganizerTool.PAGES to "2", PdfOrganizerTool.DEGREES to "90").output
        Loader.loadPDF(rotated).use { assertEquals(listOf(0, 90, 0), it.pages.map { page -> page.rotation }) }
    }

    @Test
    fun pageNumbersAndWatermarkAddText() {
        val numbered = run(sample(2), "page-numbers", PdfOrganizerTool.TEXT to "{page}/{pages}").output
        assertTrue(pageTexts(numbered)[1].contains("2/2"))
        val marked = run(sample(1), "watermark", PdfOrganizerTool.TEXT to "DRAFT").output
        assertTrue(pageTexts(marked)[0].contains("DRAFT"))
    }

    @Test
    fun bookmarksMetadataAndAttachmentsAreEdited() {
        val pdf = sample(2)
        val bookmarked = run(pdf, "bookmarks", PdfOrganizerTool.BOOKMARKS to "One|1\n-Child|2").output
        Loader.loadPDF(bookmarked).use {
            val top = it.documentCatalog.documentOutline.children().single()
            assertEquals("Child", top.children().single().title)
        }
        val titled = run(pdf, "metadata", PdfOrganizerTool.METADATA to "title=Hello").output
        Loader.loadPDF(titled).use { assertEquals("Hello", it.documentInformation.title) }
        val attached = run(titled, "attach", PdfOrganizerTool.ATTACHMENT_NAME to "n.txt", secondary = "data".toByteArray()).output
        Loader.loadPDF(attached).use { assertEquals(listOf("n.txt"), PdfOrganizerOps.embeddedFiles(it).keys.toList()) }
        val stripped = run(attached, "remove-metadata", PdfOrganizerTool.ATTACHMENT_NAME to "all")
        Loader.loadPDF(stripped.output).use {
            assertEquals(null, it.documentInformation.title)
            assertTrue(PdfOrganizerOps.embeddedFiles(it).isEmpty())
        }
    }

    @Test
    fun cropNUpAndInsertBlankChangePageGeometry() {
        val pdf = sample(2)
        Loader.loadPDF(run(pdf, "n-up", PdfOrganizerTool.COLUMNS to "2", PdfOrganizerTool.ROWS to "1").output).use {
            assertEquals(1, it.numberOfPages)
        }
        Loader.loadPDF(run(pdf, "insert-blank", PdfOrganizerTool.PAGES to "0,2").output).use {
            assertEquals(4, it.numberOfPages)
        }
        Loader.loadPDF(run(pdf, "crop", PdfOrganizerTool.MARGINS to "10").output).use {
            assertEquals(592f, it.getPage(0).cropBox.width)
        }
    }

    @Test
    fun optimizeReportsSizesAndLinearizeIsRefused() {
        val result = run(sample(2), "optimize")
        assertTrue(result.details.containsKey("sizeBefore") && result.details.containsKey("sizeAfter"))
        val findings = tool.validate(request(sample(1), null, PdfOrganizerTool.ACTION to "linearize"))
        assertTrue(findings.single().reason.contains("Linearization"))
    }

    @Test
    fun existingTargetIsRefusedUnlessOverwriteIsEnabled() {
        val target = Files.createTempFile("organizer", ".pdf")
        try {
            val options = arrayOf(PdfOrganizerTool.TARGET to target.toString())
            val refused = tool.validate(request(sample(1), null, PdfOrganizerTool.ACTION to "optimize", *options))
            assertTrue(refused.single().reason.contains("already exists"))
            run(sample(1), "optimize", *options, PdfOrganizerTool.OVERWRITE to "true")
            assertTrue(Files.size(target) > 0)
        } finally {
            Files.deleteIfExists(target)
        }
    }

    @Test
    fun oversizedInputNamesTheLimit() {
        val small = PdfOrganizerTool(PdfDocumentLimits(maxBytes = 10))
        val findings = small.validate(request(sample(1), null, PdfOrganizerTool.ACTION to "rotate"))
        assertTrue(findings.single().reason.contains("limit of 10 bytes"))
    }
}
