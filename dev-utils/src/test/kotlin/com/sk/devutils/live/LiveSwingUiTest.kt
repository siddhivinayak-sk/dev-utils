package com.sk.devutils.live

import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.app.DevUtilsBootstrap
import com.sk.devutils.app.StartupProperties
import com.sk.devutils.app.ReleaseChecker
import com.sk.devutils.i18n.Messages
import com.sk.devutils.mcp.ToolProfile
import com.sk.devutils.persist.SessionService
import com.sk.devutils.ui.http.HttpClientPanel
import com.sk.devutils.ui.notes.NotesPanel
import com.sk.devutils.ui.settings.AboutInfoFactory
import com.sk.devutils.ui.settings.AboutLinks
import com.sk.devutils.ui.settings.FileAllowListPanel
import com.sk.devutils.ui.settings.HostAllowListPanel
import com.sk.devutils.ui.settings.McpToolSelectorPanel
import com.sk.devutils.ui.settings.ThemeEntry
import com.sk.devutils.ui.shell.ShellActionIds
import com.sk.devutils.ui.shell.ShellWindow
import com.sk.devutils.ui.shell.ReleaseUpdateController
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.ui.text.TextSuitePanel
import com.sk.devutils.util.http.capture.InterceptionCa
import com.sk.devutils.util.http.CodeLanguage
import com.sk.devutils.util.http.HttpAuth
import com.sk.devutils.util.http.HttpRequestModel
import com.sk.devutils.util.jose.JoseComboUtility
import com.sk.devutils.util.format.JsonYamlTool
import com.sk.devutils.util.inspect.CertificateDecoderTool
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.text.TextSuiteUtility
import java.awt.AWTException
import java.awt.Component
import java.awt.Container
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.awt.Window
import java.awt.datatransfer.DataFlavor
import java.awt.event.ActionEvent
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.io.StringReader
import java.io.StringWriter
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.security.KeyPairGenerator
import java.security.interfaces.DSAPublicKey
import javax.imageio.ImageIO
import javax.swing.AbstractButton
import javax.swing.CellRendererPane
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JSpinner
import javax.swing.JTabbedPane
import javax.swing.JTable
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities
import javax.swing.border.TitledBorder
import javax.swing.text.JTextComponent
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.bouncycastle.asn1.x9.DomainParameters
import org.bouncycastle.asn1.x509.DSAParameter
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemReader
import org.bouncycastle.util.io.pem.PemWriter

@EnabledIfSystemProperty(named = "devutils.uiTests", matches = "true")
class LiveSwingUiTest {

    private val problems = CopyOnWriteArrayList<String>()
    private val report = CopyOnWriteArrayList<String>()
    private val uncaught = CopyOnWriteArrayList<String>()
    private val stderr = ByteArrayOutputStream()
    private val output: Path = Path.of(System.getProperty("devutils.uiOutput") ?: "build/verification/ui")
    private val exitCodes = CopyOnWriteArrayList<Int>()

    @Test
    fun `real shell is driven end to end`() {
        Files.createDirectories(output)
        val home = Files.createTempDirectory("devutils-ui-home")
        System.setProperty("user.home", home.toString())
        val originalErr = System.err
        System.setErr(PrintStream(Tee(originalErr, stderr), true))
        Thread.setDefaultUncaughtExceptionHandler { thread, failure -> uncaught += "${thread.name}: $failure" }
        val tempBefore = tempEntries()
        val location = StorageDirectory.defaultLocation()
        StartupProperties.apply()
        try {
            val shell = DevUtilsBootstrap(location, exit = { exitCodes += it }).start()
            step("main window shows") { mainWindow(shell) }
            step("each new utility opens and runs its example") { utilities(shell) }
            step("nested JOSE checkbox and inner token") { joseNested(shell) }
            step("JWT numeric date tooltip") { jwtNumericDate(shell) }
            step("text suite panel runs an action") { textSuite(shell) }
            step("QR examples generate and decode") { qrExamples(shell) }
            step("keystore example lists, exports, and migrates a certificate") { keystoreExample(shell) }
            step("certificate decoder inspects CSR and CRL examples") { certificateDocuments(shell) }
            step("certificate decoder exports DSA-derived DH parameters") { dsaDhConversion(shell) }
            step("JVM TLS security audit shows the current defaults") { jvmSecurityAudit(shell) }
            step("XML examples evaluate XPath and generate paths") { xmlXPathExamples(shell) }
            step("XML converter preserves selected comments") { xmlCommentConversion(shell) }
            step("JSON example generates paths") { jsonPathExample(shell) }
            step("measurement examples convert temperatures and lengths") { measurementExamples(shell) }
            step("chmod example converts permissions") { chmodExample(shell) }
            step("Open Graph example generates metadata") { openGraphExample(shell) }
            step("semantic version example compares versions") { semverExample(shell) }
            step("URL example inspects components") { urlComponentsExample(shell) }
            step("Basic Auth example generates a header") { basicAuthExample(shell) }
            step("http client panel tabs") { httpClient(shell) }
            step("capture tab generates and deletes the interception CA") { captureCa(shell, location.directory) }
            step("notes panel creates and saves") { notesCreate(shell) }
            step("mcp settings and selector") { mcpSettings(shell) }
            step("about dialog") { about(shell) }
            step("about device dialog") { aboutDevice(shell) }
            step("update notification dialog") { updateDialog(shell) }
            step("dark theme") { darkTheme(shell) }
            step("exit is clean") { exit(shell) }
            val second = DevUtilsBootstrap(location, exit = { exitCodes += it }).start()
            step("notes survive restart") { notesAfterRestart(second) }
            step("second exit is clean") { exit(second) }
            step("database lock is released") { DevUtilsBootstrap(location).assemble().close() }
        } finally {
            System.setErr(originalErr)
            summarize(home, tempBefore, location.directory)
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    private fun mainWindow(shell: ShellWindow) {
        waitFor("shell visible") { shell.isShowing }
        edt {
            shell.isAlwaysOnTop = true
            shell.toFront()
        }
        settle()
        note("title='${shell.title}' tabs=${shell.tabBar.tabCount} welcome=${shell.tabBar.welcomeVisible} bounds=${shell.bounds}")
        inspect("main-window", shell)
        screen("main-window-screen", shell)
    }

    private fun utilities(shell: ShellWindow) {
        UTILITIES.forEach { id ->
            step("utility $id") {
                val tab = edt { shell.openUtilityById(id) } ?: error("utility $id is not registered")
                val view = edt { shell.tabBar.viewFor(tab) } ?: error("no view for $id")
                settle()
                if (id in DEDICATED) {
                    val found = edt { dedicatedPanel(view, id) }
                    note("$id dedicated panel present=$found")
                    if (!found) problems += "$id: dedicated panel is not shown in the tab"
                } else if (id != "pdf.ocr") {
                    runExample(view, id)
                }
                settle()
                if (id !in DEDICATED) {
                    val collapsed = edt {
                        view.optionForm.components.filter { it.isVisible && (it.width == 0 || it.height == 0) }.map { it.javaClass.simpleName }
                    }
                    if (collapsed.isNotEmpty()) problems += "$id: option controls without a size: $collapsed"
                }
                inspect("util-$id", shell)
                if (id in HELPED) help(shell, view, id)
            }
        }
    }

    private fun dedicatedPanel(view: UtilityTabView, id: String): Boolean =
        when (id) {
            "text-suite" -> view.walk().any { it is TextSuitePanel }
            "http-client" -> view.walk().any { it is HttpClientPanel }
            else -> view.walk().any { it is NotesPanel }
        }

    private fun runExample(view: UtilityTabView, id: String) {
        val loaded = edt { view.loadExample() }
        val started = edt { view.run() }
        val finished = waitFor("run result for $id", RUN_TIMEOUT_MS) { edt { !view.running && view.currentResult != null } }
        val result = edt { view.currentResult }
        val notice = edt { view.noticePanel.notice }
        note(
            "$id example=$loaded started=$started result=${result != null} output=${result?.output?.size} " +
                "kind=${result?.outputKind} warnings=${result?.warnings?.size} verdict=${result?.verdict} notice=${notice?.message}"
        )
        if (!finished || notice != null) problems += "$id: example run did not finish cleanly (notice=${notice?.message})"
    }

    private fun help(shell: ShellWindow, view: UtilityTabView, id: String) {
        edt { view.showHelp() }
        settle()
        note("$id help visible=${edt { view.helpVisible }}")
        inspect("help-$id", shell)
        edt { view.closeHelp() }
        settle()
    }

    private fun textSuite(shell: ShellWindow) {
        val view = openView(shell, "text-suite")
        val panel = edt { view.walk().filterIsInstance<TextSuitePanel>().first() }
        val action = TextSuiteUtility().catalog().find("case.upper") ?: error("case.upper is missing")
        edt {
            panel.setInput("hello live ui")
            panel.selectAction(action)
            panel.runSelected()
        }

        waitFor("text suite output") { edt { panel.outputText.isNotEmpty() } }
        settle()
        assertEquals("HELLO LIVE UI", edt { panel.outputText })
        inspect("text-suite-run", shell)
    }

    private fun qrExamples(shell: ShellWindow) {
        val generator = openView(shell, "qr-generator")
        assertTrue(edt { generator.loadExample("hello") })
        assertTrue(edt { generator.run() })
        assertTrue(waitFor("QR generation", RUN_TIMEOUT_MS) { edt { !generator.running && generator.currentResult != null } })
        assertEquals("image/png", edt { generator.currentResult?.mediaType })
        val reader = openView(shell, "qr-reader")
        assertTrue(edt { reader.loadExample("hello") })
        assertTrue(edt { reader.run() })
        assertTrue(waitFor("QR recognition", RUN_TIMEOUT_MS) { edt { !reader.running && reader.currentResult != null } })
        assertEquals("Hello, world!", edt { reader.currentResult?.output?.toString(Charsets.UTF_8) })
    }

    private fun keystoreExample(shell: ShellWindow) {
        val view = openView(shell, "keystore")
        assertTrue(edt { view.loadExample("sample") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("keystore listing", RUN_TIMEOUT_MS) { edt { !view.running && view.currentResult != null } })
        assertTrue(edt { view.currentResult!!.output.toString(Charsets.UTF_8).contains("\"alias\" : \"sample\"") })
        edt {
            view.optionForm.setValues(view.optionForm.state.values +
                mapOf("action" to "export", "alias" to "sample", "format" to "DER"))
        }
        assertTrue(edt { view.run() })
        assertTrue(waitFor("certificate export", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.mediaType == "application/pkix-cert" }
        })
        edt {
            view.optionForm.setValues(view.optionForm.state.values +
                mapOf("action" to "migrate", "destinationType" to "PKCS12", "destinationPassword" to "example-password"))
        }
        assertTrue(edt { view.run() })
        assertTrue(waitFor("keystore migration", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.mediaType == "application/x-pkcs12" }
        })
        edt {
            view.optionForm.setValues(view.optionForm.state.values +
                mapOf("action" to "rename", "alias" to "sample", "newAlias" to "renamed", "confirmChange" to "true"))
        }
        assertTrue(edt { view.run() })
        assertTrue(waitFor("keystore rename", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("newAlias") == "renamed" }
        })
        edt { view.optionForm.setValues(view.optionForm.state.values + mapOf("action" to "delete", "alias" to "sample", "confirmChange" to "true")) }
        assertTrue(edt { view.run() })
        assertTrue(waitFor("keystore delete", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("entries") == "0" }
        })
    }

    private fun measurementExamples(shell: ShellWindow) {
        val view = openView(shell, "measurement")
        assertTrue(edt { view.loadExample("temperature") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("temperature conversion", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.output?.toString(Charsets.UTF_8) == "212" }
        })
        assertTrue(edt { view.loadExample("length") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("length conversion", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.output?.toString(Charsets.UTF_8) == "1.609344" }
        })
    }

    private fun certificateDocuments(shell: ShellWindow) {
        val view = openView(shell, "certificate-decoder")
        assertTrue(edt { view.loadExample("pem-csr") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("CSR inspection", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("signatureValid") == "true" }
        })
        assertTrue(edt { view.loadExample("pem-crl") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("CRL inspection", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("revokedCount") == "1" }
        })
        assertTrue(edt { view.loadExample("pem-certificate") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("certificate inspection", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("certificateCount") == "1" }
        })
    }

    private fun dsaDhConversion(shell: ShellWindow) {
        val pair = KeyPairGenerator.getInstance("DSA").apply { initialize(1024) }.generateKeyPair()
        val parameters = (pair.public as DSAPublicKey).params
        val writer = StringWriter()
        PemWriter(writer).use { it.writeObject(PemObject("DSA PARAMETERS", DSAParameter(parameters.p, parameters.q, parameters.g).encoded)) }
        val view = openView(shell, "certificate-decoder")
        edt {
            view.setAutoRun(false)
            view.inputEditor.text = writer.toString()
            view.optionForm.setValues(view.optionForm.state.values +
                mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.DSA_PARAMETERS))
            val output = view.optionForm.componentFor(CertificateDecoderTool.DSA_OUTPUT) as JComboBox<*>
            assertTrue(output.isVisible)
            output.selectedItem = CertificateDecoderTool.DSA_DHX_PEM
        }
        assertTrue(edt { view.run() })
        assertTrue(waitFor("X9.42 DH export", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.output?.toString(Charsets.UTF_8)?.contains("BEGIN X9.42 DH PARAMETERS") == true }
        })
        val result = edt { view.currentResult!! }
        val block = PemReader(StringReader(result.output.toString(Charsets.US_ASCII))).use { it.readPemObject() }
        val decoded = DomainParameters.getInstance(block.content)
        assertEquals(parameters.p, decoded.p)
        assertEquals(parameters.g, decoded.g)
        assertEquals(parameters.q, decoded.q)
        assertTrue(result.warnings.any { it.contains("fresh DH key") })
        edt {
            view.inputEditor.text = result.output.toString(Charsets.US_ASCII)
            view.optionForm.setValues(view.optionForm.state.values +
                mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.DHX_PARAMETERS))
        }
        assertTrue(edt { view.run() })
        assertTrue(waitFor("X9.42 DH inspection", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("subgroupBits") == parameters.q.bitLength().toString() }
        })
    }

    private fun xmlCommentConversion(shell: ShellWindow) {
        val view = openView(shell, "json-yaml")
        edt {
            view.setAutoRun(false)
            view.optionForm.setValues(view.optionForm.state.values +
                mapOf(JsonYamlTool.DIRECTION to "XML_TO_JSON", JsonYamlTool.XML_MAPPING to JsonYamlTool.CONVENTIONAL_XML))
            val preserve = view.optionForm.componentFor(JsonYamlTool.PRESERVE_XML_COMMENTS) as JCheckBox
            assertTrue(preserve.isVisible)
            if (!preserve.isSelected) preserve.doClick()
            view.inputEditor.text = "<root>one<!--marker-->two</root>"
        }
        assertTrue(edt { view.run() })
        assertTrue(waitFor("XML comment conversion", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.output?.toString(Charsets.UTF_8)?.contains("\"#comment\"") == true }
        })
        assertTrue(edt { view.currentResult!!.output.toString(Charsets.UTF_8).contains("\"marker\"") })
        edt {
            val preserve = view.optionForm.componentFor(JsonYamlTool.PRESERVE_XML_CDATA) as JCheckBox
            assertTrue(preserve.isVisible)
            if (!preserve.isSelected) preserve.doClick()
            view.inputEditor.text = "<root>one<![CDATA[<raw>&]]>two</root>"
        }
        assertTrue(edt { view.run() })
        assertTrue(waitFor("XML CDATA conversion", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.output?.toString(Charsets.UTF_8)?.contains("\"#cdata\"") == true }
        })
        assertTrue(edt { view.currentResult!!.output.toString(Charsets.UTF_8).contains("<raw>&") })
    }

    private fun jvmSecurityAudit(shell: ShellWindow) {
        val view = openView(shell, "jvm-security-audit")
        assertTrue(edt { view.loadExample("defaults") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("JVM security audit", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("provider")?.isNotEmpty() == true }
        })
    }

    private fun xmlXPathExamples(shell: ShellWindow) {
        val view = openView(shell, "xml-format")
        assertTrue(edt { view.loadExample("xpath-orders") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("XPath selection", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("mode") == "NODES" }
        })
        assertTrue(edt { view.loadExample("element-paths") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("XPath path generation", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("mode") == "PATHS" }
        })
    }

    private fun jsonPathExample(shell: ShellWindow) {
        val view = openView(shell, "json-format")
        assertTrue(edt { view.loadExample("generate-paths") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("JSON path generation", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("mode") == "GENERATE_PATHS" }
        })
    }

    private fun chmodExample(shell: ShellWindow) {
        val view = openView(shell, "chmod")
        assertTrue(edt { view.loadExample("special") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("chmod conversion", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("octal") == "4755" }
        })
    }

    private fun basicAuthExample(shell: ShellWindow) {
        val view = openView(shell, "basic-auth")
        assertTrue(edt { view.loadExample("sample") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("Basic Auth header", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.output?.toString(Charsets.UTF_8) == "Authorization: Basic ZGVtbzpleGFtcGxl" }
        })
    }

    private fun openGraphExample(shell: ShellWindow) {
        val view = openView(shell, "open-graph")
        assertTrue(edt { view.loadExample("page") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("Open Graph metadata", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.output?.toString(Charsets.UTF_8)?.contains("og:title") == true }
        })
    }

    private fun semverExample(shell: ShellWindow) {
        val view = openView(shell, "semver")
        assertTrue(edt { view.loadExample("compare") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("semantic version comparison", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.details?.get("comparison") == "-1" }
        })
    }

    private fun urlComponentsExample(shell: ShellWindow) {
        val view = openView(shell, "url")
        assertTrue(edt { view.loadExample("parse-components") })
        assertTrue(edt { view.run() })
        assertTrue(waitFor("URL components", RUN_TIMEOUT_MS) {
            edt { !view.running && view.currentResult?.output?.toString(Charsets.UTF_8)?.contains("example.com") == true }
        })
    }

    private fun joseNested(shell: ShellWindow) {
        val view = openView(shell, JoseComboUtility.ID)
        assertTrue(edt { view.loadExample("wrap-nested") })
        assertTrue(edt { view.optionForm.state.isVisible(JoseComboUtility.INCLUDE_CONTENT_TYPE) })
        assertEquals("false", edt { view.optionForm.state.values[JoseComboUtility.INCLUDE_CONTENT_TYPE] })
        edt {
            (view.optionForm.componentFor(JoseComboUtility.INCLUDE_CONTENT_TYPE) as JCheckBox).doClick()
        }

        assertTrue(edt { view.run() })
        assertTrue(waitFor("nested JOSE output", RUN_TIMEOUT_MS) { edt { !view.running && view.currentResult != null } })
        val result = edt { view.currentResult } ?: error("No nested JOSE result")
        val jwt = result.details.getValue("jwt")
        assertTrue((result.preview as PreviewModel.KeyValueTable).rows.any { it.second == jwt })
        assertEquals("JWT", com.nimbusds.jose.JWEObject.parse(result.output.toString(Charsets.UTF_8)).header.contentType)
    }

    private fun jwtNumericDate(shell: ShellWindow) {
        val view = openView(shell, "jwt")
        edt {
            val editor = view.inputEditor.textArea
            editor.text = """{"exp":1}"""
            val offset = editor.text.indexOf('1')
            val start = editor.modelToView2D(offset)
            val end = editor.modelToView2D(offset + 1)
            val event = java.awt.event.MouseEvent(editor, java.awt.event.MouseEvent.MOUSE_MOVED, 0, 0,
                ((start.x + end.x) / 2).toInt(), (start.y + start.height / 2).toInt(), 0, false)
            assertEquals("JWT exp (UTC): 1970-01-01T00:00:01Z", editor.getToolTipText(event))
        }
    }

    private fun httpClient(shell: ShellWindow) {
        val view = openView(shell, "http-client")
        val panel = edt { view.walk().filterIsInstance<HttpClientPanel>().first() }
        val tabs = edt { panel.walk().filterIsInstance<JTabbedPane>().first { it.tabCount >= HTTP_TABS } }
        for (index in 0 until edt { tabs.tabCount }) {
            val title = edt { tabs.getTitleAt(index) }
            edt { tabs.selectedIndex = index }
            settle()
            note("http tab $index '$title'")
            inspect("http-tab-$index", shell)
        }
        edt { tabs.selectedIndex = 0 }
        edt { panel.showModel(HttpRequestModel(url = "https://example.test/items", auth = HttpAuth.Bearer("test-secret"))) }
        val export = edt { panel.walk().filterIsInstance<JButton>().first { it.text == Messages.text("http.tools.exportCurl") } }
        SwingUtilities.invokeLater { export.doClick() }
        assertTrue(waitFor("cURL export dialog") {
            windows().any { it is JDialog && it.isShowing && it.title == Messages.text("http.tools.code") }
        })
        val dialog = windows().filterIsInstance<JDialog>().first { it.isShowing && it.title == Messages.text("http.tools.code") }
        try {
            val language = edt {
                dialog.walk().filterIsInstance<JComboBox<*>>().first { it.itemCount > 0 && it.getItemAt(0) is CodeLanguage }
            }
            assertEquals(CodeLanguage.CURL, edt { language.selectedItem })
            val text = edt { dialog.walk().filterIsInstance<JTextArea>().first { it.text.contains("example.test") }.text }
            assertTrue(text.contains("curl"))
            assertTrue(!text.contains("test-secret"))
        } finally {
            edt { dialog.dispose() }
        }
    }

    private fun captureCa(shell: ShellWindow, storage: Path) {
        val view = openView(shell, "http-client")
        val panel = edt { view.walk().filterIsInstance<HttpClientPanel>().first() }
        val tabs = edt { panel.walk().filterIsInstance<JTabbedPane>().first { it.tabCount >= HTTP_TABS } }
        val index = edt { (0 until tabs.tabCount).first { tabs.getTitleAt(it) == Messages.text("http.tab.capture") } }
        edt { tabs.selectedIndex = index }
        settle()
        val generate = captureButton(panel, "http.capture.ca.generate")
        val delete = captureButton(panel, "http.capture.ca.delete")
        val certificate = storage.resolve(CA_DIRECTORY).resolve(InterceptionCa.CERTIFICATE_FILE)
        answeringDialogs(JOptionPane.OK_OPTION, "capture-ca-generate-confirm") { edt { generate.doClick() } }
        settle()
        val kept = caFiles(storage)
        note("capture CA generated certificate=${Files.isRegularFile(certificate)} files=$kept")
        assertTrue(Files.isRegularFile(certificate), "Generate CA did not write the certificate")
        assertEquals(listOf(InterceptionCa.CERTIFICATE_FILE), kept, "the CA directory must hold only the certificate, never the key")
        assertTrue(String(Files.readAllBytes(certificate)).startsWith("-----BEGIN CERTIFICATE-----"))
        inspect("capture-ca-generated", shell)
        answeringDialogs(JOptionPane.OK_OPTION, "capture-ca-delete-confirm") { edt { delete.doClick() } }
        settle()
        note("capture CA deleted certificate=${Files.isRegularFile(certificate)} files=${caFiles(storage)}")
        assertTrue(!Files.isRegularFile(certificate), "Delete CA left the certificate behind")
        assertTrue(caFiles(storage).isEmpty(), "Delete CA left files behind: ${caFiles(storage)}")
        val removal = edt { panel.walk().filterIsInstance<JTextArea>().any { it.text == InterceptionCa.removalInstructions() } }
        assertTrue(removal, "the removal instructions are not shown after Delete CA")
        inspect("capture-ca-deleted", shell)
    }

    private fun captureButton(panel: HttpClientPanel, key: String): JButton =
        edt { panel.walk().filterIsInstance<JButton>().first { it.text == Messages.text(key) } }

    private fun caFiles(storage: Path): List<String> {
        val directory = storage.resolve(CA_DIRECTORY)
        if (!Files.isDirectory(directory)) return emptyList()
        return Files.list(directory).use { stream -> stream.map { it.fileName.toString() }.sorted().toList() }
    }

    private fun notesCreate(shell: ShellWindow) {
        val view = openView(shell, "notes")
        val panel = edt { view.walk().filterIsInstance<NotesPanel>().first() }
        val create = edt { panel.walk().filterIsInstance<JButton>().first { it.text == Messages.text("notes.new") } }
        edt { create.doClick() }
        waitFor("note selected") { edt { panel.selectedNote != null } }
        val title = edt { panel.walk().filterIsInstance<JTextField>().first { it.accessibleContext.accessibleName == Messages.text("notes.title") } }
        val body = edt { panel.walk().filterIsInstance<JTextArea>().first { it.accessibleContext.accessibleName == Messages.text("notes.editor") } }
        edt {
            title.text = NOTE_TITLE
            body.text = NOTE_BODY
        }
        settle()
        val saved = edt { panel.saveNow() }
        note("note saved=$saved listed=${edt { panel.listedNotes.map { it.title } }}")
        assertTrue(saved, "saveNow returned false")
        assertTrue(edt { panel.listedNotes.any { it.title == NOTE_TITLE } }, "note is not listed after save")
        inspect("notes-created", shell)
    }

    private fun mcpSettings(shell: ShellWindow) {
        val dialog = openSettings(shell)
        val selector = edt { dialog.walk().filterIsInstance<McpToolSelectorPanel>().first() }
        edt {
            dialog.setSize(SETTINGS_WIDTH, SETTINGS_HEIGHT)
            dialog.setLocation(dialog.x.coerceAtLeast(0), 0)
        }
        settle()
        inspect("settings-mcp", dialog)
        step("mcp profile combo") { profiles(selector) }
        step("mcp search") { search(selector) }
        step("mcp toggle one tool") { toggleTool(selector) }
        step("mcp allow lists") { allowLists(selector) }
        step("mcp result size") { resultSize(selector) }
        step("mcp private addresses") { privateAddresses(selector) }
        step("mcp help") { mcpHelp(shell, selector) }
        inspect("settings-mcp-after", dialog)
        edt { dialog.dispose() }
        settle()
    }

    private fun openSettings(shell: ShellWindow): JDialog {
        val action = shell.actions[ShellActionIds.MCP_STATUS] ?: error("MCP status action is missing")
        edt { action.actionPerformed(event(shell)) }
        waitFor("settings dialog") { windows().any { it is JDialog && it.isShowing && it.title == Messages.text("settings.title") } }
        return windows().filterIsInstance<JDialog>().first { it.isShowing && it.title == Messages.text("settings.title") }
    }

    private fun profiles(selector: McpToolSelectorPanel) {
        val combo = edt { selector.walk().filterIsInstance<JComboBox<*>>().first { it.itemCount > 0 && it.getItemAt(0) is ToolProfile } }
        val initial = edt { combo.selectedItem }
        val counts = LinkedHashMap<String, String>()
        ToolProfile.entries.filter { it != ToolProfile.CUSTOM }.forEach { profile ->
            val before = edt { selector.enabledCountText }
            val started = System.currentTimeMillis()
            edt { combo.selectedItem = profile }
            waitFor("profile ${profile.id} applied", PROFILE_WAIT_MS) { edt { selector.enabledCountText } != before }
            val elapsed = System.currentTimeMillis() - started
            settle()
            counts[profile.id] = edt { selector.enabledCountText }
            note("profile ${profile.id}: ${counts[profile.id]} selected=${edt { combo.selectedItem }} after ${elapsed} ms")
        }
        assertTrue(counts.getValue("minimal") != counts.getValue("pdf"), "profiles produce the same selection: $counts")
        assertTrue(counts.values.toSet().size >= MIN_DISTINCT_PROFILES, "profiles produce too few distinct selections: $counts")
        edt { combo.selectedItem = initial }
        settle()
    }

    private fun search(selector: McpToolSelectorPanel) {
        val all = edt { selector.visibleToolNames }
        edt { selector.setSearchText("pdf") }
        settle()
        val filtered = edt { selector.visibleToolNames }
        edt { selector.setSearchText("zzzz-no-such-tool") }
        settle()
        val none = edt { selector.visibleToolNames }
        edt { selector.setSearchText("") }
        settle()
        val restored = edt { selector.visibleToolNames }
        note("search all=${all.size} pdf=${filtered.size} none=${none.size} restored=${restored.size}")
        assertTrue(filtered.isNotEmpty() && filtered.size < all.size, "search 'pdf' did not narrow the list")
        assertTrue(none.isEmpty(), "unmatched search still lists tools")
        assertEquals(all.size, restored.size)
    }

    private fun toggleTool(selector: McpToolSelectorPanel) {
        val box = edt { selector.walk().filterIsInstance<JCheckBox>().first { it.toolTipText != null && it.isEnabled } }
        val before = edt { selector.enabledCountText }
        val selected = edt { box.isSelected }
        answeringDialogs(JOptionPane.OK_OPTION, "mcp-confirm-enable") { edt { box.doClick() } }
        settle()
        val after = edt { selector.enabledCountText }
        val profile = edt { selector.walk().filterIsInstance<JComboBox<*>>().first { it.itemCount > 0 && it.getItemAt(0) is ToolProfile }.selectedItem }
        note("toggle '${box.text}' $selected->${edt { box.isSelected }} counts: $before => $after profile=$profile")
        assertTrue(before != after, "enabled count did not change after toggling a tool")
        assertEquals(ToolProfile.CUSTOM, profile, "profile must show Custom after a manual change")
        answeringDialogs(JOptionPane.OK_OPTION, null) { edt { box.doClick() } }
        settle()
        assertEquals(before, edt { selector.enabledCountText })
    }

    private fun allowLists(selector: McpToolSelectorPanel) {
        val hosts = edt { selector.walk().filterIsInstance<HostAllowListPanel>().first() }
        val files = edt { selector.walk().filterIsInstance<FileAllowListPanel>().first() }
        val directory = Files.createTempDirectory("devutils-ui-allow").toString()
        assertTrue(edt { hosts.addEntry("example.com") }, "host was rejected")
        assertTrue(edt { files.addEntry(directory) }, "directory was rejected")
        settle()
        note("allow lists hosts=${edt { hosts.entries }} files=${edt { files.entries }}")
        assertTrue(edt { hosts.entries.contains("example.com") })
        assertTrue(!edt { hosts.addEntry("not a host!!") }, "invalid host was accepted")
        edt {
            hosts.removeEntries(listOf("example.com"))
            files.removeEntries(files.entries)
        }
        settle()
        assertTrue(edt { hosts.entries.isEmpty() && files.entries.isEmpty() })
        Files.delete(Path.of(directory))
    }

    private fun resultSize(selector: McpToolSelectorPanel) {
        val spinner = edt {
            selector.walk().filterIsInstance<JSpinner>().first { it.accessibleContext.accessibleName == Messages.text("settings.mcp.resultSize") }
        }
        val initial = edt { spinner.value as Int }
        edt { spinner.value = initial + 1 }
        settle()
        note("result size $initial -> ${edt { spinner.value }}")
        assertEquals(initial + 1, edt { spinner.value })
        edt { spinner.value = initial }
        settle()
    }

    private fun privateAddresses(selector: McpToolSelectorPanel) {
        val box = edt { selector.walk().filterIsInstance<JCheckBox>().first { it.text == Messages.text("settings.mcp.private") } }
        val initial = edt { box.isSelected }
        answeringDialogs(JOptionPane.CANCEL_OPTION, "mcp-private-confirm") { edt { box.doClick() } }
        settle()
        assertEquals(initial, edt { box.isSelected }, "cancelling the confirmation must leave the box unchanged")
        answeringDialogs(JOptionPane.OK_OPTION, null) { edt { box.doClick() } }
        settle()
        note("private addresses confirmed -> ${edt { box.isSelected }}")
        assertEquals(!initial, edt { box.isSelected })
        inspect("settings-mcp-private", edt { SwingUtilities.getWindowAncestor(selector) })
        answeringDialogs(JOptionPane.OK_OPTION, null) { edt { box.doClick() } }
        settle()
        assertEquals(initial, edt { box.isSelected })
    }

    private fun mcpHelp(shell: ShellWindow, selector: McpToolSelectorPanel) {
        val button = edt { selector.walk().filterIsInstance<JButton>().first { it.text == Messages.text("settings.mcp.help") } }
        edt { button.doClick() }
        waitFor("help dialog") { windows().any { it is JDialog && it.isShowing && it.title == Messages.text("help.dialog.title") } }
        val help = windows().filterIsInstance<JDialog>().first { it.isShowing && it.title == Messages.text("help.dialog.title") }
        settle()
        inspect("help-mcp-selector", help)
        edt { help.dispose() }
        settle()
    }

    private fun about(shell: ShellWindow) {
        val action = shell.actions[ShellActionIds.ABOUT] ?: error("About action is missing")
        SwingUtilities.invokeLater { action.actionPerformed(event(shell)) }
        waitFor("about dialog") { windows().any { it is JDialog && it.isShowing && it.title == Messages.text("about.title") } }
        val dialog = windows().filterIsInstance<JDialog>().first { it.isShowing && it.title == Messages.text("about.title") }
        settle()
        inspect("about", dialog)
        screen("about-screen", dialog)
        val info = AboutInfoFactory.create()
        val labels = edt { dialog.walk().filterIsInstance<JLabel>().mapNotNull { it.text } }
        listOf("about.createdBy", "about.repository", "about.issues").forEach { key ->
            assertTrue(Messages.text(key) in labels, "About dialog has no '${Messages.text(key)}' row")
        }
        note("about author=${info.author} repository=${info.repositoryUrl} issues=${info.issuesUrl}")
        val buttons = edt { dialog.walk().filterIsInstance<JButton>().toList() }
        listOfNotNull(info.repositoryUrl, info.issuesUrl).forEach { url ->
            val link = buttons.firstOrNull { it.text == url } ?: error("no link button for $url")
            assertTrue(link.actionListeners.isNotEmpty(), "link button for $url has no action")
            val opened = ArrayList<URI>()
            val copied = ArrayList<String>()
            assertTrue(AboutLinks.openOrCopy(url, { opened += it }, { copied += it }))
            assertEquals(listOf(URI(url)), opened)
            assertTrue(copied.isEmpty())
            val failing = ArrayList<String>()
            assertTrue(AboutLinks.openOrCopy(url, { throw UnsupportedOperationException("no browser") }, { failing += it }))
            assertEquals(listOf(url), failing)
        }
        val copyButtons = buttons.filter { it.text == Messages.text("about.link.copy") }
        assertEquals(listOfNotNull(info.repositoryUrl, info.issuesUrl).size, copyButtons.size)
        copyButtons.forEachIndexed { index, button ->
            edt { button.doClick() }
            val expected = listOfNotNull(info.repositoryUrl, info.issuesUrl)[index]
            val clip = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String }.getOrNull()
            note("copy button $index clipboard=$clip")
            assertEquals(expected, clip)
        }
        val close = buttons.first { it.text == Messages.text("about.close") }
        edt { close.doClick() }
        settle()
    }

    private fun aboutDevice(shell: ShellWindow) {
        val action = shell.actions[ShellActionIds.ABOUT_DEVICE] ?: error("About device action is missing")
        SwingUtilities.invokeLater { action.actionPerformed(event(shell)) }
        assertTrue(waitFor("about device dialog") {
            windows().any { it is JDialog && it.isShowing && it.title == Messages.text("device.title") }
        })
        val dialog = windows().filterIsInstance<JDialog>().first { it.isShowing && it.title == Messages.text("device.title") }
        try {
            val labels = edt {
                val table = dialog.walk().filterIsInstance<JTable>().first()
                (0 until table.rowCount).map { table.getValueAt(it, 0).toString() }
            }
            assertTrue(Messages.text("device.row.os") in labels)
            assertTrue(Messages.text("device.row.processors") in labels)
        } finally {
            edt { dialog.dispose() }
        }
    }

    private fun updateDialog(shell: ShellWindow) {
        val controller = ReleaseUpdateController(
            shell, SessionService(null), ReleaseChecker("1.0.0") { """{"tag_name":"dev-utils-v1.1.0"}""" }
        )
        edt { controller.check(manual = true) }
        assertTrue(waitFor("update dialog") {
            windows().any { it is JDialog && it.isShowing && it.title == Messages.text("update.title") }
        })
        val dialog = windows().filterIsInstance<JDialog>().first { it.isShowing && it.title == Messages.text("update.title") }
        try {
            assertTrue(edt { dialog.walk().filterIsInstance<JCheckBox>().any { it.text == Messages.text("update.suppress") } })
            assertTrue(edt { dialog.walk().filterIsInstance<JLabel>().any { it.text?.contains("1.1.0") == true } })
        } finally {
            edt { dialog.dispose() }
        }
    }

    private fun darkTheme(shell: ShellWindow) {
        val dialog = openSettings(shell)
        val combo = edt {
            dialog.walk().filterIsInstance<JComboBox<*>>().first { it.itemCount > 0 && it.getItemAt(0) is ThemeEntry }
        }
        val dark = edt { (0 until combo.itemCount).map { combo.getItemAt(it) as ThemeEntry }.first { it.displayName.equals("Dark", ignoreCase = true) } }
        edt { combo.selectedItem = dark }
        settle()
        Thread.sleep(THEME_SETTLE_MS)
        inspect("dark-settings", dialog)
        edt { dialog.dispose() }
        settle()
        listOf("notes", "text-suite", "http-client", "jose-combo").forEach { id ->
            openView(shell, id)
            settle()
            inspect("dark-$id", shell)
        }
        val about = shell.actions[ShellActionIds.ABOUT] ?: error("About action is missing")
        SwingUtilities.invokeLater { about.actionPerformed(event(shell)) }
        waitFor("about dialog") { windows().any { it is JDialog && it.isShowing && it.title == Messages.text("about.title") } }
        val aboutDialog = windows().filterIsInstance<JDialog>().first { it.isShowing && it.title == Messages.text("about.title") }
        settle()
        inspect("dark-about", aboutDialog)
        edt { aboutDialog.dispose() }
        settle()
    }

    private fun exit(shell: ShellWindow) {
        edt { shell.requestExit() }
        waitFor("shell disposed") { !shell.isDisplayable }
        note("exit codes=$exitCodes displayable=${shell.isDisplayable}")
        assertTrue(exitCodes.isNotEmpty(), "exit callback was not invoked")
    }

    private fun notesAfterRestart(shell: ShellWindow) {
        waitFor("shell visible after restart") { shell.isShowing }
        settle()
        val view = openView(shell, "notes")
        val panel = edt { view.walk().filterIsInstance<NotesPanel>().first() }
        val titles = edt { panel.listedNotes.map { it.title } }
        note("after restart restoredTabs=${shell.tabBar.tabCount} notes=$titles")
        assertTrue(NOTE_TITLE in titles, "note '$NOTE_TITLE' is missing after restart: $titles")
        val row = edt { panel.listedNotes.first { it.title == NOTE_TITLE } }
        val list = edt { panel.walk().filterIsInstance<javax.swing.JList<*>>().first() }
        edt { list.setSelectedValue(row, true) }
        waitFor("note loaded") { edt { panel.selectedNote?.body == NOTE_BODY } }
        assertEquals(NOTE_BODY, edt { panel.selectedNote?.body })
        inspect("notes-after-restart", shell)
    }

    private fun openView(shell: ShellWindow, id: String): UtilityTabView {
        val tab = edt { shell.openUtilityById(id) } ?: error("utility $id is not registered")
        settle()
        return edt { shell.tabBar.viewFor(tab) } ?: error("no view for $id")
    }

    private fun inspect(name: String, window: Window) {
        settle()
        val image = capture(window)
        ImageIO.write(image, "png", output.resolve("$name.png").toFile())
        val keys = edt { window.walk().flatMap { texts(it) }.filter { RAW_KEY.matches(it.trim()) }.distinct().toList() }
        val clipped = edt { clippedText(window) }
        if (keys.isNotEmpty()) problems += "$name: untranslated keys on screen: $keys"
        note("shot $name ${image.width}x${image.height} rawKeys=$keys clipped=${clipped.size}${clipped.take(CLIP_REPORT).map { "\n      clip: $it" }.joinToString("")}")
    }

    private fun capture(window: Window): BufferedImage {
        edt { window.toFront() }
        Thread.sleep(FRONT_DELAY_MS)
        return try {
            val bounds = edt { Rectangle(window.locationOnScreen, window.size) }
            val robot = Robot()
            robot.mouseMove(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2)
            var image = robot.createScreenCapture(bounds)
            var attempts = 1
            while (mostlyBlack(image) && attempts < CAPTURE_ATTEMPTS) {
                Thread.sleep(CAPTURE_RETRY_MS)
                image = Robot().createScreenCapture(bounds)
                attempts++
            }
            if (mostlyBlack(image)) paint(window) else image
        } catch (failure: AWTException) {
            paint(window)
        }
    }

    private fun mostlyBlack(image: BufferedImage): Boolean {
        var black = 0
        var total = 0
        for (y in 0 until image.height step SAMPLE_STEP) {
            for (x in 0 until image.width step SAMPLE_STEP) {
                total++
                if (image.getRGB(x, y) and RGB_MASK == 0) black++
            }
        }
        return total > 0 && black * BLACK_DENOMINATOR > total * BLACK_NUMERATOR
    }

    private fun paint(window: Window): BufferedImage =
        edt {
            val root = (window as RootPaneContainer).rootPane
            val image = BufferedImage(root.width.coerceAtLeast(1), root.height.coerceAtLeast(1), BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics()
            root.paint(graphics)
            graphics.dispose()
            image
        }

    private fun screen(name: String, window: Window) {
        try {
            val bounds = edt { Rectangle(window.locationOnScreen, window.size) }
            val image = Robot().createScreenCapture(bounds)
            ImageIO.write(image, "png", output.resolve("$name.png").toFile())
            note("screen capture $name ${image.width}x${image.height} at ${bounds.x},${bounds.y}")
        } catch (failure: AWTException) {
            note("screen capture $name failed: $failure")
        }
    }

    private fun texts(component: Component): List<String> {
        val own = when (component) {
            is JLabel -> component.text
            is AbstractButton -> component.text
            else -> null
        }
        val tabs = (component as? JTabbedPane)?.let { pane -> (0 until pane.tabCount).map { pane.getTitleAt(it) } }.orEmpty()
        val border = ((component as? javax.swing.JComponent)?.border as? TitledBorder)?.title
        val tip = (component as? javax.swing.JComponent)?.toolTipText
        return listOfNotNull(own, border, tip) + tabs
    }

    private fun clippedText(root: Component): List<String> =
        root.walk().filter { it.isShowing && it.width > 0 }.mapNotNull { component ->
            val text = when (component) {
                is JLabel -> component.text
                is AbstractButton -> component.text
                else -> null
            }
            if (text.isNullOrBlank() || text.startsWith("<html>")) return@mapNotNull null
            val needed = component.preferredSize.width
            if (needed > component.width + 1) "'${text.take(TEXT_PREVIEW)}' needs ${needed}px, has ${component.width}px" else null
        }.toList()

    private fun Component.walk(): Sequence<Component> = sequence {
        yield(this@walk)
        if (this@walk is Container && this@walk !is CellRendererPane) for (child in components) yieldAll(child.walk())
    }

    private fun windows(): List<Window> = Window.getWindows().toList()

    private fun event(source: Any): ActionEvent = ActionEvent(source, ActionEvent.ACTION_PERFORMED, "")

    private fun answeringDialogs(choice: Int, shotName: String?, block: () -> Unit) {
        val stop = AtomicBoolean(false)
        val answered = AtomicBoolean(false)
        val worker = thread(isDaemon = true, name = "ui-test-dialog-answerer") {
            while (!stop.get()) {
                val dialog = windows().filterIsInstance<JDialog>().firstOrNull { candidate ->
                    candidate.isShowing && candidate.isModal && candidate.walk().any { it is JOptionPane }
                }
                if (dialog == null) {
                    Thread.sleep(POLL_MS)
                    continue
                }
                val pane = dialog.walk().filterIsInstance<JOptionPane>().first()
                if (shotName != null && !answered.get()) {
                    ImageIO.write(capture(dialog), "png", output.resolve("$shotName.png").toFile())
                    note("dialog '${dialog.title}' message=${pane.message.toString().take(DIALOG_PREVIEW).replace('\n', ' ')}")
                }
                answered.set(true)
                SwingUtilities.invokeLater { pane.value = choice }
                Thread.sleep(DIALOG_GRACE_MS)
            }
        }
        try {
            block()
        } finally {
            stop.set(true)
            worker.join(JOIN_MS)
        }
    }

    private fun step(name: String, block: () -> Unit) {
        try {
            block()
            note("PASS $name")
        } catch (failure: Throwable) {
            problems += "$name: $failure"
            note("FAIL $name: $failure")
            failure.printStackTrace()
        }
    }

    private fun note(line: String) {
        report += line
        println("[ui] $line")
    }

    private fun <T> edt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        val result = AtomicReference<Result<T>>()
        SwingUtilities.invokeAndWait { result.set(runCatching(block)) }
        return result.get().getOrThrow()
    }

    private fun settle() {
        repeat(SETTLE_ROUNDS) { edt { } }
        Thread.sleep(SETTLE_MS)
        edt { }
    }

    private fun waitFor(what: String, timeoutMs: Long = WAIT_MS, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        note("timeout waiting for $what")
        return false
    }

    private fun tempEntries(): Set<String> =
        Files.list(Path.of(System.getProperty("java.io.tmpdir"))).use { stream -> stream.map { it.fileName.toString() }.toList().toSet() }

    private fun summarize(home: Path, tempBefore: Set<String>, storage: Path) {
        val errText = stderr.toString(Charsets.UTF_8)
        val present = Files.isDirectory(storage)
        val logLines = if (!present) emptyList() else Files.walk(storage).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".log") }.toList()
        }.flatMap { Files.readAllLines(it) }
        val suspicious = logLines.filter { line -> LOG_PATTERN.containsMatchIn(line) }
        val leftovers = tempEntries() - tempBefore
        val threads = Thread.getAllStackTraces().keys.filter { it.isAlive && !it.isDaemon }.map { it.name }
        val storageFiles = if (!present) emptyList() else Files.walk(storage).use { stream ->
            stream.map { storage.relativize(it).toString() }.toList()
        }
        note("uncaught exceptions=${uncaught.size} $uncaught")
        note("stderr bytes=${errText.length}${if (errText.isNotBlank()) "\n" + errText.take(STDERR_PREVIEW) else ""}")
        note("log lines=${logLines.size} warn/error lines=${suspicious.size}${suspicious.take(LOG_PREVIEW).joinToString("") { "\n      log: $it" }}")
        note("new temp entries=${leftovers.sorted()}")
        note("non-daemon threads alive=${threads.sorted()}")
        note("storage files after exit=$storageFiles")
        if (uncaught.isNotEmpty()) problems += "uncaught exceptions: $uncaught"
        if (errText.isNotBlank()) problems += "stderr output: ${errText.take(STDERR_PREVIEW)}"
        Files.write(output.resolve("harness-report.txt"), report + problems.map { "PROBLEM $it" })
        runCatching { home.toFile().deleteRecursively() }
    }

    private class Tee(private val first: OutputStream, private val second: OutputStream) : OutputStream() {
        override fun write(byte: Int) {
            first.write(byte)
            second.write(byte)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            first.write(bytes, offset, length)
            second.write(bytes, offset, length)
        }

        override fun flush() {
            first.flush()
            second.flush()
        }
    }

    private companion object {
        val UTILITIES = listOf(
            "jose-combo", "jwks-convert", "text-suite",
            "pdf.creator", "pdf.extractor", "pdf.organizer", "pdf.forms", "pdf.security",
            "pdf.pdfa-validator", "pdf.redactor", "pdf.ocr", "pdf.pdfa-repairer",
            "http-client", "ip-calculator", "notes"
        )
        val DEDICATED = setOf("text-suite", "http-client", "notes")
        val HELPED = setOf("jose-combo", "text-suite", "http-client", "ip-calculator", "notes", "pdf.creator")
        val RAW_KEY = Regex("^[a-z][A-Za-z0-9]*(\\.[A-Za-z][A-Za-z0-9_-]*)+$")
        val LOG_PATTERN = Regex("WARN|ERROR|Exception", RegexOption.IGNORE_CASE)
        const val CA_DIRECTORY = "interception-ca"
        const val NOTE_TITLE = "Live UI note"
        const val NOTE_BODY = "persisted body line one\nline two"
        const val HTTP_TABS = 7
        const val SETTINGS_WIDTH = 900
        const val SETTINGS_HEIGHT = 1000
        const val PROFILE_WAIT_MS = 30_000L
        const val MIN_DISTINCT_PROFILES = 3
        const val RUN_TIMEOUT_MS = 90_000L
        const val WAIT_MS = 20_000L
        const val POLL_MS = 50L
        const val FRONT_DELAY_MS = 300L
        const val CAPTURE_ATTEMPTS = 4
        const val CAPTURE_RETRY_MS = 500L
        const val SAMPLE_STEP = 8
        const val RGB_MASK = 0xFFFFFF
        const val BLACK_NUMERATOR = 1
        const val BLACK_DENOMINATOR = 4
        const val SETTLE_ROUNDS = 3
        const val SETTLE_MS = 250L
        const val THEME_SETTLE_MS = 1_500L
        const val DIALOG_GRACE_MS = 300L
        const val JOIN_MS = 2_000L
        const val CLIP_REPORT = 8
        const val TEXT_PREVIEW = 40
        const val DIALOG_PREVIEW = 200
        const val STDERR_PREVIEW = 2_000
        const val LOG_PREVIEW = 20
    }
}
