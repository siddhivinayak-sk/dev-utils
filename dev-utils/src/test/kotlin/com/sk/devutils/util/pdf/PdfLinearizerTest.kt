package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PdfLinearizerTest {
    private val missing = QpdfEngineProvider { QpdfResolution.Missing("No qpdf executable was found", QpdfLocator.remediation()) }

    private fun sample(pages: Int, userPassword: String? = null, keyLength: Int = 256): ByteArray =
        PDDocument().use { doc ->
            for (i in 1..pages) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use {
                    it.beginText()
                    it.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                    it.newLineAtOffset(50f, 700f)
                    it.showText("Linear $i")
                    it.endText()
                }
            }
            if (userPassword != null) {
                val policy = StandardProtectionPolicy("owner-secret", userPassword, AccessPermission())
                policy.encryptionKeyLength = keyLength
                doc.protect(policy)
            }
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }

    private fun request(input: ByteArray, vararg options: Pair<String, String>) = UtilityRequest(
        input, null, mapOf(PdfOrganizerTool.ACTION to PdfOrganizerTool.ACTION_LINEARIZE, *options),
        Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED
    )

    private fun javaExecutable(): Path {
        val name = if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) "java.exe" else "java"
        return Paths.get(System.getProperty("java.home"), "bin", name)
    }

    private fun installedQpdf(): QpdfEngine {
        val resolution = QpdfLocator.locate(null)
        assumeTrue(resolution is QpdfResolution.Found, "qpdf is not installed")
        return (resolution as QpdfResolution.Found).engine
    }

    private fun leftoverFolders(): Int =
        Files.newDirectoryStream(Paths.get(System.getProperty("java.io.tmpdir")), "devutils-qpdf-*").use { it.count() }

    @Test
    fun `linearize command is an argument list with the password in a file`() {
        val engine = QpdfEngine("/opt/qpdf", "qpdf version 11.9.0")
        val input = Paths.get("in.pdf")
        val output = Paths.get("out.pdf")
        assertEquals(
            listOf("/opt/qpdf", "--linearize", "in.pdf", "out.pdf"),
            engine.linearizeCommand(input, output, null)
        )
        val withPassword = engine.linearizeCommand(input, output, Paths.get("secret.txt"))
        assertEquals("--password-file=secret.txt", withPassword[1])
        assertTrue(withPassword.none { it.contains("owner") })
        assertEquals(listOf("/opt/qpdf", "--check", "out.pdf"), engine.checkCommand(output, null))
    }

    @Test
    fun `probe rejects missing files, folders and executables that are not qpdf`() {
        val folder = Files.createTempDirectory("qpdf-probe")
        try {
            assertEquals("the file does not exist", assertIs<QpdfLocator.Probe.Bad>(QpdfLocator.probe(folder.resolve("none"))).cause)
            assertEquals("it is not a file", assertIs<QpdfLocator.Probe.Bad>(QpdfLocator.probe(folder)).cause)
            assertEquals("it does not answer as qpdf", assertIs<QpdfLocator.Probe.Bad>(QpdfLocator.probe(javaExecutable())).cause)
        } finally {
            Files.deleteIfExists(folder)
        }
    }

    @Test
    fun `a configured path that is not usable is reported with its path and guidance`() {
        val configured = Paths.get(System.getProperty("java.io.tmpdir"), "no-such-qpdf").toString()
        val resolution = assertIs<QpdfResolution.Missing>(QpdfLocator.locate(configured))
        assertTrue(resolution.reason.contains(configured))
        assertTrue(resolution.remediation.contains("qpdf"))
    }

    @Test
    fun `locating without a path either finds qpdf or explains how to install it`() {
        when (val resolution = QpdfLocator.locate(null)) {
            is QpdfResolution.Found -> assertTrue(resolution.engine.version.startsWith("qpdf version", ignoreCase = true))
            is QpdfResolution.Missing -> assertTrue(resolution.remediation.contains("Install qpdf"))
        }
    }

    @Test
    fun `a missing engine blocks only the linearize action`() {
        val tool = PdfOrganizerTool(qpdf = missing)
        assertIs<UtilityReadiness.Ready>(tool.readiness())
        val findings = tool.validate(request(sample(1)))
        assertEquals(PdfOrganizerTool.QPDF_PATH, findings.single().optionKey)
        assertTrue(findings.single().reason.contains("Install qpdf"))
        val optimize = request(sample(1)).let { it.copy(options = mapOf(PdfOrganizerTool.ACTION to PdfOrganizerTool.ACTION_OPTIMIZE)) }
        assertTrue(tool.validate(optimize).isEmpty())
    }

    @Test
    fun `the linearize action is listed and its path option is shown only for it`() {
        val descriptor = PdfOrganizerTool(qpdf = missing).descriptor
        assertTrue(PdfOrganizerTool.ACTION_LINEARIZE in PdfOrganizerTool.ACTIONS)
        val option = descriptor.options.filterIsInstance<UtilityOption.TextField>().single { it.key == PdfOrganizerTool.QPDF_PATH }
        assertEquals(OptionCondition.Equals(PdfOrganizerTool.ACTION, PdfOrganizerTool.ACTION_LINEARIZE), option.visibleWhen)
    }

    @Test
    fun `an existing output file is refused before qpdf is needed`() {
        val target = Files.createTempFile("linearized", ".pdf")
        try {
            val findings = PdfOrganizerTool(qpdf = missing).validate(request(sample(1), PdfOrganizerTool.TARGET to target.toString()))
            assertTrue(findings.single().reason.contains("already exists"))
        } finally {
            Files.deleteIfExists(target)
        }
    }

    @Test
    fun `a password with a line break is rejected`() {
        val findings = PdfOrganizerTool(qpdf = missing).validate(request(sample(1, "a\nb", 128), PdfPasswordOption.KEY to "a\nb"))
        assertEquals(PdfPasswordOption.KEY, findings.single().optionKey)
    }

    @Test
    fun `a failing engine reports its message and leaves no temporary folder`() {
        val before = leftoverFolders()
        val engine = QpdfEngine(javaExecutable().toString(), "qpdf version test")
        val failure = assertFailsWith<QpdfFailure> {
            PdfLinearizer.linearize(engine, sample(1), "", 30_000L) { false }
        }
        assertTrue(failure.message.orEmpty().startsWith("qpdf could not linearize the PDF"))
        assertEquals(before, leftoverFolders())
    }

    @Test
    fun `linearizing with an installed qpdf keeps pages and text and leaves the source unchanged`() {
        val engine = installedQpdf()
        val source = sample(3)
        val copy = source.copyOf()
        val tool = PdfOrganizerTool(qpdf = { QpdfResolution.Found(engine) })
        val before = leftoverFolders()
        val result = tool.run(request(source))
        assertContentEquals(copy, source)
        assertEquals("true", result.details["linearized"])
        assertEquals(source.size.toString(), result.details["sizeBefore"])
        assertEquals(result.output.size.toString(), result.details["sizeAfter"])
        assertTrue(String(result.output, Charsets.ISO_8859_1).contains("/Linearized"))
        Loader.loadPDF(result.output).use { document ->
            assertEquals(3, document.numberOfPages)
            assertTrue(PDFTextStripper().getText(document).contains("Linear 2"))
        }
        assertEquals(before, leftoverFolders())
    }

    @Test
    fun `linearizing an encrypted PDF with an installed qpdf keeps it encrypted`() {
        val engine = installedQpdf()
        val tool = PdfOrganizerTool(qpdf = { QpdfResolution.Found(engine) })
        val result = tool.run(request(sample(2, "user-secret"), PdfPasswordOption.KEY to "user-secret"))
        assertEquals("true", result.details["linearized"])
        assertNotNull(Loader.loadPDF(result.output, "user-secret").also { it.close() })
        assertFailsWith<org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException> { Loader.loadPDF(result.output, "wrong") }
    }

    @Test
    fun `a damaged input is rejected before qpdf runs`() {
        val findings = PdfOrganizerTool(qpdf = missing).validate(request("not a pdf".toByteArray()))
        assertTrue(findings.single().reason.startsWith("Not a readable PDF"))
    }
}
