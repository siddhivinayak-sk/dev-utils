package com.sk.devutils.ui.settings

import java.awt.HeadlessException
import java.io.IOException
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AboutLinksTest {

    @Test
    fun onlyWebAddressesBecomeLinks() {
        assertEquals(URI("https://github.com/o/r"), AboutLinks.toUri(" https://github.com/o/r "))
        assertEquals(URI("http://example.org/issues"), AboutLinks.toUri("http://example.org/issues"))
        assertNull(AboutLinks.toUri(null))
        assertNull(AboutLinks.toUri(""))
        assertNull(AboutLinks.toUri("file:///etc/passwd"))
        assertNull(AboutLinks.toUri("javascript:alert(1)"))
        assertNull(AboutLinks.toUri("https://"))
        assertNull(AboutLinks.toUri("not a url"))
    }

    @Test
    fun openPassesTheParsedAddressToTheBrowser() {
        val opened = mutableListOf<URI>()

        assertTrue(AboutLinks.open("https://github.com/o/r/issues") { opened += it })

        assertEquals(listOf(URI("https://github.com/o/r/issues")), opened)
    }

    @Test
    fun openDoesNotCallTheBrowserForInvalidAddresses() {
        var called = false

        assertFalse(AboutLinks.open("ftp://example.org") { called = true })

        assertFalse(called)
    }

    @Test
    fun openReportsFailureWhenTheBrowserIsUnavailable() {
        assertFalse(AboutLinks.open("https://example.org") { throw UnsupportedOperationException("no browse") })
        assertFalse(AboutLinks.open("https://example.org") { throw IOException("no handler") })
        assertFalse(AboutLinks.open("https://example.org") { throw HeadlessException() })
    }

    @Test
    fun copyHandsTheTextToTheClipboardAndReportsFailure() {
        val copied = mutableListOf<String>()

        assertTrue(AboutLinks.copy("https://example.org") { copied += it })
        assertFalse(AboutLinks.copy("https://example.org") { throw HeadlessException() })

        assertEquals(listOf("https://example.org"), copied)
    }

    @Test
    fun openOrCopyFallsBackToTheClipboardOnlyWhenTheBrowserFails() {
        val copied = mutableListOf<String>()

        assertTrue(AboutLinks.openOrCopy("https://example.org", { throw UnsupportedOperationException() }) { copied += it })
        assertEquals(listOf("https://example.org"), copied)

        assertTrue(AboutLinks.openOrCopy("https://example.org", { }) { copied += "unexpected" })
        assertEquals(listOf("https://example.org"), copied)
    }
}
