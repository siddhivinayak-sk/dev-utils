package com.sk.devutils.ui.settings

import com.sk.devutils.i18n.Messages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceInfoTest {
    @Test
    fun `reports available runtime information without identity fields`() {
        val rows = DeviceInfo.collect().toMap()
        assertTrue(rows.getValue(Messages.text("device.row.processors")).toInt() > 0)
        assertTrue(rows.getValue(Messages.text("device.row.os")).isNotBlank())
        assertTrue(rows.getValue(Messages.text("device.row.javaVersion")).isNotBlank())
        assertTrue(rows.keys.none { it.contains("user", ignoreCase = true) || it.contains("host", ignoreCase = true) })
    }

    @Test
    fun `unsupported memory values are labeled`() {
        assertEquals(Messages.text("device.unavailable"), DeviceInfo.bytes(-1))
        assertEquals(Messages.text("device.unavailable"), DeviceInfo.bytes(null))
    }
}
