package com.sk.devutils.util.pdf

import com.fasterxml.jackson.databind.ObjectMapper
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.string
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.checkAll
import io.kotest.common.ExperimentalKotest
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalKotest::class)
class PdfFormsFillExportPropertyTest {

    private val tool = PdfFormsTool()
    private val mapper = ObjectMapper()

    private val colors = listOf("red", "green", "blue")
    private val sizes = listOf("small", "large")

    private fun request(input: ByteArray, vararg options: Pair<String, String>) =
        UtilityRequest(input, null, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private val template: ByteArray by lazy {
        val blank = PDDocument().use { doc ->
            doc.addPage(PDPage())
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }
        val spec = listOf(
            "name|text|1|50,700,200,20",
            "agree|checkbox|1|50,660,15,15",
            "color|combo|1|50,620,100,20||red;green;blue",
            "size|radio|1|50,580,15,15||small;large"
        ).joinToString("\n")
        tool.run(request(blank, "action" to "create", "fields" to spec)).output
    }

    private data class FormValues(val name: String, val agree: Boolean, val color: String, val size: String)

    private val formValues: Arb<FormValues> = arbitrary { rs ->
        val chars = Arb.string(0..30, Codepoint.alphanumeric())
        FormValues(
            chars.sample(rs).value,
            Arb.boolean().sample(rs).value,
            Arb.element(colors).sample(rs).value,
            Arb.element(sizes).sample(rs).value
        )
    }

    @Test
    fun fillingValidValuesThenExportingReturnsSuppliedValues() {
        runBlocking {
        val pdf = template
        checkAll(PropTestConfig(iterations = 100), formValues) { v ->
            val json = mapper.writeValueAsString(
                mapOf("name" to v.name, "agree" to v.agree, "color" to v.color, "size" to v.size)
            )
            val filled = tool.run(request(pdf, "action" to "fill", "values" to json))
            assertTrue(filled.warnings.isEmpty(), filled.warnings.toString())
            val exported = mapper.readTree(tool.run(request(filled.output, "action" to "export")).output)
            assertEquals(v.name, exported["name"].asText())
            assertEquals(v.agree, exported["agree"].asBoolean())
            assertEquals(v.color, exported["color"].asText())
            assertEquals(v.size, exported["size"].asText())
        }
        }
    }
}
