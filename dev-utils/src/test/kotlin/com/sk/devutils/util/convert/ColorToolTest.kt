package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.awt.Color
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ColorToolTest {
    @Test
    fun parsesHexRgbAndHslWithOpacityAndHueWrapping() {
        assertEquals(Color(255, 0, 153, 170), ColorCodec.parse("#f09a"))
        assertEquals(Color(51, 102, 153, 128), ColorCodec.parse("#33669980"))
        assertEquals(Color(51, 102, 153, 128), ColorCodec.parse("rgba(51, 102, 153, 0.502)"))
        assertEquals(Color.BLUE, ColorCodec.parse("hsl(-120, 100%, 50%)"))
        assertEquals(Color(255, 0, 0, 64), ColorCodec.parse("hsla(720, 100%, 50%, 0.25)"))
    }

    @Test
    fun alphaPreservingRepresentationsRoundTrip() {
        val colors = listOf(Color(0, 0, 0, 0), Color(255, 255, 255, 255), Color(1, 2, 3, 4),
            Color(23, 144, 216, 128), Color(254, 1, 129, 254), Color(128, 128, 128, 12))
        for (color in colors) {
            val formats = ColorCodec.formats(color)
            for (name in listOf("HEXA", "RGBA", "HSLA")) {
                assertEquals(color, ColorCodec.parse(formats.getValue(name)), "$name for $color")
            }
        }
    }

    @Test
    fun rejectsUnsupportedMalformedAndOutOfRangeColors() {
        val utility = ColorTool()
        fun request(value: String, cancellation: CancellationToken = CancellationToken.NEVER) =
            UtilityRequest(value.toByteArray(), null, emptyMap(), Charsets.UTF_8, cancellation, ProgressSink.IGNORED)
        for (value in listOf("", "#12345", "#xx0000", "red", "rgb(256,0,0)", "rgb(1 2 3)",
            "rgba(1,2,3,1.1)", "hsl(0,101%,50%)", "hsl(NaN,1%,1%)")) {
            assertNull(ColorCodec.parse(value), value)
            assertTrue(utility.validate(request(value)).isNotEmpty())
        }
        val result = utility.run(request("#33669980"))
        assertEquals("#33669980", result.details["HEXA"])
        assertNotNull(result.preview)
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { utility.run(request("#fff", cancelled)) }
    }
}
