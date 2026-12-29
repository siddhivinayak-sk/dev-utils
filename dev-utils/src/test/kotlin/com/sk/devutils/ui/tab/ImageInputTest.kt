package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityExecutor
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.convert.QrReaderTool
import com.sk.devutils.util.convert.QrGeneratorTool
import java.awt.Component
import java.awt.Container
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import java.awt.image.ColorModel
import java.awt.image.MemoryImageSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JButton
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageInputTest {
    private class FlavorTransferable(private val flavor: DataFlavor, private val data: Any) : Transferable {
        override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(flavor)

        override fun isDataFlavorSupported(candidate: DataFlavor): Boolean = candidate == flavor

        override fun getTransferData(candidate: DataFlavor): Any {
            if (candidate != flavor) throw UnsupportedFlavorException(candidate)
            return data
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
    fun clipboardImageIsEncodedAsPngWithThePastedName() {
        val source = sample(3, 2)
        val content = ClipboardImageReader.read(FlavorTransferable(DataFlavor.imageFlavor, source))
        val picture = assertIs<ClipboardImage.Picture>(content)
        val input = ClipboardImageReader.toInput(picture.image)
        assertEquals(ClipboardImageReader.PASTED_FILE_NAME, input.fileName)
        assertTrue(ClipboardImageReader.isPasted(input))
        assertTrue(input.bytes.take(PNG_SIGNATURE.size).toByteArray().contentEquals(PNG_SIGNATURE))
        val decoded = assertNotNull(ImageIO.read(ByteArrayInputStream(input.bytes)))
        assertEquals(3, decoded.width)
        assertEquals(2, decoded.height)
        for (x in 0 until 3) {
            for (y in 0 until 2) assertEquals(source.getRGB(x, y), decoded.getRGB(x, y))
        }
    }

    @Test
    fun translucentClipboardImagesKeepTheirAlphaInThePng() {
        val source = BufferedImage(4, 3, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until 4) {
            for (y in 0 until 3) source.setRGB(x, y, (ALPHAS[(x + y) % ALPHAS.size] shl 24) or (x * 60 shl 16) or (y * 90 shl 8) or 0x33)
        }
        val decoded = decodePasted(source)
        for (x in 0 until 4) {
            for (y in 0 until 3) assertEquals(source.getRGB(x, y), decoded.getRGB(x, y))
        }
    }

    @Test
    fun toolkitImagesAreDrawnIntoAPngOfTheSameSize() {
        val width = 5
        val height = 4
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            (ALPHAS[(x + y) % ALPHAS.size] shl 24) or (x * 50 shl 16) or (y * 60 shl 8) or 0x80
        }
        val image = Toolkit.getDefaultToolkit().createImage(MemoryImageSource(width, height, ColorModel.getRGBdefault(), pixels, 0, width))
        assertFalse(image is BufferedImage)
        val decoded = decodePasted(image)
        assertEquals(width, decoded.width)
        assertEquals(height, decoded.height)
        for (index in pixels.indices) {
            val expected = pixels[index]
            val actual = decoded.getRGB(index % width, index / width)
            assertEquals(expected ushr 24, actual ushr 24)
            val alpha = expected ushr 24
            if (alpha == 0) continue
            val tolerance = CHANNEL_TOLERANCE + 0xFF / alpha
            for (shift in listOf(16, 8, 0)) {
                val difference = abs((expected shr shift and 0xFF) - (actual shr shift and 0xFF))
                assertTrue(difference <= tolerance, "pixel $index expected ${Integer.toHexString(expected)} was ${Integer.toHexString(actual)}")
            }
        }
    }

    @Test
    fun multiResolutionClipboardImagesUseTheLargestVariant() {
        val small = sample(2, 1)
        val large = sample(6, 3)
        val decoded = decodePasted(BaseMultiResolutionImage(small, large))
        assertEquals(6, decoded.width)
        assertEquals(3, decoded.height)
        for (x in 0 until 6) {
            for (y in 0 until 3) assertEquals(large.getRGB(x, y), decoded.getRGB(x, y))
        }
    }

    @Test
    fun clipboardPrefersImagesThenFilesAndReportsOtherContentAsEmpty() {
        val file = File("photo.jpg")
        val files = ClipboardImageReader.read(FlavorTransferable(DataFlavor.javaFileListFlavor, listOf(file)))
        assertEquals(ClipboardImage.Files(listOf(file.toPath())), files)
        assertEquals(ClipboardImage.Empty, ClipboardImageReader.read(StringSelection("text")))
        assertEquals(ClipboardImage.Empty, ClipboardImageReader.read(null as Transferable?))
        val busy = ClipboardImageReader.read(ClipboardSource { throw IllegalStateException("busy") })
        assertIs<ClipboardImage.Unreadable>(busy)
    }

    @Test
    fun metadataDescribesNameFormatDimensionsAndSize() {
        val bytes = png(sample(500, 250))
        val loaded = ImageInputPreview.load(BinaryInput("photo.png", bytes))
        assertEquals(
            listOf("photo.png", "Format: PNG", "Dimensions: 500 \u00d7 250 pixels", "Size: ${ByteSizes.describe(bytes.size)}"),
            loaded.metadata.lines()
        )
        val thumbnail = assertNotNull(loaded.thumbnail)
        assertEquals(240, thumbnail.width)
        assertEquals(120, thumbnail.height)
        val pasted = ImageInputPreview.load(BinaryInput(ClipboardImageReader.PASTED_FILE_NAME, bytes))
        assertEquals("Pasted image", pasted.metadata.displayName)
    }

    @Test
    fun unreadableImagesKeepTheNameAndSizeWithoutAThumbnail() {
        val loaded = ImageInputPreview.load(BinaryInput("notes.txt", "hello".toByteArray()))
        assertEquals(listOf("notes.txt", "Format: Unknown", "Dimensions: Unavailable", "Size: 5 B (5 bytes)"), loaded.metadata.lines())
        assertNull(loaded.thumbnail)
    }

    @Test
    fun thumbnailsFitTheBoundAndKeepTheAspectRatio() {
        assertEquals(100 to 50, ImageInputPreview.fit(100, 50, 240))
        assertEquals(240 to 2, ImageInputPreview.fit(1000, 10, 240))
        assertEquals(120 to 240, ImageInputPreview.fit(400, 800, 240))
        assertEquals(240 to 1, ImageInputPreview.fit(100_000, 1, 240))
    }

    @Test
    fun imageTabsUseThePanelAndPasteClipboardImagesAsBinaryInput() {
        val clipboard = ClipboardSource { FlavorTransferable(DataFlavor.imageFlavor, sample(40, 30)) }
        val tab = UtilityTab(5, ImageUtility(), "Image", "", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10, clipboard = clipboard))
                val panel = assertNotNull(view.imageInput)
                assertTrue(SwingUtilities.isDescendingFrom(panel, view))
                assertFalse(SwingUtilities.isDescendingFrom(view.inputEditor, view))
                assertFalse(panel.showingImage)
                assertEquals("Image input", panel.accessibleContext.accessibleName)
                assertEquals("Open Image...", panel.openButton.accessibleContext.accessibleName)
                panel.pasteButton.doClick()
            }

            awaitIdle { view.imageInput?.metadata?.width == 40 }
            onEdt {
                val panel = assertNotNull(view.imageInput)
                assertEquals(ClipboardImageReader.PASTED_FILE_NAME, tab.binaryInput?.fileName)
                assertEquals("Pasted image", panel.nameLabel.text)
                assertEquals("Dimensions: 40 \u00d7 30 pixels", panel.dimensionsLabel.text)
                assertNotNull(panel.thumbnailLabel.icon)
                assertEquals("pasted-image.bin", view.suggestedOutputName())
                panel.clearButton.doClick()
                assertNull(tab.binaryInput)
                assertFalse(panel.showingImage)
                view.close()
            }
        }
    }

    @Test
    fun generatedQrPreviewCanBeCopiedAndReusedInReadMode() {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("devutils.uiTests") == "true")
        fun components(root: Component): List<Component> =
            listOf(root) + if (root is Container) root.components.flatMap(::components) else emptyList()
        val tool = QrGeneratorTool()
        val tab = UtilityTab(8, tool, "QR", "Copy this QR image", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            lateinit var frame: javax.swing.JFrame
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                frame = javax.swing.JFrame("QR image workflow")
                frame.contentPane = view
                frame.setSize(1100, 850)
                frame.isVisible = true
                assertTrue(view.run())
            }
            fun capture(name: String) {
                val directory = java.nio.file.Path.of("build", "reports", "ux-followup")
                java.nio.file.Files.createDirectories(directory)
                val image = BufferedImage(view.width, view.height, BufferedImage.TYPE_INT_RGB)
                val graphics = image.createGraphics()
                try {
                    view.printAll(graphics)
                } finally {
                    graphics.dispose()
                }
                ImageIO.write(image, "png", directory.resolve("$name.png").toFile())
            }
            try {
                awaitIdle { !view.running }
                onEdt {
                    val preview = components(view).filterIsInstance<ImagePreviewPanel>().single()
                    assertEquals(ImageZoom.FIT, preview.view.zoom)
                    var copied: Transferable? = null
                    preview.clipboardWriter = { copied = it }
                    preview.copyButton.doClick(0)
                    val image = assertNotNull(copied).getTransferData(DataFlavor.imageFlavor) as BufferedImage
                    assertEquals(512, image.width)
                    val request = UtilityRequest(ClipboardImageReader.encodePng(image), null, emptyMap(),
                        Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
                    assertEquals("Copy this QR image", QrReaderTool().run(request).output.toString(Charsets.UTF_8))
                    val tabs = components(view).filterIsInstance<javax.swing.JTabbedPane>().single {
                        (0 until it.tabCount).any { index -> it.getTitleAt(index) == "Preview" }
                    }
                    tabs.selectedIndex = (0 until tabs.tabCount).single { tabs.getTitleAt(it) == "Preview" }
                    frame.validate()
                }
                onEdt {
                    capture("qr-generated")
                    view.useOutputAsInput()
                }
                awaitIdle { !view.running && components(view).filterIsInstance<ImageInputPanel>().single().imagePreview.view.image != null }
                onEdt {
                    assertEquals(QrGeneratorTool.READ, tab.options[QrGeneratorTool.ACTION])
                    assertEquals("Copy this QR image", view.outputEditor.text)
                    frame.validate()
                }
                onEdt { capture("qr-read") }
            } finally {
                onEdt { view.close(); frame.dispose() }
            }
        }
    }

    @Test
    fun qrReaderAndCombinedToolAcceptPastedImageContent() {
        fun components(root: Component): List<Component> =
            listOf(root) + if (root is Container) root.components.flatMap(::components) else emptyList()
        val reader = QrReaderTool()
        val sampleBytes = assertNotNull(reader.descriptor.examples.single().binaryInput).bytes
        val image = assertNotNull(ImageIO.read(ByteArrayInputStream(sampleBytes)))
        val clipboard = ClipboardSource { FlavorTransferable(DataFlavor.imageFlavor, image) }
        listOf(reader, QrGeneratorTool()).forEach { utility ->
            val tab = UtilityTab(6, utility, "QR", "", emptyMap(), "UTF-8", LineEnding.LF)
            UtilityExecutor(workerCount = 1).use { executor ->
                lateinit var view: UtilityTabView
                onEdt {
                    view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10, clipboard = clipboard))
                    if (utility is QrReaderTool) {
                        assertNotNull(view.imageInput).pasteButton.doClick()
                    } else {
                        components(view).filterIsInstance<JButton>().single { it.accessibleContext.accessibleName == "Paste image" }.doClick()
                    }
                }
                try {
                    awaitIdle { tab.binaryInput != null }
                    awaitIdle { components(view).filterIsInstance<ImageInputPanel>().single().imagePreview.view.image != null }
                    onEdt {
                        val bytes = assertNotNull(tab.binaryInput).bytes
                        val request = UtilityRequest(bytes, null, tab.options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
                        assertEquals("Hello, world!", utility.run(request).output.toString(Charsets.UTF_8))
                        val preview = components(view).filterIsInstance<ImageInputPanel>().single().imagePreview
                        var copied: Transferable? = null
                        preview.clipboardWriter = { copied = it }
                        preview.copyButton.doClick(0)
                        val raw = assertNotNull(copied).getTransferData(DataFlavor.imageFlavor) as BufferedImage
                        assertEquals(image.width, raw.width)
                        assertEquals(image.height, raw.height)
                        assertEquals("Hello, world!", reader.run(request.copy(input = ClipboardImageReader.encodePng(raw))).output.toString(Charsets.UTF_8))
                    }
                } finally {
                    onEdt { view.close() }
                }
            }
        }
    }

    private fun sample(width: Int, height: Int): BufferedImage {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until width) {
            for (y in 0 until height) image.setRGB(x, y, (0xFF shl 24) or ((x * 37 and 0xFF) shl 16) or ((y * 53 and 0xFF) shl 8) or 0x40)
        }
        return image
    }

    private fun decodePasted(image: Image): BufferedImage {
        val picture = assertIs<ClipboardImage.Picture>(ClipboardImageReader.read(FlavorTransferable(DataFlavor.imageFlavor, image)))
        val input = ClipboardImageReader.toInput(picture.image)
        assertTrue(input.bytes.take(PNG_SIGNATURE.size).toByteArray().contentEquals(PNG_SIGNATURE))
        return assertNotNull(ImageIO.read(ByteArrayInputStream(input.bytes)))
    }

    private fun png(image: BufferedImage): ByteArray {
        val buffer = ByteArrayOutputStream()
        ImageIO.write(image, "png", buffer)
        return buffer.toByteArray()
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
        const val CHANNEL_TOLERANCE = 2
        val ALPHAS = intArrayOf(0xFF, 0x80, 0x00, 0x20)
        val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }
}
