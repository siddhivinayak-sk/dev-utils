package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.arbitrary.bind
import io.kotest.property.checkAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript
import org.junit.jupiter.api.DisplayName
import java.io.ByteArrayOutputStream

@OptIn(ExperimentalKotest::class)
class PdfARepairIdempotencePropertyTest {

    private val tool = PdfARepairerTool()

    private data class Sample(val pages: Int, val text: String, val script: Boolean, val flavour: String)

    private val flavours = listOf("PDF/A-1b", "PDF/A-2b", "PDF/A-3b")

    private val samples: Arb<Sample> = Arb.int(0..10_000).map { n ->
        Sample(1 + n % 2, "Text${n % 977}", (n / 2) % 2 == 0, flavours[(n / 4) % flavours.size])
    }

    private fun build(sample: Sample): ByteArray =
        PDDocument().use { doc ->
            repeat(sample.pages) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use {
                    it.beginText()
                    it.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                    it.newLineAtOffset(50f, 700f)
                    it.showText(sample.text)
                    it.endText()
                }
            }
            if (sample.script) doc.documentCatalog.openAction = PDActionJavaScript("app.alert(1)")
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }

    private fun repair(input: ByteArray, flavour: String): UtilityResult =
        tool.run(
            UtilityRequest(
                input,
                null,
                mapOf(PdfARepairerTool.ACTION to "Repair", PdfARepairerTool.FLAVOUR to flavour),
                Charsets.UTF_8,
                CancellationToken.NEVER,
                ProgressSink.IGNORED
            )
        )

    private fun remaining(result: UtilityResult): Set<String> =
        (result.preview as PreviewModel.Table).rows.filter { it[3] == "failed" }.map { it[0] }.toSet()

    private fun fixed(result: UtilityResult): Set<String> =
        (result.preview as PreviewModel.Table).rows.filter { it[2] == "failed" && it[3] == "ok" }.map { it[0] }.toSet()

    @Test
    @DisplayName("Feature: devutils-v1-1-expansion, Property 17: PDF/A repair is idempotent per flavour (veraPDF is slow, so few iterations on small PDFs)")
    fun `repair is idempotent per flavour with few iterations because veraPDF is slow`(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 12, seed = 17L), samples) { sample ->
            val first = repair(build(sample), sample.flavour)
            val second = repair(first.output, sample.flavour)
            assertEquals(first.details["verdict"], second.details["verdict"])
            assertEquals(first.verdict!!.valid, second.verdict!!.valid)
            assertEquals(first.details["pdfaIdentified"], second.details["pdfaIdentified"])
            assertEquals(remaining(first), remaining(second))
            assertTrue(fixed(second).isEmpty(), "second repair fixed rules: ${fixed(second)}")
            assertEquals(first.details["failedRulesAfter"], second.details["failedRulesAfter"])
        }
    }
}
