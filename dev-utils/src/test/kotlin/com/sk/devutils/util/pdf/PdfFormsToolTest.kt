package com.sk.devutils.util.pdf

import com.fasterxml.jackson.databind.ObjectMapper
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PdfFormsToolTest {

    private val tool = PdfFormsTool()
    private val mapper = ObjectMapper()

    private fun request(input: ByteArray, secondary: ByteArray?, vararg options: Pair<String, String>) =
        UtilityRequest(input, secondary, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun run(input: ByteArray, vararg options: Pair<String, String>, secondary: ByteArray? = null): UtilityResult =
        tool.run(request(input, secondary, *options))

    private fun blank(): ByteArray =
        PDDocument().use { doc ->
            doc.addPage(PDPage())
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }

    private val fieldSpec = listOf(
        "name|text|1|50,700,200,20",
        "agree|checkbox|1|50,660,15,15",
        "color|combo|1|50,620,100,20||red;green;blue",
        "size|radio|1|50,580,15,15||small;large"
    ).joinToString("\n")

    private fun form(): ByteArray = run(blank(), "action" to "create", "fields" to fieldSpec).output

    private fun exported(pdf: ByteArray) =
        mapper.readTree(run(pdf, "action" to "export").output)

    @Test
    fun createThenListShowsAllFieldsWithTypes() {
        val rows = mapper.readTree(run(form(), "action" to "list").output)
        assertEquals(listOf("name", "agree", "color", "size"), rows.map { it["name"].asText() })
        assertEquals(listOf("text", "checkbox", "combo", "radio"), rows.map { it["type"].asText() })
        assertTrue(rows[0].has("required") && rows[0].has("readOnly"))
    }

    @Test
    fun fillThenExportReturnsSuppliedValues() {
        val filled = run(
            form(), "action" to "fill",
            "values" to """{"name":"Ada","agree":true,"color":"green","size":"large"}"""
        )
        val values = exported(filled.output)
        assertEquals("Ada", values["name"].asText())
        assertTrue(values["agree"].asBoolean())
        assertEquals("green", values["color"].asText())
        assertEquals("large", values["size"].asText())
    }

    @Test
    fun unmatchedKeysAndDisallowedValuesAreReportedAndFieldLeftUnchanged() {
        val result = run(
            form(), "action" to "fill",
            "values" to """{"name":"Ada","missing":"x","color":"purple"}"""
        )
        assertTrue(result.warnings.any { "missing" in it })
        assertTrue(result.warnings.any { "color" in it && "red" in it && "green" in it })
        val values = exported(result.output)
        assertEquals("Ada", values["name"].asText())
        assertEquals("", values["color"].asText())
    }

    @Test
    fun xfdfExportImportRoundTrip() {
        val filled = run(form(), "action" to "fill", "values" to """{"name":"Grace","color":"blue"}""").output
        val xfdf = run(filled, "action" to "export", "format" to "xfdf").output
        val imported = run(form(), "action" to "import", secondary = xfdf)
        val values = exported(imported.output)
        assertEquals("Grace", values["name"].asText())
        assertEquals("blue", values["color"].asText())
    }

    @Test
    fun flattenRemovesFields() {
        val flat = run(
            run(form(), "action" to "fill", "values" to """{"name":"Ada"}""").output,
            "action" to "flatten"
        )
        Loader.loadPDF(flat.output).use { assertTrue(it.documentCatalog.acroForm?.fields.orEmpty().isEmpty()) }
    }

    @Test
    fun documentWithoutFormReportsNoFields() {
        val result = run(blank(), "action" to "list")
        assertTrue(result.warnings.any { it == PdfFormsTool.NO_FORM })
        assertNotNull(result.details["fields"])
    }

    @Test
    fun invalidJsonValuesAreRejected() {
        val findings = tool.validate(request(form(), null, "action" to "fill", "values" to "[1]"))
        assertEquals("values", findings.single().optionKey)
    }
}
