package com.sk.devutils.util.convert

import com.sk.cryptoutils.app.AppLogger
import java.util.Collections
import java.util.EnumSet
import javax.imageio.ImageIO
import javax.imageio.ImageWriter

internal class ImageConvertWriterProbe internal constructor(
    private val writersFor: (String) -> Iterator<ImageWriter>,
    private val writerCheck: (ImageWriter) -> Unit,
    private val log: (String) -> Unit
) {
    constructor() : this(ImageIO::getImageWritersByFormatName, { it.defaultWriteParam }, AppLogger::warn)

    private class Opened(val writer: ImageWriter?, val failure: Throwable?)

    private class Outcome(val writable: Set<ImageConvertFormat>, val webpFailure: Throwable?)

    private val outcome: Outcome by lazy { evaluate() }

    fun writableTargets(): Set<ImageConvertFormat> = outcome.writable

    fun webpNativeAvailable(): Boolean = ImageConvertFormat.WEBP in outcome.writable

    fun webpFailure(): Throwable? = outcome.webpFailure

    fun openWriter(format: ImageConvertFormat): ImageWriter? = open(format).writer

    private fun evaluate(): Outcome {
        val writable = EnumSet.noneOf(ImageConvertFormat::class.java)
        var webpFailure: Throwable? = null
        for (format in ImageConvertFormat.entries) {
            val failure = probe(format)
            if (failure == null) {
                writable.add(format)
            } else if (format == ImageConvertFormat.WEBP) {
                webpFailure = failure
            }
        }
        webpFailure?.let { log(failureLine(it)) }
        return Outcome(Collections.unmodifiableSet(writable), webpFailure)
    }

    private fun probe(format: ImageConvertFormat): Throwable? {
        val opened = open(format)
        val writer = opened.writer ?: return opened.failure ?: NoWriterRegistered(format)
        writer.dispose()
        return null
    }

    private fun open(format: ImageConvertFormat): Opened {
        var failure: Throwable? = null
        val writers = writersFor(format.imageIoName)
        while (writers.hasNext()) {
            val writer = writers.next()
            val problem = unusable(writer) ?: return Opened(writer, null)
            failure = problem
            writer.dispose()
        }
        return Opened(null, failure)
    }

    private fun unusable(writer: ImageWriter): Throwable? =
        try {
            writerCheck(writer)
            null
        } catch (unlinked: LinkageError) {
            unlinked
        } catch (broken: RuntimeException) {
            broken
        }

    private class NoWriterRegistered(format: ImageConvertFormat) :
        IllegalStateException("No ImageIO writer is registered for ${format.imageIoName}")

    companion object {
        private val LINE_BREAKS = Regex("[\\r\\n]+")

        internal fun failureLine(cause: Throwable): String {
            val detail = "${cause.javaClass.name}: ${cause.message.orEmpty()}".replace(LINE_BREAKS, " ").trim()
            return "utility=${ImageConvertTool.ID} stage=webp-writer-probe available=false " +
                "fallback=twelvemonkeys-reader cause=$detail"
        }
    }
}
