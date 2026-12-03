package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import com.sk.devutils.util.spi.UtilityReadiness

class PdfErrorHandlingTest {

    private fun pdf(pages: Int = 1, password: String? = null, configure: (PDDocument) -> Unit = {}): ByteArray =
        PDDocument().use { doc ->
            repeat(pages) { doc.addPage(PDPage()) }
            configure(doc)
            if (password != null) {
                val policy = StandardProtectionPolicy(password, password, AccessPermission())
                policy.encryptionKeyLength = 128
                doc.protect(policy)
            }
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }

    private fun request(input: ByteArray, vararg options: Pair<String, String>) =
        UtilityRequest(input, null, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private val redactOptions = arrayOf(PdfRedactorTool.SEARCH_TEXT to "secret")

    private fun tools(): Map<String, Pair<Utility, Array<Pair<String, String>>>> = mapOf(
        "organizer" to (PdfOrganizerTool() to arrayOf(PdfOrganizerTool.ACTION to "optimize")),
        "forms" to (PdfFormsTool() to arrayOf("action" to "list")),
        "security" to (PdfSecurityTool() to arrayOf(PdfSecurityTool.ACTION to PdfSecurityTool.ACTION_DECRYPT)),
        "redactor" to (PdfRedactorTool() to redactOptions),
        "repairer" to (PdfARepairerTool() to emptyArray()),
        "extractor" to (PdfExtractorTool() to arrayOf(PdfExtractorTool.ACTION to "info"))
    )

    private fun single(findings: List<UtilityFinding>): UtilityFinding {
        assertEquals(1, findings.size, findings.toString())
        return findings.single()
    }

    @Test
    fun missingAndWrongPasswordAreFindingsOnPasswordOption() {
        val locked = pdf(password = "secret")
        tools().forEach { (name, entry) ->
            val (tool, options) = entry
            val missing = single(tool.validate(request(locked, *options)))
            assertEquals(PdfPasswordOption.KEY, missing.optionKey, name)
            assertTrue(missing.reason.contains("password", ignoreCase = true), name)
            val wrong = single(tool.validate(request(locked, *options, PdfPasswordOption.KEY to "nope")))
            assertEquals(PdfPasswordOption.KEY, wrong.optionKey, name)
            assertTrue(wrong.reason.contains("Wrong PDF password"), name)
            assertFailsWith<IllegalArgumentException>(name) { tool.run(request(locked, *options, PdfPasswordOption.KEY to "nope")) }
        }
    }

    @Test
    fun corruptPdfIsReportedAndNoOutputFileIsWritten() {
        val corrupt = "this is not a pdf".toByteArray()
        val dir = Files.createTempDirectory("pdf-corrupt")
        try {
            listOf(
                "organizer" to (PdfOrganizerTool() to arrayOf(PdfOrganizerTool.ACTION to "optimize")),
                "forms" to (PdfFormsTool() to arrayOf("action" to "list")),
                "security" to (PdfSecurityTool() to arrayOf(PdfSecurityTool.ACTION to PdfSecurityTool.ACTION_DECRYPT))
            ).forEach { (name, entry) ->
                val target = dir.resolve("$name.pdf")
                val options = entry.second + (PdfOrganizerTool.TARGET to target.toString())
                val finding = single(entry.first.validate(request(corrupt, *options)))
                assertTrue(finding.reason.startsWith("Not a readable PDF"), name)
                assertFailsWith<IllegalArgumentException>(name) { entry.first.run(request(corrupt, *options)) }
                assertFalse(Files.exists(target), name)
            }
            val redactorTarget = dir.resolve("redactor.pdf")
            val redactor = PdfRedactorTool()
            val applyOptions = redactOptions + arrayOf(
                PdfRedactorTool.ACTION to PdfRedactorTool.ACTION_APPLY,
                PdfRedactorTool.CONFIRM to "true",
                PdfRedactorTool.TARGET to redactorTarget.toString()
            )
            assertTrue(single(redactor.validate(request(corrupt, *applyOptions))).reason.startsWith("Not a readable PDF"))
            assertFailsWith<IllegalArgumentException> { redactor.run(request(corrupt, *applyOptions)) }
            assertFalse(Files.exists(redactorTarget))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun sizeAndPageLimitFindingsNameTheLimit() {
        val three = pdf(3)
        val tiny = PdfDocumentLimits(maxBytes = 10)
        val fewPages = PdfDocumentLimits(maxPages = 2)
        val cases = listOf<(PdfDocumentLimits) -> Pair<Utility, Array<Pair<String, String>>>>(
            { PdfFormsTool(it) to arrayOf("action" to "list") },
            { PdfSecurityTool(it) to arrayOf(PdfSecurityTool.ACTION to PdfSecurityTool.ACTION_PERMISSIONS) },
            { PdfRedactorTool(it) to redactOptions },
            { PdfOrganizerTool(it) to arrayOf(PdfOrganizerTool.ACTION to "optimize") }
        )
        cases.forEach { make ->
            val (sizeTool, sizeOptions) = make(tiny)
            assertTrue(single(sizeTool.validate(request(three, *sizeOptions))).reason.contains("limit of 10 bytes"))
            val (pageTool, pageOptions) = make(fewPages)
            assertTrue(single(pageTool.validate(request(three, *pageOptions))).reason.contains("limit of 2 pages"))
        }
    }

    @Test
    fun existingTargetIsRefusedAndLeftUntouched() {
        val target = Files.createTempFile("pdf-existing", ".pdf")
        try {
            Files.writeString(target, "keep")
            val path = target.toString()
            val refusals = listOf(
                PdfFormsTool() to arrayOf("action" to "list", "target" to path),
                PdfSecurityTool() to arrayOf(PdfSecurityTool.ACTION to PdfSecurityTool.ACTION_PERMISSIONS, PdfSecurityTool.TARGET to path),
                PdfRedactorTool() to arrayOf(
                    *redactOptions, PdfRedactorTool.ACTION to PdfRedactorTool.ACTION_APPLY,
                    PdfRedactorTool.CONFIRM to "true", PdfRedactorTool.TARGET to path
                ),
                PdfARepairerTool() to arrayOf(PdfARepairerTool.ACTION to PdfARepairerTool.ACTION_REPAIR, PdfARepairerTool.TARGET to path)
            )
            refusals.forEach { (tool, options) ->
                val finding = single(tool.validate(request(pdf(), *options)))
                assertEquals("target", finding.optionKey)
                assertTrue(finding.reason.contains("already exists"))
                assertFailsWith<IllegalArgumentException> { tool.run(request(pdf(), *options)) }
                assertEquals("keep", Files.readString(target))
            }
        } finally {
            Files.deleteIfExists(target)
        }
    }

    @Test
    fun xfaFormsProduceUnsupportedWarningAndStillProcessAcroFields() {
        val forms = PdfFormsTool()
        val acro = forms.run(
            request(pdf(), "action" to "create", "fields" to "name|text|1|50,700,200,20")
        ).output
        val xfa = PDDocument().use { _ ->
            org.apache.pdfbox.Loader.loadPDF(acro).use { doc ->
                doc.documentCatalog.acroForm.cosObject.setItem(COSName.getPDFName("XFA"), COSArray())
                ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
            }
        }
        val result = forms.run(request(xfa, "action" to "list"))
        assertTrue(result.warnings.contains(PdfFormsTool.XFA_WARNING))
        assertEquals("true", result.details["xfa"])
        assertEquals("1", result.details["fields"])
        assertFalse(forms.run(request(acro, "action" to "list")).warnings.contains(PdfFormsTool.XFA_WARNING))
    }

    @Test
    fun missingOcrEngineIsUnavailableAndBlocksRunWithoutOutput() {
        val tool = PdfOcrTool(provider = { OcrEngineResolution.Missing("not found", TesseractLocator.remediation()) })
        val readiness = assertIs<UtilityReadiness.Unavailable>(tool.readiness())
        assertTrue(readiness.remediation.isNotBlank())
        val finding = single(tool.validate(request(pdf())))
        assertEquals(PdfOcrTool.ENGINE_PATH, finding.optionKey)
        assertTrue(finding.reason.contains("not found"))
        assertFailsWith<IllegalArgumentException> { tool.run(request(pdf())) }
    }
}
