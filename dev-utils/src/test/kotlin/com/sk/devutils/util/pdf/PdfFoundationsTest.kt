package com.sk.devutils.util.pdf

import com.vladsch.flexmark.pdf.converter.PdfConverterExtension
import com.vladsch.flexmark.html.HtmlRenderer
import com.vladsch.flexmark.parser.Parser
import com.vladsch.flexmark.util.data.MutableDataSet
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PdfFoundationsTest {

    private fun pdf(pages: Int, password: String? = null): ByteArray {
        PDDocument().use { doc ->
            repeat(pages) { doc.addPage(PDPage()) }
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
    fun defaultsMatchRequirement() {
        val limits = PdfDocumentLimits.DEFAULT
        assertEquals(200L * 1024 * 1024, limits.maxBytes)
        assertEquals(5000, limits.maxPages)
        assertEquals(120_000L, limits.timeoutMillis)
        assertEquals(limits.maxBytes, limits.toUtilityLimits().maxInputBytes)
    }

    @Test
    fun limitsRejectOversizedInputAndPages() {
        val limits = PdfDocumentLimits(maxBytes = 10, maxPages = 2, timeoutMillis = 1000)
        assertNotNull(limits.checkSize(11))
        assertNull(limits.checkSize(10))
        assertNotNull(limits.checkPages(3))
        assertNull(limits.checkPages(2))
    }

    @Test
    fun policyAppliesPerUtilityOverride() {
        val custom = PdfDocumentLimits(maxPages = 10)
        val policy = PdfLimitPolicy().withOverride("pdf.extractor", custom)
        assertEquals(custom, policy.limitsFor("pdf.extractor"))
        assertEquals(PdfDocumentLimits.DEFAULT, policy.limitsFor("pdf.creator"))
    }

    @Test
    fun passwordOptionIsSecret() {
        val option = PdfPasswordOption.option("Password")
        assertTrue(option.secret)
        assertEquals(PdfPasswordOption.KEY, option.key)
    }

    @Test
    fun openReportsMissingAndWrongPasswordAsFindings() {
        val bytes = pdf(1, "secret")
        val missing = assertIs<PdfOpenResult.Rejected>(PdfPasswordOption.open(bytes, ""))
        assertEquals(PdfPasswordOption.KEY, missing.finding.optionKey)
        assertIs<PdfOpenResult.Rejected>(PdfPasswordOption.open(bytes, "nope"))
        val ok = assertIs<PdfOpenResult.Opened>(PdfPasswordOption.open(bytes, "secret"))
        ok.document.close()
    }

    @Test
    fun openRejectsTooManyPages() {
        val result = PdfPasswordOption.open(pdf(3), "", PdfDocumentLimits(maxPages = 2))
        assertIs<PdfOpenResult.Rejected>(result)
    }

    @Test
    fun fontResolverFallsBackToStandardFonts() {
        val resolver = PdfFontResolver(emptyList())
        val bold = assertIs<ResolvedPdfFont.Standard>(resolver.resolve("Arial", bold = true))
        assertEquals("Helvetica-Bold", bold.name.getName())
        assertIs<ResolvedPdfFont.Standard>(resolver.resolve("Unknown Family"))
        PDDocument().use { assertNotNull(resolver.load(it, "Courier New")) }
    }

    @Test
    fun markdownToPdfExportStillWorks() {
        val html = HtmlRenderer.builder().build().render(Parser.builder().build().parse("# Title\n\nSome **bold** text."))
        val out = ByteArrayOutputStream()
        PdfConverterExtension.exportToPdf(out, "<html><body>$html</body></html>", "", MutableDataSet())
        assertTrue(out.size() > 0)
        Loader.loadPDF(out.toByteArray()).use { assertEquals(1, it.numberOfPages) }
    }
}