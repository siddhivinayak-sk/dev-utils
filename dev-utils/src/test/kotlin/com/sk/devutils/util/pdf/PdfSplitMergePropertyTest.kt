package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.DisplayName

@OptIn(ExperimentalKotest::class)
class PdfSplitMergePropertyTest {

    private val tool = PdfOrganizerTool()

    private fun sample(pageCount: Int, seed: Int): ByteArray {
        PDDocument().use { doc ->
            for (i in 1..pageCount) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use {
                    it.beginText()
                    it.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                    it.newLineAtOffset(50f, 700f)
                    it.showText("Doc$seed page$i")
                    it.endText()
                }
            }
            return ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }
    }

    private fun run(input: ByteArray, secondary: ByteArray?, vararg options: Pair<String, String>) =
        tool.run(
            UtilityRequest(
                input, secondary, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED
            )
        )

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

    private fun zipOf(files: List<Pair<String, ByteArray>>): ByteArray {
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

    @Test
    @DisplayName("Property 2: PDF split-then-merge preserves content")
    fun splitThenMergePreservesPageCountAndText(): Unit = runBlocking {
        checkAll(
            PropTestConfig(iterations = 100, seed = 20240602L),
            Arb.int(1..8),
            Arb.list(Arb.int(1..3), 1..4),
            Arb.int(0..1000)
        ) { pageCount, chunkSizes, seed ->
            val original = sample(pageCount, seed)

            val ranges = mutableListOf<String>()
            var next = 1
            for (size in chunkSizes) {
                if (next > pageCount) break
                val end = minOf(next + size - 1, pageCount)
                ranges += if (next == end) "$next" else "$next-$end"
                next = end + 1
            }
            if (next <= pageCount) ranges += "$next-$pageCount"

            val parts = unzip(run(original, null, PdfOrganizerTool.ACTION to "split-ranges", PdfOrganizerTool.PAGES to ranges.joinToString(",")).output)
            assertEquals(ranges.size, parts.size)

            val merged = if (parts.size == 1) {
                parts.single().second
            } else {
                run(parts.first().second, zipOf(parts.drop(1)), PdfOrganizerTool.ACTION to "merge").output
            }

            assertEquals(pageCount, pageTexts(merged).size)
            assertEquals(pageTexts(original), pageTexts(merged))
        }
    }
}
