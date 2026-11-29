package com.sk.devutils.util.convert

import com.luciad.imageio.webp.WebPImageReaderSpi
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.Collections
import java.util.IdentityHashMap
import javax.imageio.ImageIO
import javax.imageio.ImageWriter
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * WebP fallback when the webp-imageio writer is unusable (Requirement 8.6).
 *
 * The probe is forced unusable without touching the real native library: WEBP writer lookups are
 * answered with real PNG writers that the writer check rejects with [UnsatisfiedLinkError], the
 * same error webp-imageio raises when its native library fails to load.
 */
class ImageConvertWebpFallbackTest {
    private val logged = mutableListOf<String>()
    private val probe = forcedUnusableProbe(logged)

    @Test
    fun `writable targets exclude WEBP when the writer is unusable`() {
        val targets = probe.writableTargets()

        assertFalse(ImageConvertFormat.WEBP in targets, targets.toString())
        assertTrue(ImageConvertFormat.PNG in targets, targets.toString())
        assertFalse(probe.webpNativeAvailable())
        assertIs<UnsatisfiedLinkError>(probe.webpFailure())
        assertNull(probe.openWriter(ImageConvertFormat.WEBP))
    }

    @Test
    fun `webp bytes decode through the TwelveMonkeys reader when the writer is unusable`() {
        val fallback = MemoryCacheImageInputStream(ByteArrayInputStream(WEBP_1X1_LOSSLESS)).use { stream ->
            val readers = ImageIO.getImageReaders(stream).asSequence().toList()
            try {
                readers.firstOrNull { it.originatingProvider !is WebPImageReaderSpi }?.javaClass?.name
            } finally {
                readers.forEach { it.dispose() }
            }
        }
        assertNotNull(fallback, "no non-webp-imageio reader is registered for WebP")
        assertTrue(fallback.startsWith(TWELVE_MONKEYS_PACKAGE), fallback)

        val decoded = ImageConvertCodecs.decode(WEBP_1X1_LOSSLESS, MAX_PIXELS, probe)

        assertEquals("WEBP", decoded.format)
        assertEquals(1 to 1, decoded.image.width to decoded.image.height)
    }

    @Test
    fun `the failure log line is written once however often the probe is queried`() {
        repeat(QUERIES) {
            probe.writableTargets()
            probe.webpNativeAvailable()
            probe.webpFailure()
            ImageConvertCodecs.decode(WEBP_1X1_LOSSLESS, MAX_PIXELS, probe)
        }

        assertEquals(1, logged.size, logged.toString())
        val cause = assertNotNull(probe.webpFailure())
        assertEquals(ImageConvertWriterProbe.failureLine(cause), logged.single())
        assertEquals(
            "utility=${ImageConvertTool.ID} stage=webp-writer-probe available=false " +
                "fallback=twelvemonkeys-reader cause=java.lang.UnsatisfiedLinkError: $FORCED_MESSAGE",
            logged.single()
        )
    }

    private companion object {
        const val TWELVE_MONKEYS_PACKAGE = "com.twelvemonkeys."
        const val FORCED_MESSAGE = "forced: webp-imageio native library unavailable"
        const val MAX_PIXELS = 1_000_000L
        const val QUERIES = 5

        /** A 1x1 lossless (VP8L) WebP image. */
        val WEBP_1X1_LOSSLESS: ByteArray =
            Base64.getDecoder().decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==")

        init {
            System.setProperty("java.awt.headless", "true")
        }

        fun forcedUnusableProbe(log: MutableList<String>): ImageConvertWriterProbe {
            val webpStandIns: MutableSet<ImageWriter> = Collections.newSetFromMap(IdentityHashMap())
            return ImageConvertWriterProbe(
                writersFor = { name ->
                    if (name.equals(ImageConvertFormat.WEBP.imageIoName, ignoreCase = true)) {
                        ImageIO.getImageWritersByFormatName(ImageConvertFormat.PNG.imageIoName).asSequence()
                            .onEach { webpStandIns += it }
                            .iterator()
                    } else {
                        ImageIO.getImageWritersByFormatName(name)
                    }
                },
                writerCheck = { writer ->
                    if (writer in webpStandIns) throw UnsatisfiedLinkError(FORCED_MESSAGE)
                    writer.defaultWriteParam
                },
                log = { log += it }
            )
        }
    }
}
