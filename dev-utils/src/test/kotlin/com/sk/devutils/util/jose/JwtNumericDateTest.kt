package com.sk.devutils.util.jose

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JwtNumericDateTest {
    @Test
    fun `floors fractional seconds and safely handles extreme exponents`() {
        fun convert(value: String) = JwtNumericDate.toInstant(BigDecimal(value))
        assertEquals(Instant.parse("1969-12-31T23:59:59.999999999Z"), convert("-0.0000000001"))
        assertEquals(Instant.EPOCH, convert("0.0000000001"))
        assertEquals(Instant.parse("1969-12-31T23:59:58.999999999Z"), convert("-1.0000000001"))
        assertEquals(Instant.EPOCH, convert("1e-2147483647"))
        assertEquals(Instant.parse("1969-12-31T23:59:59.999999999Z"), convert("-1e-2147483647"))
        assertNull(convert("1e2147483647"))
    }
}
