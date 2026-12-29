package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.FilesystemMutationLedger
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.ui.editor.PlaceholderTextArea
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.inspect.MediaTypeTool
import com.sk.devutils.util.inspect.CertificateDecoderTool
import com.sk.devutils.util.inspect.DuplicateFileTool
import com.sk.devutils.util.inspect.KeystoreTool
import com.sk.devutils.util.format.XmlFormatterTool
import com.sk.devutils.util.format.JsonYamlTool
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.format.ResxTranslationTool
import com.sk.devutils.util.examples.ExampleSamples
import com.sk.devutils.util.time.ChronometerUtility
import com.sk.devutils.ui.time.ChronometerPanel
import com.sk.devutils.ui.convert.ColorPanel
import com.sk.devutils.util.convert.ColorTool
import com.sk.devutils.util.convert.FileSplitterTool
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.Verdict
import java.awt.Component
import java.awt.Container
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import javax.swing.JTextArea
import javax.swing.JCheckBox
import javax.swing.JList
import javax.swing.SwingUtilities
import kotlin.io.path.readBytes
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UtilityTabViewTest {
    @Test
    fun keystoreUriInspectionCanRunWithoutBinaryInput() {
        val tab = UtilityTab(
            1, KeystoreTool(), "Keystore", "",
            mapOf("action" to "inspectUri", "uri" to "ftp://example.com/store.p12"),
            "UTF-8", LineEnding.LF
        )
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt { view.close() }
        }
    }

    @Test
    fun hashDirectoryRecoveryRunsInTheEditorWithoutPrimaryInput() {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val ledger = FilesystemMutationLedger(connection)
            val utility = CertificateDecoderTool(Clock.systemUTC(), { null }, { ledger })
            val tab = UtilityTab(
                1,
                utility,
                "Certificate",
                "",
                mapOf(
                    CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.HASH_REHASH_RECOVER,
                    CertificateDecoderTool.REHASH_OPERATION_ID to ""
                ),
                "UTF-8",
                LineEnding.LF
            )
            UtilityExecutor(workerCount = 1).use { executor ->
                lateinit var view: UtilityTabView
                onEdt {
                    view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                    assertFalse(view.autoRun)
                    assertTrue(view.run())
                }
                awaitIdle { tab.output != null && !view.running }
                onEdt {
                    assertEquals("0", view.currentResult?.details?.get("operationCount"))
                    assertTrue(view.outputEditor.text.contains("\"operations\""))
                    view.close()
                }
            }
        }
    }

    @Test
    fun resxTranslationRunsFromTheExample() {
        val tab = UtilityTab(1, ResxTranslationTool(), "RESX", "", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertFalse(view.autoRunAction.isEnabled)
                assertTrue(view.loadExample("apply"))
                assertTrue(view.run())
            }
            awaitIdle { tab.output != null && !view.running }
            onEdt {
                assertTrue(view.outputEditor.text.contains("Bonjour, {0}"))
                assertEquals("1", view.currentResult?.details?.get("changed"))
                view.close()
            }
        }
    }

    @Test
    fun generatedJsonSchemaRunsFromTheExample() {
        val tab = UtilityTab(1, JsonFormatterTool(), "JSON", "", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertTrue(view.loadExample("generate-schema"))
                assertTrue(view.run())
            }
            awaitIdle { tab.output != null && !view.running }
            onEdt {
                assertEquals("GENERATE_SCHEMA", view.currentResult?.details?.get("mode"))
                assertTrue(view.outputEditor.text.contains("2020-12"))
                view.close()
            }
        }
    }

    @Test
    fun duplicateFileDetectorRunsFromEnteredDirectory(@TempDir root: Path) {
        Files.writeString(root.resolve("one"), "same")
        Files.writeString(root.resolve("two"), "same")
        val tab = UtilityTab(1, DuplicateFileTool(), "Duplicates", root.toString(), emptyMap(), "UTF-8", LineEnding.LF)
        tab.autoRun = true
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertFalse(view.autoRunAction.isEnabled)
                assertFalse(view.autoRun)
                view.setAutoRun(true)
                assertFalse(view.autoRun)
                assertTrue(view.run())
            }
            awaitIdle { tab.output != null && !view.running }
            onEdt {
                assertEquals("1", view.currentResult?.details?.get("groups"))
                assertTrue(view.outputEditor.text.contains("duplicateGroups"))
                view.close()
            }
        }
    }

    @Test
    fun typedXmlConversionRunsFromTheExample() {
        val tab = UtilityTab(1, JsonYamlTool(), "Converter", "", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertTrue(view.loadExample("json-to-xml"))
                assertTrue(view.run())
            }
            awaitIdle { tab.output != null && !view.running }
            onEdt {
                assertTrue(view.outputEditor.text.contains("http://www.w3.org/2005/xpath-functions"))
                assertEquals("JSON_TO_XML", view.currentResult?.details?.get("direction"))
                view.close()
            }
        }
    }

    @Test
    fun remoteCertificateInspectionDoesNotAutoConnect() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 800
            val tab = UtilityTab(
                1, CertificateDecoderTool(), "Certificate", "127.0.0.1:${server.localPort}",
                mapOf("documentType" to "server"), "UTF-8", LineEnding.LF
            )
            UtilityExecutor(workerCount = 1).use { executor ->
                lateinit var view: UtilityTabView
                onEdt {
                    view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10, autoRunDelayMillis = 20))
                    view.setAutoRun(true)
                }
                try {
                    assertFailsWith<SocketTimeoutException> { server.accept().close() }
                    onEdt {
                        assertFalse(view.running)
                        assertNull(view.currentResult)
                    }
                } finally {
                    onEdt { view.close() }
                }
            }
        }
    }

    @Test
    fun xmlSchemaInferenceRunsThroughTheTab() {
        val tab = UtilityTab(
            1, XmlFormatterTool(), "XML", "", emptyMap(), "UTF-8", LineEnding.LF
        )
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertTrue(view.loadExample("generate-xsd"))
                assertTrue(view.run())
            }
            awaitIdle { tab.output != null && !view.running }
            onEdt {
                assertEquals("XSD", view.currentResult?.details?.get("mode"))
                assertTrue(view.outputEditor.text.contains("xs:schema"))
                view.close()
            }
        }
    }

    @Test
    fun multiNamespaceSchemaInferenceShowsBinaryBundleInTheTab() {
        val xml = """<root xmlns:a="urn:a"><a:item>text</a:item></root>"""
        val tab = UtilityTab(1, XmlFormatterTool(), "XML", xml, mapOf("mode" to "XSD"), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertTrue(view.run())
            }
            awaitIdle { tab.output != null && !view.running }
            onEdt {
                assertEquals("zip", view.currentResult?.fileExtension)
                assertEquals("2", view.currentResult?.details?.get("schemas"))
                assertEquals(com.sk.devutils.util.spi.OutputKind.BINARY, view.currentResult?.outputKind)
                view.close()
            }
        }
    }

    @Test
    fun certificateExpirationWindowRunsThroughTheTab() {
        val clock = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)
        val tab = UtilityTab(
            1, CertificateDecoderTool(clock), "Certificate", ExampleSamples.CERTIFICATE,
            mapOf("checkExpiry" to "true", "expiryDays" to "30"), "UTF-8", LineEnding.LF
        )
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertTrue(view.run())
            }
            awaitIdle { tab.output != null && !view.running }
            onEdt {
                assertEquals("2030-01-31T00:00:00Z", view.currentResult?.details?.get("expiry.cutoff"))
                assertTrue(view.outputEditor.text.contains("Expiration-window check"))
                view.close()
            }
        }
    }

    @Test
    fun certificateDerExportRunsThroughTheTab() {
        val tab = UtilityTab(
            1, CertificateDecoderTool(), "Certificate", ExampleSamples.CERTIFICATE,
            mapOf("output" to "der"), "UTF-8", LineEnding.LF
        )
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertTrue(view.run())
            }
            awaitIdle { tab.output != null && !view.running }
            onEdt {
                assertEquals(OutputKind.BINARY, view.currentResult?.outputKind)
                assertEquals("application/pkix-cert", view.currentResult?.mediaType)
                view.close()
            }
        }
    }

    @Test
    fun certificateTrustVerificationRunsThroughTheTab() {
        val clock = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)
        val tab = UtilityTab(
            1, CertificateDecoderTool(clock), "Certificate", ExampleSamples.CERTIFICATE,
            mapOf("verifyTrust" to "true", "trustAnchors" to ExampleSamples.CERTIFICATE), "UTF-8", LineEnding.LF
        )
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertTrue(view.run())
            }
            awaitIdle { tab.output != null && !view.running }
            onEdt {
                assertEquals(true, view.currentResult?.verdict?.valid)
                assertTrue(view.outputEditor.text.contains("explicitly trusted"))
                view.close()
            }
        }
    }

    @Test
    fun fileSplitterLoadsBinaryExampleAndShowsArchiveOutput() {
        val tab = UtilityTab(1, FileSplitterTool(), "File splitter", "", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertTrue(view.loadExample("sample"))
                assertTrue(view.run())
            }
            awaitIdle { tab.output != null && !view.running }
            onEdt {
                assertEquals(OutputKind.BINARY, view.currentResult?.outputKind)
                assertEquals("application/zip", view.currentResult?.mediaType)
                assertEquals("4", view.currentResult?.details?.get("parts"))
                view.close()
            }
        }
    }

    @Test
    fun dedicatedColorPickerLoadsItsExample() {
        val tab = UtilityTab(1, ColorTool(), "Color", "", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val panel = ColorPanel()
                val view = UtilityTabView(tab, executor, panels = UtilityPanelFactory { panel })
                assertTrue(view.loadExample("color"))
                assertEquals("#33669980", panel.input.text)
                view.close()
            }
        }
    }

    @Test
    fun dedicatedChronometerLoadsItsExample() {
        val tab = UtilityTab(1, ChronometerUtility(), "Chronometer", "", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val panel = ChronometerPanel()
                val view = UtilityTabView(tab, executor, panels = UtilityPanelFactory { panel })
                assertTrue(view.loadExample("duration"))
                assertEquals("00:02:03.456", panel.display.text)
                view.close()
            }
        }
    }

    @Test
    fun mediaTypeDetectsLoadedFileContentAutomatically() {
        val tab = UtilityTab(1, MediaTypeTool(), "Media type", "", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10, autoRunDelayMillis = 250))
                view.loadBinary(BinaryInput("misleading.txt", "%PDF-1.7\n".toByteArray()))
            }
            awaitIdle { tab.output != null && !view.running }
            onEdt {
                assertEquals("Detected media type: application/pdf", view.outputEditor.text)
                view.close()
            }
        }
    }

    private class ConfirmedUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "confirmed",
            displayName = "Confirmed",
            category = UtilityCategory.ENCODING,
            summary = "confirmation",
            inputKind = InputKind.TEXT,
            options = listOf(UtilityOption.Toggle("confirm", "Confirm", false, oneShot = true)),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> =
            if (request.options["confirm"] == "true") emptyList()
            else listOf(UtilityFinding("confirm", "Confirm first", emptyList(), null))

        override fun run(request: UtilityRequest): UtilityResult {
            check(request.options["confirm"] == "true")
            return UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        }

        override fun supportsStreaming(): Boolean = false
    }

    @Test
    fun oneShotConfirmationIsClearedAfterRunAndInHistory() {
        val tab = UtilityTab(1, ConfirmedUtility(), "Confirm", "input", mapOf("confirm" to "true"), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                val checkbox = view.optionForm.componentFor("confirm") as JCheckBox
                assertFalse(checkbox.isSelected)
                checkbox.doClick()
                assertTrue(view.run())
                assertFalse(checkbox.isSelected)
                assertEquals("false", tab.options["confirm"])
            }
            awaitIdle { !view.running }
            awaitIdle { !view.runAction.isEnabled }
            onEdt {
                assertEquals(1, view.history.size)
                assertEquals("false", view.history.entries().single().input.options["confirm"])
                val checkbox = view.optionForm.componentFor("confirm") as JCheckBox
                checkbox.doClick()
                val list = assertNotNull(findList(view.historyPanel))
                list.selectedIndex = 0
                list.actionMap.get("dev-utils.history.restore").actionPerformed(null)
                assertFalse(checkbox.isSelected)
                assertEquals("false", tab.options["confirm"])
                checkbox.doClick()
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertEquals(2, view.history.size)
                assertEquals("false", view.optionForm.state.values["confirm"])
                view.close()
            }
        }
    }

    private class HoverUtility(id: String) : Utility by PrefixUtility() {
        override val descriptor = PrefixUtility().descriptor.copy(id = id)
    }

    private class PrefixUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "prefix",
            displayName = "Prefix",
            category = UtilityCategory.ENCODING,
            summary = "prefix",
            inputKind = InputKind.TEXT,
            options = listOf(UtilityOption.TextField("prefix", "Prefix", "", required = true)),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult {
            val text = String(request.input, request.charset)
            check(text != "boom") { "cannot process $text" }
            return UtilityResult((request.options["prefix"] + text).toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        }

        override fun supportsStreaming(): Boolean = false
    }

    @Test
    fun numericDateHoverIsInstalledOnlyForJwtAndJoseEditors() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                for (id in listOf("jwt", "crypto.jwt", "crypto.jwe", "jose-combo", "jwt-inspector", "prefix")) {
                    val view = UtilityTabView(
                        UtilityTab(1, HoverUtility(id), id, "", emptyMap(), "UTF-8", LineEnding.LF), executor
                    )
                    val input = view.inputEditor.textArea as PlaceholderTextArea
                    val output = view.outputEditor.textArea as PlaceholderTextArea
                    input.text = """{"exp":1}"""
                    output.text = """{"iat":2}"""
                    if (id == "prefix") {
                        assertNull(input.hoverTextAt)
                        assertNull(output.hoverTextAt)
                    } else {
                        assertNotNull(input.hoverTextAt).invoke(input.text.indexOf('1')).also { assertNotNull(it) }
                        assertNotNull(output.hoverTextAt).invoke(output.text.indexOf('2')).also { assertNotNull(it) }
                    }
                    view.close()
                    assertNull(input.hoverTextAt)
                    assertNull(output.hoverTextAt)
                }
            }
        }
    }

    @Test
    fun requiredOptionGatesRunAndFailuresPreserveOutput() {
        val tab = UtilityTab(1, PrefixUtility(), "Prefix", "abc", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertFalse(view.runAction.isEnabled)
                assertFalse(view.run())
                assertNotNull(findTextArea(view.optionForm)).text = ">"
                assertTrue(view.runAction.isEnabled)
                assertEquals(">", tab.options["prefix"])
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertEquals(">abc", view.outputEditor.text)
                assertEquals(1, view.history.size)
                view.inputEditor.text = "boom"
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertEquals(">abc", view.outputEditor.text)
                assertNotNull(view.noticePanel.notice)
                assertTrue(view.noticePanel.isVisible)
                assertEquals(1, view.history.size)
                assertEquals("boom", tab.inputText)
                view.close()
            }
        }
    }

    @Test
    fun resetOptionsRestoresDefaultsInTheTab() {
        val tab = UtilityTab(1, PrefixUtility(), "Prefix", "abc", mapOf("prefix" to ">"), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                val panel = assertNotNull(view.optionsPanel)
                assertTrue(view.runAction.isEnabled)
                assertTrue(panel.resetButton.isEnabled)
                assertEquals("", panel.resetButton.text)
                assertEquals("Reset Options", panel.resetButton.accessibleContext.accessibleName)
                panel.resetButton.doClick(0)
                assertEquals("", tab.options["prefix"])
                assertEquals("", assertNotNull(findTextArea(view.optionForm)).text)
                assertFalse(view.runAction.isEnabled)
                view.close()
            }
        }
    }

    private class BinaryUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "binout",
            displayName = "Binary Out",
            category = UtilityCategory.ENCODING,
            summary = "binary",
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(BINARY_BYTES, SyntaxStyle.NONE, emptyMap(), emptyList(), null, OutputKind.BINARY, "png", "image/png")

        override fun supportsStreaming(): Boolean = false
    }

    private class RecordingDialogs(private val target: Path) : TabFileDialogs {
        val binaryRequests = mutableListOf<Pair<String, String>>()
        var textRequests = 0

        override fun chooseLoad(parent: Component, defaultCharset: Charset, withCharset: Boolean): FileChoice? = null

        override fun chooseSave(parent: Component, defaultCharset: Charset): FileChoice? {
            textRequests++
            return null
        }

        override fun chooseSaveBinary(parent: Component, suggestedName: String, extension: String): Path {
            binaryRequests += suggestedName to extension
            return target
        }

        override fun confirmOverwrite(parent: Component, fileName: String): Boolean = true
    }

    @Test
    fun binaryResultsShowTheFilePanelAndSaveExactBytes(@TempDir directory: Path) {
        val tab = UtilityTab(2, BinaryUtility(), "Binary", "x", emptyMap(), "UTF-8", LineEnding.LF)
        val target = directory.resolve("saved.png")
        val dialogs = RecordingDialogs(target)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10), fileDialogs = dialogs)
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertTrue(view.outputArea.showingBinary)
                assertEquals("", view.outputEditor.text)
                assertEquals("PNG file (image/png)", view.binaryOutput.typeLabel.text)
                assertEquals("4 B (4 bytes)", view.binaryOutput.sizeLabel.text)
                assertEquals("data:image/png;base64,AP+Afw==", view.binaryOutput.dataUriText())
                view.binaryOutput.hexButton.doClick()
                assertEquals("00000000  00 ff 80 7f", view.binaryOutput.hexEditor.text.take(21))
                view.saveAction.actionPerformed(null)
                assertEquals(listOf("binout-output.png" to "png"), dialogs.binaryRequests)
                assertEquals(0, dialogs.textRequests)
            }
            awaitIdle { Files.exists(target) && target.readBytes().contentEquals(BINARY_BYTES) }
            onEdt { view.close() }
            onEdt {
                val rebuilt = UtilityTabView(tab, executor, fileDialogs = dialogs)
                assertTrue(rebuilt.outputArea.showingBinary)
                assertEquals(OutputKind.BINARY, rebuilt.currentResult?.outputKind)
                rebuilt.close()
            }
        }
    }

    private class ImageUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "imagein",
            displayName = "Image In",
            category = UtilityCategory.ENCODING,
            summary = "image",
            inputKind = InputKind.IMAGE,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    @Test
    fun forwardedBinaryInputLoadsIntoTheViewAndTextTargetsRejectIt() {
        val forwarded = BinaryInput("photo.png", BINARY_BYTES)
        val tab = UtilityTab(3, ImageUtility(), "Image", "", emptyMap(), "UTF-8", LineEnding.LF)
        tab.binaryInput = forwarded
        val textTab = UtilityTab(4, PrefixUtility(), "Prefix", "abc", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(tab, executor)
                assertTrue(view.currentInputBytes().contentEquals(BINARY_BYTES))
                assertEquals(forwarded, tab.binaryInput)
                val replacement = BinaryInput("other.jpg", byteArrayOf(9, 8))
                view.loadBinary(replacement)
                assertEquals(replacement, tab.binaryInput)
                assertTrue(view.currentInputBytes().contentEquals(byteArrayOf(9, 8)))
                view.inputEditor.text = "typed"
                assertNull(tab.binaryInput)
                view.close()
                val textView = UtilityTabView(textTab, executor)
                assertFailsWith<IllegalArgumentException> { textView.loadBinary(forwarded) }
                assertNull(textTab.binaryInput)
                textView.close()
            }
        }
    }

    private class VerdictUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "verdict",
            displayName = "Verdict",
            category = UtilityCategory.CRYPTO,
            summary = "verdict",
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult {
            val verdict = when (String(request.input, request.charset)) {
                "good" -> Verdict.VALID
                "bad" -> Verdict.invalid("tampered")
                else -> null
            }
            return UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null, verdict = verdict)
        }

        override fun supportsStreaming(): Boolean = false
    }

    @Test
    fun verdictBannerShowsValidAndInvalidWithoutAnErrorNotice() {
        val tab = UtilityTab(5, VerdictUtility(), "Verdict", "good", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertFalse(view.verdictBanner.isVisible)
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertTrue(view.verdictBanner.isVisible)
                assertEquals("Valid", view.verdictBanner.text)
                assertEquals("Verification result: Valid", view.verdictBanner.accessibleContext.accessibleName)
                view.inputEditor.text = "bad"
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertEquals("Invalid: tampered", view.verdictBanner.text)
                assertEquals(false, view.verdictBanner.verdict?.valid)
                assertNull(view.noticePanel.notice)
                assertFalse(view.noticePanel.isVisible)
                assertEquals(2, view.history.size)
                assertTrue(OperationHistoryPanel.describe(view.history.entries().first()).endsWith("[Invalid]"))
                view.close()
                val reopened = UtilityTabView(tab, executor)
                assertEquals("Invalid: tampered", reopened.verdictBanner.text)
                reopened.inputEditor.text = "plain"
                assertTrue(reopened.run())
                view = reopened
            }
            awaitIdle { !view.running }
            onEdt {
                assertFalse(view.verdictBanner.isVisible)
                assertNull(view.verdictBanner.verdict)
                assertFalse(OperationHistoryPanel.describe(view.history.entries().first()).contains("["))
                view.close()
            }
        }
    }

    private fun findTextArea(container: Container): JTextArea? {
        for (child in container.components) {
            if (child is JTextArea) return child
            if (child is Container) findTextArea(child)?.let { return it }
        }

        return null
    }

    private fun findList(container: Container): JList<*>? {
        for (child in container.components) {
            if (child is JList<*>) return child
            if (child is Container) findList(child)?.let { return it }
        }
        return null
    }

    private fun awaitIdle(done: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (System.nanoTime() < deadline) {
            var finished = false
            onEdt { finished = done() }
            if (finished) return
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError("The operation did not finish")
    }

    private fun onEdt(block: () -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            }
        }
        failure?.let { throw it }
    }

    private companion object {
        const val WAIT_NANOS = 10_000_000_000L
        const val POLL_MILLIS = 20L
        val BINARY_BYTES = byteArrayOf(0x00, 0xFF.toByte(), 0x80.toByte(), 0x7F)
    }
}
