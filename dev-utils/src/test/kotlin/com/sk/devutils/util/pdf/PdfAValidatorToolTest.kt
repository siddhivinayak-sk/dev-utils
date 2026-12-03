package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PdfAValidatorToolTest {
    private val tool = PdfAValidatorTool()

    private fun plainPdf(): ByteArray =
        PDDocument().use { doc ->
            doc.addPage(PDPage())
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }

    private fun request(input: ByteArray, options: Map<String, String> = emptyMap()) = UtilityRequest(
        input, null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED
    )

    @Test
    fun `plain pdf is non-compliant with listed rules and a summary`() {
        val result = tool.run(request(plainPdf(), mapOf(PdfAValidatorTool.FLAVOUR to "PDF/A-2b")))
        val text = String(result.output, Charsets.UTF_8)
        assertEquals("non-compliant", result.details["verdict"])
        assertEquals("2b", result.details["flavour"])
        assertTrue(text.contains("Clause "))
        assertTrue(text.contains("Summary: non-compliant with PDF/A-2b"))
        assertFalse(result.verdict!!.valid)
    }

    @Test
    fun `json report and rule cap are honoured`() {
        val result = tool.run(
            request(
                plainPdf(),
                mapOf(PdfAValidatorTool.FLAVOUR to "PDF/A-1b", PdfAValidatorTool.FORMAT to "json", PdfAValidatorTool.MAX_PER_RULE to "1")
            )
        )
        val text = String(result.output, Charsets.UTF_8)
        assertTrue(text.startsWith("{\"verdict\":\"non-compliant\""))
        assertTrue(text.contains("\"clause\""))
    }

    @Test
    fun `unparseable input is reported as non-compliant`() {
        val result = tool.run(request("not a pdf at all".toByteArray()))
        assertEquals("non-compliant", result.details["verdict"])
        assertTrue(result.warnings.any { it.startsWith("Parse error") })
    }

    @Test
    fun `declared flavour is read from xmp`() {
        assertEquals("2b", PdfAValidatorTool.declaredFrom("<pdfaid:part>2</pdfaid:part><pdfaid:conformance>B</pdfaid:conformance>"))
        assertEquals("4f", PdfAValidatorTool.declaredFrom("<rdf:Description pdfaid:part=\"4\" pdfaid:conformance=\"F\"/>"))
        assertEquals("4", PdfAValidatorTool.declaredFrom("<pdfaid:part>4</pdfaid:part>"))
        assertNull(PdfAValidatorTool.declaredFrom("<x/>"))
    }

    @Test
    fun `readiness is unavailable when veraPDF cannot load`() {
        val broken = PdfAValidatorTool(foundryLoader = { throw NoClassDefFoundError("org/verapdf/pdfa/Foundries") })
        assertIs<UtilityReadiness.Unavailable>(broken.readiness())
        assertEquals(UtilityReadiness.Ready, tool.readiness())
    }

    @Test
    fun `oversized input is rejected naming the limit`() {
        val limited = PdfAValidatorTool(PdfDocumentLimits(maxBytes = 10))
        val finding = limited.validate(request(plainPdf())).single()
        assertNotNull(finding.reason.takeIf { it.contains("limit of 10 bytes") })
    }
}
