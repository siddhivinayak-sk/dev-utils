package com.sk.devutils.util.examples

import com.sk.devutils.util.spi.ExampleBinary
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

internal object ExampleImages {

    private const val WIDTH = 96
    private const val HEIGHT = 64
    private val pngBytes by lazy { encode("png") }

    fun png(): ExampleBinary = ExampleBinary("sample.png", pngBytes.copyOf())

    fun jpeg(): ExampleBinary = ExampleBinary("sample.jpg", encode("jpg"))

    private fun encode(format: String): ByteArray {
        val image = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until HEIGHT) {
            for (x in 0 until WIDTH) {
                val red = x * 255 / (WIDTH - 1)
                val green = y * 255 / (HEIGHT - 1)
                val blue = if ((x / 8 + y / 8) % 2 == 0) 200 else 60
                image.setRGB(x, y, (red shl 16) or (green shl 8) or blue)
            }
        }
        val buffer = ByteArrayOutputStream()
        check(ImageIO.write(image, format, buffer)) { "No $format writer is available" }
        return buffer.toByteArray()
    }
}
