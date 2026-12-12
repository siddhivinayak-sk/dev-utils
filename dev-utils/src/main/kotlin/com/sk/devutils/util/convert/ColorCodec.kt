package com.sk.devutils.util.convert

import java.awt.Color
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object ColorCodec {
    fun parse(input: String): Color? {
        val value = input.trim()
        if (value.length > 256) return null
        if (value.startsWith("#")) return hex(value)
        val match = FUNCTION.matchEntire(value) ?: return null
        val name = match.groupValues[1].lowercase(Locale.ROOT)
        val parts = match.groupValues[2].split(',').map(String::trim)
        val hasAlpha = name.endsWith('a')
        if (parts.size != if (hasAlpha) 4 else 3) return null
        val alpha = if (hasAlpha) fraction(parts[3], 1.0)?.let { (it * 255).roundToInt() } ?: return null else 255
        return if (name.startsWith("rgb")) {
            val components = parts.take(3).map { part -> part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null }
            Color(components[0], components[1], components[2], alpha)
        } else {
            val hue = number(parts[0]) ?: return null
            val saturation = percent(parts[1]) ?: return null
            val lightness = percent(parts[2]) ?: return null
            hsl(hue, saturation, lightness, alpha)
        }
    }

    fun formats(color: Color): LinkedHashMap<String, String> {
        val hex = String.format(Locale.ROOT, "#%02X%02X%02X", color.red, color.green, color.blue)
        val alpha = decimal(color.alpha / 255.0)
        val components = "${color.red}, ${color.green}, ${color.blue}"
        val (hue, saturation, lightness) = toHsl(color)
        val hsl = "${decimal(hue)}, ${decimal(saturation * 100)}%, ${decimal(lightness * 100)}%"
        return linkedMapOf(
            "HEX" to hex,
            "HEXA" to hex + String.format(Locale.ROOT, "%02X", color.alpha),
            "RGB" to "rgb($components)",
            "RGBA" to "rgba($components, $alpha)",
            "HSL" to "hsl($hsl)",
            "HSLA" to "hsla($hsl, $alpha)"
        )
    }

    private fun hex(value: String): Color? {
        val digits = value.substring(1)
        if (digits.length !in setOf(3, 4, 6, 8) || digits.any { it !in "0123456789abcdefABCDEF" }) return null
        val expanded = if (digits.length <= 4) digits.map { "$it$it" }.joinToString("") else digits
        val components = expanded.chunked(2).map { it.toInt(16) }
        return Color(components[0], components[1], components[2], components.getOrElse(3) { 255 })
    }

    private fun number(value: String): Double? =
        value.takeIf { NUMBER.matches(it) }?.toDoubleOrNull()?.takeIf(Double::isFinite)

    private fun fraction(value: String, max: Double): Double? = number(value)?.takeIf { it in 0.0..max }

    private fun percent(value: String): Double? =
        value.takeIf { it.endsWith('%') }?.dropLast(1)?.let { fraction(it, 100.0) }?.div(100)

    private fun hsl(hue: Double, saturation: Double, lightness: Double, alpha: Int): Color {
        val h = ((hue % 360) + 360) % 360
        val chroma = (1 - abs(2 * lightness - 1)) * saturation
        val x = chroma * (1 - abs((h / 60) % 2 - 1))
        val (r, g, b) = when {
            h < 60 -> Triple(chroma, x, 0.0)
            h < 120 -> Triple(x, chroma, 0.0)
            h < 180 -> Triple(0.0, chroma, x)
            h < 240 -> Triple(0.0, x, chroma)
            h < 300 -> Triple(x, 0.0, chroma)
            else -> Triple(chroma, 0.0, x)
        }
        val m = lightness - chroma / 2
        return Color(((r + m) * 255).roundToInt(), ((g + m) * 255).roundToInt(), ((b + m) * 255).roundToInt(), alpha)
    }

    private fun toHsl(color: Color): Triple<Double, Double, Double> {
        val r = color.red / 255.0
        val g = color.green / 255.0
        val b = color.blue / 255.0
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        val lightness = (max + min) / 2
        if (delta == 0.0) return Triple(0.0, 0.0, lightness)
        val hue = when (max) {
            r -> ((g - b) / delta) % 6
            g -> (b - r) / delta + 2
            else -> (r - g) / delta + 4
        } * 60
        return Triple((hue + 360) % 360, delta / (1 - abs(2 * lightness - 1)), lightness)
    }

    private fun decimal(value: Double): String =
        BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    private val FUNCTION = Regex("(rgb|rgba|hsl|hsla)\\(([^()]*)\\)", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")
}
