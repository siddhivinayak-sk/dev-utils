package com.sk.devutils.ui.tab

import java.awt.HeadlessException
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.awt.image.MultiResolutionImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.ImageIcon

sealed interface ClipboardImage {
    class Picture(val image: Image) : ClipboardImage
    data class Files(val paths: List<Path>) : ClipboardImage
    data object Empty : ClipboardImage
    class Unreadable(val error: Throwable) : ClipboardImage
}

fun interface ClipboardSource {
    fun contents(): Transferable?
}

object ClipboardImageReader {
    const val PASTED_FILE_NAME = "pasted-image.png"
    private const val PNG_FORMAT = "png"

    val system: ClipboardSource = ClipboardSource { Toolkit.getDefaultToolkit().systemClipboard.getContents(null) }

    fun read(source: ClipboardSource): ClipboardImage {
        val transferable = try {
            source.contents()
        } catch (failure: IllegalStateException) {
            return ClipboardImage.Unreadable(failure)
        } catch (failure: HeadlessException) {
            return ClipboardImage.Unreadable(failure)
        }
        return read(transferable)
    }

    fun read(transferable: Transferable?): ClipboardImage {
        if (transferable == null) return ClipboardImage.Empty
        return try {
            when {
                transferable.isDataFlavorSupported(DataFlavor.imageFlavor) -> picture(transferable)
                transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) -> files(transferable)
                else -> ClipboardImage.Empty
            }
        } catch (failure: UnsupportedFlavorException) {
            ClipboardImage.Unreadable(failure)
        } catch (failure: IOException) {
            ClipboardImage.Unreadable(failure)
        } catch (failure: RuntimeException) {
            ClipboardImage.Unreadable(failure)
        }
    }

    fun toInput(image: Image): BinaryInput = BinaryInput(PASTED_FILE_NAME, encodePng(image))

    fun encodePng(image: Image): ByteArray {
        val raster = rasterOf(image)
        write(raster)?.let { return it }
        return write(argbCopy(raster, raster.width, raster.height)) ?: throw IOException("No PNG writer is available")
    }

    fun isPasted(input: BinaryInput): Boolean = input.fileName == PASTED_FILE_NAME

    private fun picture(transferable: Transferable): ClipboardImage {
        val image = transferable.getTransferData(DataFlavor.imageFlavor) as? Image ?: return ClipboardImage.Empty
        return ClipboardImage.Picture(image)
    }

    private fun files(transferable: Transferable): ClipboardImage {
        val files = transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*> ?: return ClipboardImage.Empty
        val paths = files.filterIsInstance<File>().map(File::toPath)
        return if (paths.isEmpty()) ClipboardImage.Empty else ClipboardImage.Files(paths)
    }

    private fun write(image: BufferedImage): ByteArray? {
        val buffer = ByteArrayOutputStream()
        return if (ImageIO.write(image, PNG_FORMAT, buffer)) buffer.toByteArray() else null
    }

    private fun rasterOf(image: Image): BufferedImage {
        if (image is BufferedImage) return image
        val source = largestVariant(image)
        if (source is BufferedImage) return source
        val loaded = ImageIcon(source).image
        val width = loaded.getWidth(null)
        val height = loaded.getHeight(null)
        if (width <= 0 || height <= 0) throw IOException("The clipboard image has no size")
        return argbCopy(loaded, width, height)
    }

    private fun largestVariant(image: Image): Image {
        val variants = (image as? MultiResolutionImage)?.resolutionVariants.orEmpty()
        return variants.maxByOrNull { it.getWidth(null).toLong() * it.getHeight(null).toLong() } ?: image
    }

    private fun argbCopy(image: Image, width: Int, height: Int): BufferedImage {
        val copy = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val graphics = copy.createGraphics()
        try {
            graphics.drawImage(image, 0, 0, null)
        } finally {
            graphics.dispose()
        }
        return copy
    }
}
