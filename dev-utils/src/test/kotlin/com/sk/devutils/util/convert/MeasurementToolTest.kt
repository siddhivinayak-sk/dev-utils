package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MeasurementToolTest {
    private val tool = MeasurementTool()

    private fun request(value: String, vararg options: Pair<String, String>,
                        cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(value.toByteArray(), null, mapOf(*options), Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun result(value: String, vararg options: Pair<String, String>) = tool.run(request(value, *options))

    @Test
    fun `converts absolute temperatures and rejects values below absolute zero`() {
        assertEquals("212", result("100").output.toString(Charsets.UTF_8))
        val cases = listOf(
            Triple("Celsius", "-273.15", "0"),
            Triple("Fahrenheit", "-459.67", "0"),
            Triple("Kelvin", "0", "0"),
            Triple("Rankine", "0", "0")
        )
        for ((unit, value, expected) in cases) {
            val options = arrayOf("fromTemperature" to unit, "toTemperature" to "Kelvin")
            assertEquals(expected, result(value, *options).output.toString(Charsets.UTF_8))
        }
        assertTrue(tool.validate(request("-459.6700001", "fromTemperature" to "Fahrenheit")).isNotEmpty())
        assertTrue(tool.validate(request("-0.001", "fromTemperature" to "Rankine")).isNotEmpty())
        assertEquals("-459.67", result("0", "fromTemperature" to "Kelvin", "toTemperature" to "Fahrenheit")
            .output.toString(Charsets.UTF_8))
    }

    @Test
    fun `temperature differences omit absolute offsets and report rounding`() {
        val options = arrayOf("temperatureMode" to "Difference", "fromTemperature" to "Fahrenheit", "toTemperature" to "Celsius")
        val converted = result("1", *options)
        assertEquals("0.5555555555555555555555555555555556", converted.output.toString(Charsets.UTF_8))
        assertTrue(converted.warnings.isNotEmpty())
        assertEquals("true", converted.details["rounded"])
        val exact = result("-10", "temperatureMode" to "Difference")
        assertEquals("-18", exact.output.toString(Charsets.UTF_8))
        assertTrue(exact.warnings.isEmpty())
        assertEquals("false", exact.details["rounded"])
    }

    @Test
    fun `converts metric international customary and nautical lengths`() {
        val length = "kind" to "Length"
        assertEquals("1.609344", result("1", length, "fromLength" to "mi", "toLength" to "km").output.toString(Charsets.UTF_8))
        assertEquals("0.9144", result("3", length, "fromLength" to "ft", "toLength" to "m").output.toString(Charsets.UTF_8))
        assertEquals("1852", result("1", length, "fromLength" to "nmi", "toLength" to "m").output.toString(Charsets.UTF_8))
        assertEquals("-1000", result("-1e-3", length, "fromLength" to "m", "toLength" to "um").output.toString(Charsets.UTF_8))
        val third = result("1", length, "fromLength" to "m", "toLength" to "ft")
        assertEquals("3.28083989501312335958005249343832", third.output.toString(Charsets.UTF_8))
        assertTrue(third.warnings.isNotEmpty())
    }

    @Test
    fun `validates bounds malformed inputs and options and honors cancellation`() {
        for (invalid in listOf("", "NaN", "Infinity", "1,23", "1e129", "1e-129", "1".repeat(129))) {
            assertTrue(tool.validate(request(invalid)).isNotEmpty(), invalid)
        }
        assertTrue(tool.validate(request("1", "fromLength" to "invalid")).isNotEmpty())
        assertTrue(tool.validate(request("1", "temperatureMode" to "invalid")).isNotEmpty())
        assertFalse(tool.validate(request("1e128")).isNotEmpty())
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request("1", cancellation = cancelled)) }
    }

    @Test
    fun `both sample examples execute`() {
        for (example in tool.descriptor.examples) {
            val output = tool.run(request(example.input, *example.options.toList().toTypedArray()))
            assertTrue(output.output.isNotEmpty())
        }
    }
}
