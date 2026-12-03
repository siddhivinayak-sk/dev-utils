package com.sk.devutils.app

import java.awt.HeadlessException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StartupSplashTest {

    @Test
    fun `close is a no-op when the application was launched without a splash`() {
        assertFalse(StartupSplash.close())
        assertFalse(StartupSplash.close())
    }

    @Test
    fun `close invokes the splash closer and reports it`() {
        var closed = 0

        assertTrue(StartupSplash.closeWith { { closed++ } })

        assertEquals(1, closed)
    }

    @Test
    fun `missing splash is not an error`() {
        assertFalse(StartupSplash.closeWith { null })
    }

    @Test
    fun `headless, unsupported and already closed splashes are ignored`() {
        assertFalse(StartupSplash.closeWith { throw HeadlessException() })
        assertFalse(StartupSplash.closeWith { throw UnsupportedOperationException() })
        assertFalse(StartupSplash.closeWith { { throw IllegalStateException("already closed") } })
    }
}
