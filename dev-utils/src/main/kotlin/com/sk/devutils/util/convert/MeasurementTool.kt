package com.sk.devutils.util.convert

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CancellationException

class MeasurementTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID,
        displayName = text("name"),
        category = UtilityCategory.CONVERSION,
        summary = text("summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(KIND, text("option.kind"), listOf(TEMPERATURE, LENGTH), TEMPERATURE, rawLabels = true),
            UtilityOption.Choice(TEMPERATURE_MODE, text("option.temperatureMode"), listOf(ABSOLUTE, DIFFERENCE),
                ABSOLUTE, TEMPERATURE_SELECTED, rawLabels = true),
            UtilityOption.Choice(FROM_TEMPERATURE, text("option.fromTemperature"), temperatureUnits, "Celsius",
                TEMPERATURE_SELECTED, rawLabels = true),
            UtilityOption.Choice(TO_TEMPERATURE, text("option.toTemperature"), temperatureUnits, "Fahrenheit",
                TEMPERATURE_SELECTED, rawLabels = true),
            UtilityOption.Choice(FROM_LENGTH, text("option.fromLength"), lengthUnits.keys.toList(), "m",
                LENGTH_SELECTED, rawLabels = true),
            UtilityOption.Choice(TO_LENGTH, text("option.toLength"), lengthUnits.keys.toList(), "ft",
                LENGTH_SELECTED, rawLabels = true)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        inputCaptions = InputCaptions.forUtility(ID),
        keywords = listOf("temperature", "length", "unit", "celsius", "fahrenheit", "kelvin", "meter", "foot"),
        examples = listOf(
            UtilityExample("temperature", "utility.measurement.example.temperature.title", "100", null, emptyMap()),
            UtilityExample("length", "utility.measurement.example.length.title", "1", null,
                mapOf(KIND to LENGTH, FROM_LENGTH to "mi", TO_LENGTH to "km"))
        ),
        autoRunDefault = false
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        for (option in descriptor.options.filterIsInstance<UtilityOption.Choice>()) {
            val value = request.options[option.key] ?: option.default
            if (value !in option.values) {
                return listOf(UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null))
            }
        }
        val number = parse(request) ?: return listOf(UtilityFinding(null, text("error.number"), emptyList(), null))
        val kind = request.options[KIND] ?: TEMPERATURE
        val mode = request.options[TEMPERATURE_MODE] ?: ABSOLUTE
        val from = request.options[FROM_TEMPERATURE] ?: "Celsius"
        if (kind == TEMPERATURE && mode == ABSOLUTE && number < absoluteZero.getValue(from)) {
            return listOf(UtilityFinding(null, text("error.absoluteZero"), emptyList(), null))
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val number = requireNotNull(parse(request))
        val kind = request.options[KIND] ?: TEMPERATURE
        val from: String
        val to: String
        val fraction: Pair<BigDecimal, BigDecimal>
        if (kind == LENGTH) {
            from = request.options[FROM_LENGTH] ?: "m"
            to = request.options[TO_LENGTH] ?: "ft"
            fraction = number.multiply(lengthUnits.getValue(from)) to lengthUnits.getValue(to)
        } else {
            from = request.options[FROM_TEMPERATURE] ?: "Celsius"
            to = request.options[TO_TEMPERATURE] ?: "Fahrenheit"
            val difference = request.options[TEMPERATURE_MODE] == DIFFERENCE
            fraction = temperature(number, from, to, difference)
        }
        val result = fraction.first.divide(fraction.second, CONTEXT)
        val rounded = result.multiply(fraction.second).compareTo(fraction.first) != 0
        val output = result.stripTrailingZeros().toPlainString()
        val details = linkedMapOf("kind" to kind, "from" to from, "to" to to, "rounded" to rounded.toString())
        if (kind == TEMPERATURE) details["temperatureMode"] = request.options[TEMPERATURE_MODE] ?: ABSOLUTE
        return UtilityResult(
            output.toByteArray(request.charset), SyntaxStyle.NONE, details,
            if (rounded) listOf(text("warning.rounded")) else emptyList(),
            PreviewModel.KeyValueTable(listOf(text("row.from") to from, text("row.to") to to, text("row.result") to output))
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun parse(request: UtilityRequest): BigDecimal? {
        if (request.input.size > 1024) return null
        val value = try {
            request.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(request.input)).toString().trim()
        } catch (_: CharacterCodingException) {
            return null
        }
        if (value.length > 256 || !NUMBER.matches(value)) return null
        val number = value.toBigDecimalOrNull() ?: return null
        return number.takeIf { it.precision() <= 128 && it.scale() in -128..128 }
    }

    private fun temperature(value: BigDecimal, from: String, to: String, difference: Boolean): Pair<BigDecimal, BigDecimal> {
        val celsiusOffset = if (difference) BigDecimal.ZERO else decimal("273.15")
        val fahrenheitOffset = if (difference) BigDecimal.ZERO else decimal("459.67")
        val (numerator, denominator) = when (from) {
            "Celsius" -> value.add(celsiusOffset) to BigDecimal.ONE
            "Fahrenheit" -> value.add(fahrenheitOffset).multiply(FIVE) to NINE
            "Kelvin" -> value to BigDecimal.ONE
            else -> value.multiply(FIVE) to NINE
        }
        return when (to) {
            "Celsius" -> numerator.subtract(celsiusOffset.multiply(denominator)) to denominator
            "Fahrenheit" -> numerator.multiply(NINE).subtract(fahrenheitOffset.multiply(denominator).multiply(FIVE)) to
                denominator.multiply(FIVE)
            "Kelvin" -> numerator to denominator
            else -> numerator.multiply(NINE) to denominator.multiply(FIVE)
        }
    }

    companion object {
        const val ID = "measurement"
        const val KIND = "kind"
        const val TEMPERATURE_MODE = "temperatureMode"
        const val FROM_TEMPERATURE = "fromTemperature"
        const val TO_TEMPERATURE = "toTemperature"
        const val FROM_LENGTH = "fromLength"
        const val TO_LENGTH = "toLength"
        const val TEMPERATURE = "Temperature"
        const val LENGTH = "Length"
        const val ABSOLUTE = "Absolute"
        const val DIFFERENCE = "Difference"
        private val TEMPERATURE_SELECTED = OptionCondition.Equals(KIND, TEMPERATURE)
        private val LENGTH_SELECTED = OptionCondition.Equals(KIND, LENGTH)
        private val NUMBER = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]{1,3})?")
        private val CONTEXT = MathContext(34, RoundingMode.HALF_EVEN)
        private val FIVE = decimal("5")
        private val NINE = decimal("9")
        private val temperatureUnits = listOf("Celsius", "Fahrenheit", "Kelvin", "Rankine")
        private val absoluteZero = mapOf("Celsius" to decimal("-273.15"), "Fahrenheit" to decimal("-459.67"),
            "Kelvin" to BigDecimal.ZERO, "Rankine" to BigDecimal.ZERO)
        private val lengthUnits = linkedMapOf(
            "nm" to decimal("0.000000001"), "um" to decimal("0.000001"), "mm" to decimal("0.001"),
            "cm" to decimal("0.01"), "m" to BigDecimal.ONE, "km" to decimal("1000"),
            "in" to decimal("0.0254"), "ft" to decimal("0.3048"), "yd" to decimal("0.9144"),
            "mi" to decimal("1609.344"), "nmi" to decimal("1852")
        )
        private fun decimal(value: String) = BigDecimal(value)
        private fun text(key: String) = Messages.text("utility.$ID.$key")
    }
}
