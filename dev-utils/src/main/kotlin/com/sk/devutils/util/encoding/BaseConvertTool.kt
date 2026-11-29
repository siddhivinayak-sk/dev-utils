package com.sk.devutils.util.encoding

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.math.BigInteger

class BaseConvertTool : Utility {

    private data class Settings(
        val sourceBase: Int,
        val targetBases: List<Int>,
        val bitWidth: Int,
        val signed: Boolean
    )

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.base-convert.name"),
        category = UtilityCategory.ENCODING,
        summary = Messages.text("utility.base-convert.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.IntRange(
                OPTION_SOURCE_BASE,
                Messages.text("utility.base-convert.option.sourceBase"),
                BaseConversion.MIN_RADIX,
                BaseConversion.MAX_RADIX,
                DEFAULT_SOURCE_BASE
            ),
            UtilityOption.TextField(
                OPTION_TARGET_BASES,
                Messages.text("utility.base-convert.option.targetBases"),
                DEFAULT_TARGET_BASES,
                true
            ),
            UtilityOption.Choice(
                OPTION_BIT_WIDTH,
                Messages.text("utility.base-convert.option.bitWidth"),
                BIT_WIDTHS,
                DEFAULT_BIT_WIDTH
            ),
            UtilityOption.Choice(
                OPTION_INTERPRETATION,
                Messages.text("utility.base-convert.option.interpretation"),
                INTERPRETATIONS,
                INTERPRETATION_SIGNED
            )
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        autoRunDefault = true
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        return try {
            evaluate(request, settingsOf(request.options))
            emptyList()
        } catch (invalid: BaseConvertDigitException) {
            listOf(UtilityFinding(null, invalid.reason, emptyList(), invalid.position))
        } catch (overflow: BaseConvertOverflowException) {
            listOf(overflowFinding(overflow))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        val value = evaluate(request, settings)
        val lines = settings.targetBases.map { lineFor(it, BaseConversion.format(value, it)) }
        val width = settings.bitWidth
        val interpretation = if (settings.signed) INTERPRETATION_SIGNED else INTERPRETATION_UNSIGNED
        val values = linkedMapOf(
            DETAIL_SOURCE_BASE to settings.sourceBase.toString(),
            DETAIL_BIT_WIDTH to width.toString(),
            DETAIL_INTERPRETATION to interpretation,
            DETAIL_BITS to BaseConversion.groupedBits(value, width),
            DETAIL_HEX_PATTERN to BaseConversion.hexPattern(value, width),
            DETAIL_SIGNED to BaseConversion.signedValue(value, width).toString(),
            DETAIL_UNSIGNED to BaseConversion.unsignedValue(value, width).toString()
        )
        val rows = values.map { (key, text) ->
            val shown = if (key == DETAIL_INTERPRETATION) interpretationName(settings.signed) else text
            Messages.text("utility.base-convert.row.$key") to shown
        }
        return UtilityResult(
            output = lines.joinToString("\n").toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = values,
            warnings = emptyList(),
            preview = PreviewModel.KeyValueTable(rows)
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun evaluate(request: UtilityRequest, settings: Settings): BigInteger {
        val text = String(request.input, request.charset)
        val digits = BaseConversion.scan(text, settings.sourceBase)
        val width = settings.bitWidth
        val signed = settings.signed
        if (digits.significant.length > MAX_SIGNIFICANT_DIGITS) throw overflow(width, signed, null)
        val value = digits.toBigInteger()
        if (BaseConversion.fits(value, width, signed)) return value
        throw overflow(width, signed, value)
    }

    private fun overflow(width: Int, signed: Boolean, value: BigInteger?): BaseConvertOverflowException {
        if (value != null && !signed && value.signum() < 0) {
            val reason = Messages.text("utility.base-convert.overflow.negative", width.toString())
            return BaseConvertOverflowException(width, false, true, emptyList(), reason)
        }
        val fitting = if (value == null) {
            emptyList()
        } else {
            BaseConversion.BIT_WIDTHS.filter { it > width && BaseConversion.fits(value, it, signed) }
        }
        val reason = Messages.text(
            "utility.base-convert.overflow.range",
            interpretationName(signed),
            width.toString(),
            BaseConversion.minimum(width, signed).toString(),
            BaseConversion.maximum(width, signed).toString()
        )
        return BaseConvertOverflowException(width, signed, false, fitting, reason)
    }

    private fun overflowFinding(overflow: BaseConvertOverflowException): UtilityFinding = when {
        overflow.negativeUnsigned ->
            UtilityFinding(OPTION_INTERPRETATION, overflow.reason, listOf(INTERPRETATION_SIGNED), null)
        overflow.fittingWidths.isNotEmpty() ->
            UtilityFinding(OPTION_BIT_WIDTH, overflow.reason, overflow.fittingWidths.map { it.toString() }, null)
        else -> UtilityFinding(null, overflow.reason, emptyList(), null)
    }

    private fun lineFor(base: Int, digits: String): String =
        if (base in NAMED_BASES) {
            Messages.text("utility.base-convert.line.named", Messages.text("utility.base-convert.base.$base"), base.toString(), digits)
        } else {
            Messages.text("utility.base-convert.line.other", base.toString(), digits)
        }

    private fun interpretationName(signed: Boolean): String =
        Messages.text("utility.base-convert.interpretation." + if (signed) INTERPRETATION_SIGNED else INTERPRETATION_UNSIGNED)

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { option -> options[option.key]?.let { checkOption(option, it) } }

    private fun checkOption(option: UtilityOption, value: String): UtilityFinding? = when (option) {
        is UtilityOption.Choice ->
            if (value.trim() in option.values) {
                null
            } else {
                UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
            }
        is UtilityOption.IntRange -> rangeFinding(option, value)
        is UtilityOption.TextField ->
            if (parseBases(value) != null) {
                null
            } else {
                UtilityFinding(option.key, Messages.text("utility.base-convert.invalid.targetBases"), emptyList(), null)
            }
        else -> null
    }

    private fun rangeFinding(option: UtilityOption.IntRange, value: String): UtilityFinding? {
        val number = value.trim().toIntOrNull()
        if (number != null && number in option.min..option.max) return null
        val min = option.min.toString()
        val max = option.max.toString()
        val allowed = listOf(Messages.text("option.allowed.range", min, max))
        return UtilityFinding(option.key, Messages.text("option.invalid.integer", min, max), allowed, null)
    }

    private fun parseBases(text: String): List<Int>? {
        val tokens = text.split(',', ';', ' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val bases = tokens.map { token ->
            token.toIntOrNull()?.takeIf { it in BaseConversion.MIN_RADIX..BaseConversion.MAX_RADIX } ?: return null
        }
        return bases.distinct()
    }

    private fun settingsOf(options: Map<String, String>): Settings = Settings(
        sourceBase = options[OPTION_SOURCE_BASE]?.trim()?.toInt() ?: DEFAULT_SOURCE_BASE,
        targetBases = requireNotNull(parseBases(options[OPTION_TARGET_BASES] ?: DEFAULT_TARGET_BASES)),
        bitWidth = (options[OPTION_BIT_WIDTH]?.trim() ?: DEFAULT_BIT_WIDTH).toInt(),
        signed = (options[OPTION_INTERPRETATION]?.trim() ?: INTERPRETATION_SIGNED) == INTERPRETATION_SIGNED
    )

    companion object {
        const val ID = "base-convert"
        const val OPTION_SOURCE_BASE = "sourceBase"
        const val OPTION_TARGET_BASES = "targetBases"
        const val OPTION_BIT_WIDTH = "bitWidth"
        const val OPTION_INTERPRETATION = "interpretation"
        const val INTERPRETATION_SIGNED = "signed"
        const val INTERPRETATION_UNSIGNED = "unsigned"
        const val DEFAULT_SOURCE_BASE = 10
        const val DEFAULT_TARGET_BASES = "2, 8, 10, 16"
        const val DEFAULT_BIT_WIDTH = "32"
        const val DETAIL_SOURCE_BASE = "sourceBase"
        const val DETAIL_BIT_WIDTH = "bitWidth"
        const val DETAIL_INTERPRETATION = "interpretation"
        const val DETAIL_BITS = "bits"
        const val DETAIL_HEX_PATTERN = "hexPattern"
        const val DETAIL_SIGNED = "signedValue"
        const val DETAIL_UNSIGNED = "unsignedValue"
        val BIT_WIDTHS: List<String> = BaseConversion.BIT_WIDTHS.map { it.toString() }
        val INTERPRETATIONS: List<String> = listOf(INTERPRETATION_SIGNED, INTERPRETATION_UNSIGNED)
        private val NAMED_BASES: Set<Int> = setOf(2, 8, 10, 16)
        private const val MAX_SIGNIFICANT_DIGITS = 64
    }
}
