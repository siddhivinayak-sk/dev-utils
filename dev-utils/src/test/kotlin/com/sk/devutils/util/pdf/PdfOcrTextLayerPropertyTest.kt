package com.sk.devutils.util.pdf

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.filter
import io.kotest.property.checkAll
import io.kotest.property.arbitrary.Codepoint
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PdfOcrTextLayerPropertyTest {

    private class Spec(val text: String, val left: Int, val width: Int)

    private val specs: Arb<List<Spec>> = Arb.list(
        Arb.bind(
            Arb.string(1..10, Codepoint.alphanumeric()),
            Arb.int(0..300),
            Arb.int(20..250)
        ) { text, left, width -> Spec(text, left, width) },
        1..12
    )

    private fun tsv(words: List<Spec>): String {
        val header = "level\tpage_num\tblock_num\tpar_num\tline_num\tword_num\tleft\ttop\twidth\theight\tconf\ttext\n"
        val rows = words.mapIndexed { index, spec ->
            "5\t1\t1\t1\t${index + 1}\t1\t${spec.left}\t${20 + index * 50}\t${spec.width}\t20\t90.5\t${spec.text}"
        }
        return header + rows.joinToString("\n") + "\n"
    }

    private fun basePage(doc: PDDocument): PDPage {
        val page = PDPage(PDRectangle.LETTER)
        doc.addPage(page)
        PDPageContentStream(doc, page).use {
            it.setNonStrokingColor(Color.BLUE)
            it.addRect(50f, 50f, 200f, 100f)
            it.fill()
            it.setNonStrokingColor(Color.RED)
            it.addRect(300f, 400f, 150f, 150f)
            it.fill()
        }
        return page
    }

    private fun render(bytes: ByteArray): BufferedImage =
        Loader.loadPDF(bytes).use { PDFRenderer(it).renderImageWithDPI(0, RENDER_DPI) }

    private fun sameImage(a: BufferedImage, b: BufferedImage): Boolean {
        if (a.width != b.width || a.height != b.height) return false
        for (y in 0 until a.height) for (x in 0 until a.width) if (a.getRGB(x, y) != b.getRGB(x, y)) return false
        return true
    }

    @OptIn(ExperimentalKotest::class)
    @Test
    fun `text layer round trips recognised words in order and leaves appearance unchanged`() = runBlocking {
        checkAll(PropTestConfig(iterations = ITERATIONS, seed = PROPERTY_SEED), specs) { generated ->
            val words = TesseractEngine.parseTsv(tsv(generated))
            assertEquals(generated.map { it.text }, words.map { it.text })

            val before = PDDocument().use { doc ->
                basePage(doc)
                ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
            }
            val after = PDDocument().use { doc ->
                PdfOcrTextLayer.add(doc, basePage(doc), words, 72)
                ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
            }

            val extracted = Loader.loadPDF(after).use { PDFTextStripper().getText(it) }
                .split(Regex("\\s+")).filter { it.isNotEmpty() }
            assertEquals(generated.map { it.text }, extracted)
            assertTrue(sameImage(render(before), render(after)), "page appearance changed")
        }
        Unit
    }

    private companion object {
        const val ITERATIONS = 100
        const val RENDER_DPI = 30f
        const val PROPERTY_SEED = 0x5EEDL
    }
}
