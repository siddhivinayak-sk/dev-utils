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
import org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PdfARepairerToolTest {
    private val tool = PdfARepairerTool()

    private fun samplePdf(script: Boolean = false): ByteArray =
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use {
                it.beginText()
                it.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                it.newLineAtOffset(50f, 700f)
                it.showText("Hello")
                it.endText()
            }
            if (script) doc.documentCatalog.openAction = PDActionJavaScript("app.alert(1)")
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }

    private fun request(input: ByteArray, options: Map<String, String> = emptyMap()) = UtilityRequest(
        input, null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED
    )

    @Test
    fun `plan lists failed rules and planned fixes without changing anything`() {
        val result = tool.run(request(samplePdf(script = true)))
        val text = String(result.output, Charsets.UTF_8)
        assertTrue(text.contains("Planned fixes:"))
        assertTrue(text.contains("Remove JavaScript"))
        assertTrue(text.contains("[changes or removes content]"))
    }

    @Test
    fun `repair removes javascript adds metadata and reports before and after`() {
        val result = tool.run(
            request(samplePdf(script = true), mapOf(PdfARepairerTool.ACTION to "Repair", PdfARepairerTool.FLAVOUR to "PDF/A-2b"))
        )
        assertEquals(result.details["pagesBefore"], result.details["pagesAfter"])
        assertNotNull(result.details["verdict"])
        assertTrue(result.details.getValue("fixesApplied").contains("Remove JavaScript"))
        Loader.loadPDF(result.output).use { doc ->
            assertEquals(null, doc.documentCatalog.openAction)
            assertNotNull(doc.documentCatalog.metadata)
            assertEquals(1, doc.documentCatalog.outputIntents.size)
        }
        assertEquals(result.details["pdfaIdentified"] == "true", result.verdict!!.valid)
    }

    @Test
    fun `repairing the output again gives the same verdict`() {
        val options = mapOf(PdfARepairerTool.ACTION to "Repair", PdfARepairerTool.FLAVOUR to "PDF/A-2b")
        val first = tool.run(request(samplePdf(), options))
        val second = tool.run(request(first.output, options))
        assertEquals(first.details["verdict"], second.details["verdict"])
    }

    @Test
    fun `output path equal to the input path is refused and nothing is written`() {
        val file = Files.createTempFile("pdfa-repair", ".pdf")
        try {
            Files.write(file, samplePdf())
            val findings = tool.validate(
                request(
                    samplePdf(),
                    mapOf(
                        PdfARepairerTool.ACTION to "Repair",
                        PdfARepairerTool.SOURCE_PATH to file.toString(),
                        PdfARepairerTool.TARGET to file.toString(),
                        PdfARepairerTool.OVERWRITE to "true"
                    )
                )
            )
            assertFalse(findings.isEmpty())
            assertTrue(findings.single().reason.contains("equals the input path"))
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
