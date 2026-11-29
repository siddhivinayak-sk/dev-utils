package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import java.util.Locale
import kotlin.math.roundToLong

object ByteSizes {
    const val UNIT: Long = 1024L

    private val UNITS = listOf("B", "KB", "MB", "GB", "TB", "PB", "EB")
    private const val TENTHS = 10.0

    fun human(bytes: Long): String {
        require(bytes >= 0) { "A size cannot be negative" }
        if (bytes < UNIT) return "$bytes ${UNITS[0]}"
        var value = bytes.toDouble()
        var index = 0
        while (value >= UNIT && index < UNITS.lastIndex) {
            value /= UNIT
            index++
        }
        var rounded = roundTenths(value)
        if (rounded >= UNIT && index < UNITS.lastIndex) {
            rounded = roundTenths(rounded / UNIT)
            index++
        }
        return String.format(Locale.ROOT, "%.1f %s", rounded, UNITS[index])
    }

    fun grouped(bytes: Long): String = String.format(Locale.ROOT, "%,d", bytes)

    fun describe(bytes: Long): String {
        val key = if (bytes == 1L) "output.size.summary.one" else "output.size.summary"
        return Messages.text(key, human(bytes), grouped(bytes))
    }

    fun describe(bytes: Int): String = describe(bytes.toLong())

    private fun roundTenths(value: Double): Double = (value * TENTHS).roundToLong() / TENTHS
}
