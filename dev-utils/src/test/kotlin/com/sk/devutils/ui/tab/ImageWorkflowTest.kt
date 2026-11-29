package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.convert.ImageCompressTool
import com.sk.devutils.util.convert.ImageConvertTool
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.OutputKinds
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.Utility
import java.awt.Container
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.io.path.writeBytes
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class ImageWorkflowTest {
    private class FlavorTransferable(private val flavor: DataFlavor, private val data: Any) : Transferable {
        override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(flavor)

        override fun isDataFlavorSupported(candidate: DataFlavor): Boolean = candidate == flavor

        override fun getTransferData(candidate: DataFlavor): Any {
            if (candidate != flavor) throw UnsupportedFlavorException(candidate)
            return data
        }
    }

    @Test
    fun pastedClipboardImageConvertsAndThePreviewReportsBothSizes() {
        val clipboard = ClipboardSource { FlavorTransferable(DataFlavor.imageFlavor, sample(40, 30, BufferedImage.TYPE_INT_ARGB)) }
        val tab = tab(ImageConvertTool(), mapOf(ImageConvertTool.TARGET_FORMAT to "WEBP"))
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10, clipboard = clipboard))
                assertNotNull(view.imageInput).pasteButton.doClick()
            }
            awaitIdle { view.imageInput?.metadata?.width == 40 && view.runAction.isEnabled }
            onEdt { assertTrue(view.run()) }
            awaitIdle { !view.running && view.currentResult != null }
            onEdt {
                val pasted = assertNotNull(tab.binaryInput)
                assertEquals(ClipboardImageReader.PASTED_FILE_NAME, pasted.fileName)
                val result = assertNotNull(view.currentResult)
                assertEquals(OutputKind.BINARY, result.outputKind)
                assertEquals("webp" to "image/webp", OutputKinds.sniff(result.output))
                val comparison = assertIs<PreviewModel.ImageComparison>(result.preview)
                assertEquals("PNG", comparison.before.image.format)
                assertEquals(40 to 30, comparison.before.image.width to comparison.before.image.height)
                assertEquals(pasted.size.toLong(), comparison.before.byteSize)
                assertContentEquals(pasted.bytes, comparison.before.image.pngBytes)
                assertEquals("WEBP", comparison.after.image.format)
                assertEquals(40 to 30, comparison.after.image.width to comparison.after.image.height)
                assertEquals(result.output.size.toLong(), comparison.after.byteSize)
                assertTrue(view.outputArea.showingBinary)
                assertEquals("40 \u00d7 30 pixels", view.binaryOutput.dimensionsLabel.text)
                assertEquals(ByteSizes.describe(result.output.size), view.binaryOutput.sizeLabel.text)
                assertEquals("pasted-image.webp", view.suggestedOutputName())
                val panel = assertNotNull(findComparePanel(view))
                assertEquals(
                    "Original: PNG, 40 \u00d7 30 pixels, ${ByteSizes.describe(pasted.size)}",
                    panel.beforeCaption.text
                )
                assertEquals(
                    "Result: WEBP, 40 \u00d7 30 pixels, ${ByteSizes.describe(result.output.size)}",
                    panel.afterCaption.text
                )
                assertHeaderMatches(panel.headerLabel.text, pasted.size.toLong(), result.output.size.toLong())
                view.close()
            }
        }
    }

    @Test
    fun droppedAndOpenedFilesShowTheirMetadataAndCompressWithMatchingSizes(@TempDir directory: Path) {
        val pngBytes = encode(sample(64, 48, BufferedImage.TYPE_INT_RGB), "png")
        val pngFile = directory.resolve("photo.png").also { it.writeBytes(pngBytes) }
        val jpgBytes = encode(sample(30, 20, BufferedImage.TYPE_INT_RGB), "jpg")
        val jpgFile = directory.resolve("scan.jpg").also { it.writeBytes(jpgBytes) }
        val clipboard = ClipboardSource { FlavorTransferable(DataFlavor.javaFileListFlavor, listOf<File>(pngFile.toFile())) }
        val tab = tab(ImageCompressTool(), mapOf(ImageCompressTool.KEEP_ORIGINAL to "false"))
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10, clipboard = clipboard))
                assertNotNull(view.imageInput).pasteButton.doClick()
            }
            awaitIdle { view.imageInput?.metadata?.width == 64 }
            onEdt {
                val panel = assertNotNull(view.imageInput)
                assertEquals("photo.png", tab.binaryInput?.fileName)
                assertEquals("photo.png", panel.nameLabel.text)
                assertEquals("Format: PNG", panel.formatLabel.text)
                assertEquals("Dimensions: 64 \u00d7 48 pixels", panel.dimensionsLabel.text)
                assertEquals("Size: ${ByteSizes.describe(pngBytes.size)}", panel.sizeLabel.text)
                view.loadFromPath(jpgFile, Charsets.UTF_8)
            }
            awaitIdle { view.imageInput?.metadata?.width == 30 && view.runAction.isEnabled }
            onEdt {
                val panel = assertNotNull(view.imageInput)
                assertEquals("scan.jpg", panel.nameLabel.text)
                assertEquals("Format: JPG", panel.formatLabel.text)
                assertEquals("Dimensions: 30 \u00d7 20 pixels", panel.dimensionsLabel.text)
                assertEquals("Size: ${ByteSizes.describe(jpgBytes.size)}", panel.sizeLabel.text)
                assertTrue(view.run())
            }
            awaitIdle { !view.running && view.currentResult != null }
            onEdt {
                val result = assertNotNull(view.currentResult)
                val comparison = assertIs<PreviewModel.ImageComparison>(result.preview)
                assertEquals(Files.size(jpgFile), comparison.before.byteSize)
                assertEquals(result.output.size.toLong(), comparison.after.byteSize)
                assertEquals("JPG", comparison.after.image.format)
                assertEquals("30 \u00d7 20 pixels", view.binaryOutput.dimensionsLabel.text)
                val compare = assertNotNull(findComparePanel(view))
                assertHeaderMatches(compare.headerLabel.text, jpgBytes.size.toLong(), result.output.size.toLong())
                view.close()
            }
        }
    }

    private fun assertHeaderMatches(header: String, before: Long, after: Long) {
        assertTrue(header.endsWith("(${ByteSizes.human(before)} \u2192 ${ByteSizes.human(after)})"), header)
        val percent = header.substringBefore("%")
        val ratio = (after - before) * 100.0 / before
        val expectedSign = when {
            after < before -> ImageComparePanel.MINUS_SIGN
            after > before -> ImageComparePanel.PLUS_SIGN
            else -> ""
        }
        assertTrue(percent.startsWith(expectedSign), header)
        val magnitude = percent.removePrefix(expectedSign).toDouble()
        assertTrue(abs(magnitude - abs(ratio)) <= 0.5, "$header vs $ratio")
    }

    private fun tab(utility: Utility, options: Map<String, String>) =
        UtilityTab(9, utility, utility.descriptor.displayName, "", options, "UTF-8", LineEnding.LF)

    private fun findComparePanel(container: Container): ImageComparePanel? {
        for (child in container.components) {
            if (child is ImageComparePanel) return child
            if (child is Container) findComparePanel(child)?.let { return it }
        }
        return null
    }

    private fun sample(width: Int, height: Int, type: Int): BufferedImage {
        val image = BufferedImage(width, height, type)
        for (x in 0 until width) {
            for (y in 0 until height) image.setRGB(x, y, (0xFF shl 24) or ((x * 41 and 0xFF) shl 16) or ((y * 67 and 0xFF) shl 8) or ((x * y) and 0xFF))
        }
        return image
    }

    private fun encode(image: BufferedImage, format: String): ByteArray {
        val buffer = ByteArrayOutputStream()
        assertTrue(ImageIO.write(image, format, buffer))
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
        const val WAIT_NANOS = 15_000_000_000L
        const val POLL_MILLIS = 20L
    }
}
