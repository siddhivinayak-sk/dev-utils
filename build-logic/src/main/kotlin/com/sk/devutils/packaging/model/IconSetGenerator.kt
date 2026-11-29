package com.sk.devutils.packaging.model

import java.awt.AlphaComposite
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

/** The App_Icon_Set encoded for each operating system (Requirement 5.3). */
class IconSet(
    /** Windows icon: PNG-embedded ICO with one entry per [IconSetGenerator.ICO_SIZES]. */
    val ico: ByteArray,
    /** macOS icon: PNG-embedded ICNS with one chunk per [IconSetGenerator.ICNS_CHUNKS]. */
    val icns: ByteArray,
    /** Linux icon (and the main-window icon resource): a PNG of [IconSetGenerator.LINUX_PNG_SIZE] pixels. */
    val png: ByteArray,
)

/**
 * Derives the App_Icon_Set (`.ico`, `.icns`, `.png`) from one square source image (Requirement 5.3).
 *
 * Every size is a PNG encoded with `ImageIO` from a downscaled copy of the source. Downscaling halves the image
 * with bicubic interpolation until the next halving would undershoot the target, then draws the final size in
 * one bicubic step, so small sizes (16–48 px) keep their edges without the aliasing of a single large step.
 * Intermediate images use premultiplied alpha so transparent corners do not bleed dark fringes into the edge.
 *
 * File layouts:
 * - ICO: `ICONDIR` (reserved 0, type 1, count) and one 16-byte `ICONDIRENTRY` per image, little endian, followed
 *   by the PNG streams. Width and height are single bytes, so 256 is written as 0.
 * - ICNS: magic `icns` and the total length (big endian), then one chunk per size: the 4-character type, the
 *   chunk length including its 8-byte header, and the PNG stream. `ic07`–`ic10` are 128, 256, 512, and 1024 px.
 */
object IconSetGenerator {

    /** Sizes embedded in the Windows `.ico`: the shell, taskbar, and Explorer views at 100–200 % scaling. */
    val ICO_SIZES: List<Int> = listOf(16, 24, 32, 48, 64, 128, 256)

    /** macOS `.icns` chunk types and their pixel sizes. */
    val ICNS_CHUNKS: List<Pair<String, Int>> = listOf("ic07" to 128, "ic08" to 256, "ic09" to 512, "ic10" to 1024)

    /**
     * Size of the Linux `.png`. 512 px covers the largest desktop-entry icon size the common Linux desktops
     * request (`512x512` in the hicolor theme) and the HiDPI title bar, while keeping the file small.
     */
    const val LINUX_PNG_SIZE: Int = 512

    /** Minimum source size: the largest size of the set (`ic10`). */
    const val MIN_SOURCE_SIZE: Int = 1024

    /** Reads [source], derives the App_Icon_Set, and writes each file that is not `null`. */
    fun generate(source: File, ico: File?, icns: File?, png: File?) {
        val image = try {
            ImageIO.read(source)
        } catch (failure: IOException) {
            throw IllegalArgumentException("Cannot read the icon source image $source: ${failure.message}", failure)
        } ?: throw IllegalArgumentException("The icon source image $source is not in a format ImageIO can read")
        val set = generate(image)
        ico?.writeCreatingParent(set.ico)
        icns?.writeCreatingParent(set.icns)
        png?.writeCreatingParent(set.png)
    }

    /**
     * Derives the App_Icon_Set from [source].
     *
     * @throws IllegalArgumentException if [source] is not square or smaller than [MIN_SOURCE_SIZE].
     */
    fun generate(source: BufferedImage): IconSet {
        require(source.width == source.height) {
            "The icon source image must be square, but it is ${source.width}x${source.height}"
        }
        require(source.width >= MIN_SOURCE_SIZE) {
            "The icon source image must be at least ${MIN_SOURCE_SIZE}x$MIN_SOURCE_SIZE, but it is " +
                "${source.width}x${source.height}"
        }
        val sizes = (ICO_SIZES + ICNS_CHUNKS.map { it.second } + LINUX_PNG_SIZE).toSortedSet()
        val pngs = sizes.associateWith { encodePng(scale(source, it)) }
        return IconSet(
            ico = ico(ICO_SIZES.map { it to pngs.getValue(it) }),
            icns = icns(ICNS_CHUNKS.map { (type, size) -> type to pngs.getValue(size) }),
            png = pngs.getValue(LINUX_PNG_SIZE),
        )
    }

    /** Scales [source] to [size]×[size] by progressive bicubic halving; returns a `TYPE_INT_ARGB` image. */
    fun scale(source: BufferedImage, size: Int): BufferedImage {
        require(size > 0) { "Icon size must be positive: $size" }
        var current = copy(source, source.width, source.height, BufferedImage.TYPE_INT_ARGB_PRE)
        while (current.width / 2 >= size && current.width > size) {
            current = copy(current, current.width / 2, current.height / 2, BufferedImage.TYPE_INT_ARGB_PRE)
        }
        return copy(current, size, size, BufferedImage.TYPE_INT_ARGB)
    }

    /** Encodes [image] as a PNG stream. */
    fun encodePng(image: BufferedImage): ByteArray {
        val out = ByteArrayOutputStream()
        check(ImageIO.write(image, "png", out)) { "No ImageIO PNG writer is available" }
        return out.toByteArray()
    }

    /** Builds a PNG-embedded ICO from `(size, png)` pairs in the given order. */
    fun ico(images: List<Pair<Int, ByteArray>>): ByteArray {
        require(images.isNotEmpty()) { "An ICO needs at least one image" }
        images.forEach { (size, _) -> require(size in 1..256) { "ICO image sizes must be 1–256 px: $size" } }
        val headerSize = ICO_HEADER_SIZE + ICO_ENTRY_SIZE * images.size
        val buffer = ByteBuffer.allocate(headerSize + images.sumOf { it.second.size }).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putShort(0).putShort(ICO_TYPE_ICON).putShort(images.size.toShort())
        var offset = headerSize
        images.forEach { (size, png) ->
            val dimension = (if (size == 256) 0 else size).toByte()
            buffer.put(dimension).put(dimension)
            buffer.put(0) // colour count: 0 for true-colour images
            buffer.put(0) // reserved
            buffer.putShort(1) // colour planes
            buffer.putShort(32) // bits per pixel
            buffer.putInt(png.size)
            buffer.putInt(offset)
            offset += png.size
        }
        images.forEach { buffer.put(it.second) }
        return buffer.array()
    }

    /** Builds a PNG-embedded ICNS from `(chunk type, png)` pairs in the given order. */
    fun icns(chunks: List<Pair<String, ByteArray>>): ByteArray {
        require(chunks.isNotEmpty()) { "An ICNS needs at least one chunk" }
        chunks.forEach { (type, _) ->
            require(type.length == 4 && type.all { it.code in 0x20..0x7E }) { "Invalid ICNS chunk type '$type'" }
        }
        val total = ICNS_HEADER_SIZE + chunks.sumOf { ICNS_HEADER_SIZE + it.second.size }
        val buffer = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN)
        buffer.put(ICNS_MAGIC.toByteArray(Charsets.US_ASCII)).putInt(total)
        chunks.forEach { (type, png) ->
            buffer.put(type.toByteArray(Charsets.US_ASCII)).putInt(ICNS_HEADER_SIZE + png.size).put(png)
        }
        return buffer.array()
    }

    private fun copy(source: BufferedImage, width: Int, height: Int, type: Int): BufferedImage {
        val target = BufferedImage(width, height, type)
        val graphics = target.createGraphics()
        try {
            graphics.composite = AlphaComposite.Src
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            graphics.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY)
            graphics.drawImage(source, 0, 0, width, height, null)
        } finally {
            graphics.dispose()
        }
        return target
    }

    private fun File.writeCreatingParent(bytes: ByteArray) {
        parentFile?.mkdirs()
        writeBytes(bytes)
    }

    const val ICNS_MAGIC: String = "icns"
    private const val ICO_TYPE_ICON: Short = 1
    private const val ICO_HEADER_SIZE = 6
    private const val ICO_ENTRY_SIZE = 16
    private const val ICNS_HEADER_SIZE = 8
}
