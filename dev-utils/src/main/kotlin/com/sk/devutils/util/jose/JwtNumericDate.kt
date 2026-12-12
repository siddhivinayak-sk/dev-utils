package com.sk.devutils.util.jose

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DateTimeException
import java.time.Instant

internal object JwtNumericDate {
    fun toInstant(value: BigDecimal): Instant? {
        if (value.signum() == 0) return Instant.EPOCH
        val magnitude = value.precision().toLong() - value.scale().toLong()
        if (magnitude > 18) return null
        if (magnitude <= -9) {
            return if (value.signum() > 0) Instant.EPOCH else Instant.ofEpochSecond(-1, 999_999_999)
        }
        return try {
            val seconds = value.setScale(0, RoundingMode.FLOOR)
            val nanos = value.subtract(seconds).movePointRight(9).setScale(0, RoundingMode.FLOOR)
            Instant.ofEpochSecond(seconds.longValueExact(), nanos.longValueExact())
        } catch (_: ArithmeticException) {
            null
        } catch (_: DateTimeException) {
            null
        }
    }
}
