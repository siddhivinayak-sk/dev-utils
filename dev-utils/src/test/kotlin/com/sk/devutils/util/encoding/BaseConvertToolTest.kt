package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BaseConvertToolTest {
    private val tool = BaseConvertTool()

    private fun request(
        text: String,
        source: String = "10",
        targets: String = BaseConvertTool.DEFAULT_TARGET_BASES,
        width: String = "32",
        interpretation: String = BaseConvertTool.INTERPRETATION_SIGNED
    ) = UtilityRequest(
        input = text.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = mapOf(
            BaseConvertTool.OPTION_SOURCE_BASE to source,
            BaseConvertTool.OPTION_TARGET_BASES to targets,
            BaseConvertTool.OPTION_BIT_WIDTH to width,
            BaseConvertTool.OPTION_INTERPRETATION to interpretation
        ),
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    private fun lines(request: UtilityRequest): List<String> = tool.run(request).output.toString(Charsets.UTF_8).lines()

    @Test
    fun descriptorDeclaresEncodingToolWithBaseWidthAndInterpretationOptions() {
        val descriptor = tool.descriptor
        assertEquals("base-convert", descriptor.id)
        assertEquals(UtilityCategory.ENCODING, descriptor.category)
        assertEquals(listOf("sourceBase", "targetBases", "bitWidth", "interpretation"), descriptor.options.map { it.key })
        val source = descriptor.options[0] as UtilityOption.IntRange
        assertEquals(2, source.min)
        assertEquals(36, source.max)
        assertEquals(listOf("8", "16", "32", "64"), (descriptor.options[2] as UtilityOption.Choice).values)
        assertEquals(listOf("signed", "unsigned"), (descriptor.options[3] as UtilityOption.Choice).values)
        assertFalse(tool.supportsStreaming())
        assertTrue(tool.validate(request("0")).isEmpty())
    }

    @Test
    fun showsEverySelectedBaseWithBitwiseViewAndBothInterpretations() {
        val result = tool.run(request("255", targets = "2, 8, 10, 16, 36", width = "8", interpretation = "unsigned"))
        val expected = listOf(
            "Binary (base 2): 11111111",
            "Octal (base 8): 377",
            "Decimal (base 10): 255",
            "Hexadecimal (base 16): FF",
            "Base 36: 73"
        )
        assertEquals(expected, result.output.toString(Charsets.UTF_8).lines())
        assertEquals("1111 1111", result.details[BaseConvertTool.DETAIL_BITS])
        assertEquals("FF", result.details[BaseConvertTool.DETAIL_HEX_PATTERN])
        assertEquals("-1", result.details[BaseConvertTool.DETAIL_SIGNED])
        assertEquals("255", result.details[BaseConvertTool.DETAIL_UNSIGNED])
        assertEquals("unsigned", result.details[BaseConvertTool.DETAIL_INTERPRETATION])
        val rows = (result.preview as PreviewModel.KeyValueTable).rows
        assertEquals("Bits" to "1111 1111", rows[3])
        assertEquals("Interpretation" to "unsigned", rows[2])
        assertEquals(7, rows.size)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun signedNegativeValuesUseTwosComplementPattern() {
        val result = tool.run(request("-1", targets = "16;2 16", width = "16"))
        assertEquals(listOf("Hexadecimal (base 16): -1", "Binary (base 2): -1"), result.output.toString(Charsets.UTF_8).lines())
        assertEquals("1111 1111 1111 1111", result.details[BaseConvertTool.DETAIL_BITS])
        assertEquals("65535", result.details[BaseConvertTool.DETAIL_UNSIGNED])
        val minimum = tool.run(request("-128", width = "8"))
        assertEquals("1000 0000", minimum.details[BaseConvertTool.DETAIL_BITS])
        assertEquals("128", minimum.details[BaseConvertTool.DETAIL_UNSIGNED])
        assertTrue(tool.validate(request("127", width = "8")).isEmpty())
        val widest = tool.run(request("18446744073709551615", width = "64", interpretation = "unsigned"))
        assertEquals("FFFFFFFFFFFFFFFF", widest.details[BaseConvertTool.DETAIL_HEX_PATTERN])
        assertEquals(16, widest.details.getValue(BaseConvertTool.DETAIL_BITS).split(' ').size)
        assertEquals("-1", widest.details[BaseConvertTool.DETAIL_SIGNED])
    }

    @Test
    fun acceptsPrefixesSignsSeparatorsAndEitherCase() {
        val hex = tool.run(request(" 0xDEAD_beef\n", source = "16", targets = "10", interpretation = "unsigned"))
        assertEquals(listOf("Decimal (base 10): 3735928559"), hex.output.toString(Charsets.UTF_8).lines())
        assertEquals("-559038737", hex.details[BaseConvertTool.DETAIL_SIGNED])
        assertEquals(listOf("Decimal (base 10): 172"), lines(request("0b1010 1100", source = "2", targets = "10")))
        assertEquals(listOf("Decimal (base 10): -15"), lines(request("-0o17", source = "8", targets = "10")))
        assertEquals(listOf("Decimal (base 10): 177"), lines(request("0b1", source = "16", targets = "10")))
        assertEquals(listOf("Hexadecimal (base 16): 50F"), lines(request("+zz", source = "36", targets = "16")))
        assertEquals(listOf("Decimal (base 10): 0"), lines(request("-0", targets = "10", interpretation = "unsigned")))
    }

    @Test
    fun invalidDigitIsReportedWithPositionAndRemediation() {
        val finding = tool.validate(request("12a4")).single()
        assertEquals(TextPosition(1, 3), finding.position)
        assertTrue(finding.reason.contains("\"a\"") && finding.reason.contains("base 10"))
        val multiline = tool.validate(request("FF\nG1", source = "16")).single()
        assertEquals(TextPosition(2, 1), multiline.position)
        val notice = RemediationCatalog.noticeFor(BaseConvertTool.ID, multiline)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertTrue(notice.remediation.contains("line 2, column 1") && notice.remediation.contains("source base"))
        assertEquals(TextPosition(1, 2), tool.validate(request("1x", source = "2")).single().position)
        assertTrue(tool.validate(request("1\u00002")).single().reason.contains("U+0000"))
        assertEquals(TextPosition(1, 1), tool.validate(request("")).single().position)
        assertEquals(TextPosition(1, 4), tool.validate(request("-0x_", source = "16")).single().position)
        val thrown = assertFailsWith<BaseConvertDigitException> { tool.run(request("FF\nG1", source = "16")) }
        assertEquals(3, thrown.errorOffset)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(thrown))
        assertTrue(RemediationCatalog.noticeFor(BaseConvertTool.ID, thrown, null).remediation.contains("source base"))
    }

    @Test
    fun overflowNamesTheWidthAndSuggestsWidthsThatFit() {
        val unsigned = tool.validate(request("256", width = "8", interpretation = "unsigned")).single()
        assertEquals(BaseConvertTool.OPTION_BIT_WIDTH, unsigned.optionKey)
        assertEquals(listOf("16", "32", "64"), unsigned.allowedValues)
        assertTrue(unsigned.reason.contains("unsigned 8-bit") && unsigned.reason.contains("0 to 255"))
        assertNull(unsigned.position)
        val signed = tool.validate(request("-129", width = "8")).single()
        assertTrue(signed.reason.contains("signed 8-bit") && signed.reason.contains("-128 to 127"))
        assertEquals(listOf("32", "64"), tool.validate(request("2147483647", width = "16")).single().allowedValues)
        val beyond = tool.validate(request("9223372036854775808", width = "64")).single()
        assertNull(beyond.optionKey)
        assertTrue(beyond.reason.contains("64-bit"))
        assertTrue(RemediationCatalog.noticeFor(BaseConvertTool.ID, beyond).remediation.contains("18446744073709551615"))
        val huge = tool.validate(request("1".repeat(100), width = "64", interpretation = "unsigned")).single()
        assertNull(huge.optionKey)
        val negative = tool.validate(request("-1", width = "8", interpretation = "unsigned")).single()
        assertEquals(BaseConvertTool.OPTION_INTERPRETATION, negative.optionKey)
        assertEquals(listOf("signed"), negative.allowedValues)
        val thrown = assertFailsWith<BaseConvertOverflowException> { tool.run(request("256", width = "8")) }
        assertEquals(8, thrown.bitWidth)
        assertTrue(thrown.signed)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(thrown))
    }

    @Test
    fun invalidOptionsAreReportedAndRejected() {
        val findings = tool.validate(request("1", source = "37", targets = "2, 99", width = "12", interpretation = "maybe"))
        assertEquals(listOf("sourceBase", "targetBases", "bitWidth", "interpretation"), findings.map { it.optionKey })
        assertEquals(listOf("2 to 36"), findings[0].allowedValues)
        assertEquals(BaseConvertTool.BIT_WIDTHS, findings[2].allowedValues)
        assertEquals(1, tool.validate(request("1", source = "x")).size)
        assertEquals(1, tool.validate(request("1", targets = " , ")).size)
        assertEquals(1, tool.validate(request("1", targets = "hex")).size)
        assertFailsWith<IllegalArgumentException> { tool.run(request("1", source = "1")) }
    }

    @Test
    fun defaultsApplyWhenOptionsAreAbsent() {
        val bare = UtilityRequest("42".toByteArray(), null, emptyMap(), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
        val result = tool.run(bare)
        assertEquals(4, result.output.toString(Charsets.UTF_8).lines().size)
        assertEquals("32", result.details[BaseConvertTool.DETAIL_BIT_WIDTH])
        assertEquals("10", result.details[BaseConvertTool.DETAIL_SOURCE_BASE])
        assertEquals("0000 0000 0000 0000 0000 0000 0010 1010", result.details[BaseConvertTool.DETAIL_BITS])
    }

    @Test
    fun pureConversionRoundTripsSampleValuesAcrossAllBases() {
        val samples = listOf(BigInteger.ZERO, BigInteger.ONE, BigInteger.valueOf(-128), BigInteger.valueOf(Long.MAX_VALUE))
        for (radix in BaseConversion.MIN_RADIX..BaseConversion.MAX_RADIX) {
            samples.forEach { assertEquals(it, BaseConversion.parse(BaseConversion.format(it, radix), radix)) }
        }
        assertEquals("-FF", BaseConversion.format(BigInteger.valueOf(-255), 16))
        assertEquals("0A", BaseConversion.hexPattern(BigInteger.TEN, 8))
        assertEquals("1000 0000", BaseConversion.groupedBits(BigInteger.valueOf(128), 8))
        assertEquals(BigInteger.valueOf(-128), BaseConversion.signedValue(BigInteger.valueOf(128), 8))
        assertEquals(BaseConvertDigits(false, "", 10), BaseConversion.scan("-000", 10))
        assertFailsWith<IllegalArgumentException> { BaseConversion.format(BigInteger.ONE, 37) }
        assertFailsWith<IllegalArgumentException> { BaseConversion.parse("1", 1) }
        assertFailsWith<IllegalArgumentException> { BaseConversion.bitPattern(BigInteger.ONE, 0) }
    }
}
