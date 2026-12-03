package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.jupiter.api.DisplayName
import java.io.ByteArrayOutputStream

class PdfRedactionPropertyTest {

    private val tool = PdfRedactorTool()

    private data class Line(val text: String, val secret: Boolean)

    private val documents: Arb<List<Line>> =
        Arb.list(Arb.int(0..1), 1..5).map { flags ->
            val withSecret = listOf(1) + flags
            withSecret.mapIndexed { index, flag ->
                if (flag == 1) Line("SECRET${100000 + index * 7919 + flags.sum() * 31}", true)
                else Line("keep text${"abcdefghij".substring(index % 5, 5 + index % 5)}", false)
            }
        }

    private fun build(lines: List<Line>): ByteArray =
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use {
                it.beginText()
                it.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                it.newLineAtOffset(50f, 700f)
                lines.forEachIndexed { index, line ->
                    if (index > 0) it.newLineAtOffset(0f, -30f)
                    it.showText(line.text)
                }
                it.endText()
            }
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }

    private fun extract(bytes: ByteArray): String = Loader.loadPDF(bytes).use { PDFTextStripper().getText(it) }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: devutils-v1-1-expansion, Property 15: PDF redaction removes marked content (Validates: Requirements 23.20)")
    fun redactedTextIsNotExtractableAndOtherTextIsPreserved(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 100), documents, Arb.int(0..1)) { lines, regexFlag ->
            val options = mutableMapOf(
                PdfRedactorTool.ACTION to PdfRedactorTool.ACTION_APPLY,
                PdfRedactorTool.CONFIRM to "true"
            )
            if (regexFlag == 1) {
                options[PdfRedactorTool.SEARCH_TEXT] = "SECRET\\d{6}"
                options[PdfRedactorTool.SEARCH_MODE] = PdfRedactorTool.MODE_REGEX
            } else {
                options[PdfRedactorTool.SEARCH_TEXT] = "SECRET"
            }
            val result = tool.run(
                UtilityRequest(build(lines), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
            )
            val extracted = extract(result.output)
            assertFalse(extracted.contains("SECRET"), extracted)
            if (regexFlag == 1) {
                lines.filter { it.secret }.forEach {
                    assertFalse(extracted.contains(it.text.removePrefix("SECRET")), extracted)
                }
            }
            lines.filter { !it.secret }.forEach { assertTrue(extracted.contains(it.text), "lost ${it.text} in $extracted") }
            assertEquals("verified", result.details["verification"])
            if (regexFlag == 1) {
                assertEquals(lines.filter { it.secret }.sumOf { it.text.length }.toString(), result.details["charactersRemoved"])
            }
        }
    }
}
