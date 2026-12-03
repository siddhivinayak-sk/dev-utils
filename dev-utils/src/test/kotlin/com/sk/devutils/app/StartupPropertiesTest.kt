package com.sk.devutils.app

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StartupPropertiesTest {

    private val key = "slf4j.internal.verbosity"
    private var saved: String? = null

    @BeforeTest
    fun remember() {
        saved = System.getProperty(key)
        System.clearProperty(key)
    }

    @AfterTest
    fun restore() {
        if (saved == null) System.clearProperty(key) else System.setProperty(key, saved)
    }

    @Test
    fun `logging provider warnings are silenced on every platform`() {
        StartupProperties.apply("Windows 11")
        assertEquals("ERROR", System.getProperty(key))
        assertNull(System.getProperty("apple.laf.useScreenMenuBar"))
    }

    @Test
    fun `an explicit verbosity is kept`() {
        System.setProperty(key, "INFO")
        StartupProperties.apply("Linux")
        assertEquals("INFO", System.getProperty(key))
    }
}
