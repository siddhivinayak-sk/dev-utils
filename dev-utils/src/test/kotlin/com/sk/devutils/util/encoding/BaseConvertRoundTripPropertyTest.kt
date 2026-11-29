package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.math.BigInteger
import java.util.Locale
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 7: Number base conversion round-trip (Validates: Requirements 26.6)")
class BaseConvertRoundTripPropertyTest {
    private val tool = BaseConvertTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("values")
    fun formatThenParseReproducesValueInEveryRadix(case: ValueCase) {
        for (radix in BaseConversion.MIN_RADIX..BaseConversion.MAX_RADIX) {
            val digits = BaseConversion.format(case.value, radix)
            assertEquals(digits.uppercase(Locale.ROOT), digits, "radix $radix")
            assertEquals(case.value, BaseConversion.parse(digits, radix), "radix $radix: $digits")
            val lower = digits.lowercase(Locale.ROOT)
            assertEquals(case.value, BaseConversion.parse(lower, radix), "radix $radix: $lower")
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("values")
    fun toolConvertsToOtherBaseAndBackWithinWidth(case: ValueCase) {
        val settings = fittingSettings(case.value)
        assertTrue(settings.isNotEmpty(), "no width fits ${case.value}")
        for ((width, signed) in settings) {
            for ((from, to) in BASE_PAIRS) {
                val label = "w=$width signed=$signed $from->$to"
                val source = BaseConversion.format(case.value, from).lowercase(Locale.ROOT)
                val converted = convert(source, from, to, width, signed)
                assertEquals(BaseConversion.format(case.value, to), converted, label)
                val back = convert(converted, to, from, width, signed)
                assertEquals(case.value, BaseConversion.parse(back, from), "$label back: $back")
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("values")
    fun signedAndUnsignedReinterpretationRoundTrips(case: ValueCase) {
        for (width in BaseConversion.BIT_WIDTHS) {
            val value = case.value
            if (BaseConversion.fits(value, width, true)) {
                val unsigned = BaseConversion.unsignedValue(value, width)
                assertTrue(BaseConversion.fits(unsigned, width, false), "w=$width")
                assertEquals(value, BaseConversion.signedValue(unsigned, width), "w=$width")
                val details = tool.run(request(value.toString(), 10, "10", width, true)).details
                assertEquals(unsigned.toString(), details[BaseConvertTool.DETAIL_UNSIGNED], "w=$width")
                val reverse = tool.run(request(unsigned.toString(), 10, "10", width, false)).details
                assertEquals(value.toString(), reverse[BaseConvertTool.DETAIL_SIGNED], "w=$width")
            }
            if (BaseConversion.fits(value, width, false)) {
                val signed = BaseConversion.signedValue(value, width)
                assertTrue(BaseConversion.fits(signed, width, true), "w=$width")
                assertEquals(value, BaseConversion.unsignedValue(signed, width), "w=$width")
                assertEquals(BaseConversion.bitPattern(value, width), BaseConversion.bitPattern(signed, width))
            }
        }
    }

    private fun fittingSettings(value: BigInteger): List<Pair<Int, Boolean>> =
        BaseConversion.BIT_WIDTHS.flatMap { width -> listOf(width to true, width to false) }
            .filter { (width, signed) -> BaseConversion.fits(value, width, signed) }

    private fun convert(text: String, from: Int, to: Int, width: Int, signed: Boolean): String {
        val output = tool.run(request(text, from, to.toString(), width, signed)).output.toString(Charsets.UTF_8)
        return output.trim().substringAfterLast(' ')
    }

    private fun request(text: String, source: Int, targets: String, width: Int, signed: Boolean) = UtilityRequest(
        input = text.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = mapOf(
            BaseConvertTool.OPTION_SOURCE_BASE to source.toString(),
            BaseConvertTool.OPTION_TARGET_BASES to targets,
            BaseConvertTool.OPTION_BIT_WIDTH to width.toString(),
            BaseConvertTool.OPTION_INTERPRETATION to
                if (signed) BaseConvertTool.INTERPRETATION_SIGNED else BaseConvertTool.INTERPRETATION_UNSIGNED
        ),
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    data class ValueCase(val label: String, val value: BigInteger) {
        override fun toString(): String = "$label ($value)"
    }

    companion object {
        private const val RANDOM_SEED = 0x5EEDL
        private val BASE_PAIRS = listOf(10 to 2, 2 to 16, 16 to 36, 8 to 3, 36 to 10, 7 to 29)

        private fun case(label: String, value: Long): ValueCase = ValueCase(label, BigInteger.valueOf(value))

        @JvmStatic
        fun values(): List<ValueCase> = listOf(
            case("zero", 0),
            case("one", 1),
            case("minus one", -1),
            case("largest single base-36 digit", 35),
            case("base 36 radix", 36),
            case("signed 8-bit max", Byte.MAX_VALUE.toLong()),
            case("signed 8-bit max plus one", 128),
            case("signed 8-bit min", Byte.MIN_VALUE.toLong()),
            case("unsigned 8-bit max", 255),
            case("unsigned 8-bit max plus one", 256),
            case("signed 16-bit max", Short.MAX_VALUE.toLong()),
            case("unsigned 16-bit max", 65535),
            case("signed 32-bit max", Int.MAX_VALUE.toLong()),
            case("signed 32-bit min", Int.MIN_VALUE.toLong()),
            case("signed 64-bit max", Long.MAX_VALUE),
            case("signed 64-bit min", Long.MIN_VALUE),
            ValueCase("unsigned 64-bit max", BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE)),
            case("fixed-seed random long", Random(RANDOM_SEED).nextLong())
        )
    }
}
