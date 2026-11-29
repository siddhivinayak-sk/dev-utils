package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.IndexColorModel
import java.util.concurrent.CancellationException

internal object ImageConvertRaster {
    private const val OPAQUE_ALPHA = 0xFF
    private const val ALPHA_SHIFT = 24
    private const val GIF_PALETTE_SIZE = 256
    private const val ROWS_PER_CHECK = 64

    fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException(ImageConvertTool.ID)
    }

    fun hasTranslucency(image: BufferedImage, cancellation: CancellationToken): Boolean {
        if (!image.colorModel.hasAlpha()) return false
        return anyRow(image, cancellation) { row -> row.any { it ushr ALPHA_SHIFT != OPAQUE_ALPHA } }
    }

    fun exceedsGifPalette(image: BufferedImage, cancellation: CancellationToken): Boolean {
        if (image.colorModel is IndexColorModel) return false
        val colors = HashSet<Int>()
        return anyRow(image, cancellation) { row ->
            row.any { argb ->
                colors.add(if (argb ushr ALPHA_SHIFT == 0) 0 else argb)
                colors.size > GIF_PALETTE_SIZE
            }
        }
    }

    fun flatten(image: BufferedImage): BufferedImage {
        val flat = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
        val graphics = flat.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, image.width, image.height)
            graphics.drawImage(image, 0, 0, null)
        } finally {
            graphics.dispose()
        }
        return flat
    }

    fun standardize(image: BufferedImage): BufferedImage {
        val type = standardType(image)
        if (image.type == type) return image
        val standard = BufferedImage(image.width, image.height, type)
        val graphics = standard.createGraphics()
        try {
            graphics.composite = AlphaComposite.Src
            graphics.drawImage(image, 0, 0, null)
        } finally {
            graphics.dispose()
        }
        return standard
    }

    fun scale(image: BufferedImage, width: Int, height: Int, cancellation: CancellationToken): BufferedImage {
        var current = standardize(image)
        while (current.width != width || current.height != height) {
            checkCancelled(cancellation)
            val nextWidth = if (current.width > width) maxOf(width, current.width / 2) else width
            val nextHeight = if (current.height > height) maxOf(height, current.height / 2) else height
            current = drawScaled(current, nextWidth, nextHeight)
        }
        return current
    }

    private fun drawScaled(image: BufferedImage, width: Int, height: Int): BufferedImage {
        val scaled = BufferedImage(width, height, image.type)
        val graphics = scaled.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            graphics.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY)
            graphics.drawImage(image, 0, 0, width, height, null)
        } finally {
            graphics.dispose()
        }
        return scaled
    }

    private fun standardType(image: BufferedImage): Int =
        if (image.colorModel.hasAlpha()) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB

    private fun anyRow(
        image: BufferedImage,
        cancellation: CancellationToken,
        predicate: (IntArray) -> Boolean
    ): Boolean {
        val row = IntArray(image.width)
        for (y in 0 until image.height) {
            if (y % ROWS_PER_CHECK == 0) checkCancelled(cancellation)
            image.getRGB(0, y, image.width, 1, row, 0, image.width)
            if (predicate(row)) return true
        }
        return false
    }
}
