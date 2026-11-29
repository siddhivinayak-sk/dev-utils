package com.sk.devutils.ui.tab

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ByteSizesTest {
    @Test
    fun describesSizesInBinaryUnitsWithGroupedByteCounts() {
        assertEquals("0 B (0 bytes)", ByteSizes.describe(0))
        assertEquals("1 B (1 byte)", ByteSizes.describe(1))
        assertEquals("1023 B (1,023 bytes)", ByteSizes.describe(1023))
        assertEquals("1.0 KB (1,024 bytes)", ByteSizes.describe(1024))
        assertEquals("34.2 KB (35,021 bytes)", ByteSizes.describe(35_021))
        assertEquals("5.0 GB (5,368,709,120 bytes)", ByteSizes.describe(5L * 1024 * 1024 * 1024))
    }

    @Test
    fun roundingThatReachesTheNextUnitMovesToThatUnit() {
        assertEquals("1.5 KB", ByteSizes.human(1536))
        assertEquals("1.0 MB", ByteSizes.human(1024L * 1024 - 1))
        assertEquals("1.0 MB", ByteSizes.human(1024L * 1024))
    }

    @Test
    fun negativeSizesAreRejected() {
        assertFailsWith<IllegalArgumentException> { ByteSizes.human(-1) }
    }
}
