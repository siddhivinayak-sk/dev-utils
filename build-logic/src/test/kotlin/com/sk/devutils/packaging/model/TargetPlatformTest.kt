package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TargetPlatformTest {

    @Test
    fun `detect maps real JVM os values to targets`() {
        assertEquals(TargetPlatform.WINDOWS_X64, TargetPlatform.detect("Windows 11", "amd64"))
        assertEquals(TargetPlatform.WINDOWS_X64, TargetPlatform.detect("Windows Server 2025", "amd64"))
        assertEquals(TargetPlatform.MACOS_X64, TargetPlatform.detect("Mac OS X", "x86_64"))
        assertEquals(TargetPlatform.MACOS_ARM64, TargetPlatform.detect("Mac OS X", "aarch64"))
        assertEquals(TargetPlatform.LINUX_X64, TargetPlatform.detect("Linux", "amd64"))
        assertEquals(TargetPlatform.LINUX_ARM64, TargetPlatform.detect("LINUX", "ARM64"))
    }

    @Test
    fun `detect returns null for unsupported hosts`() {
        assertNull(TargetPlatform.detect("Windows 11", "aarch64"))
        assertNull(TargetPlatform.detect("Linux", "x86"))
        assertNull(TargetPlatform.detect("FreeBSD", "amd64"))
        assertNull(TargetPlatform.detect("", ""))
    }

    @Test
    fun `parse is the inverse of token and classifiers cover every target`() {
        TargetPlatform.entries.forEach { assertEquals(it, TargetPlatform.parse(it.token)) }
        assertNull(TargetPlatform.parse("windows-arm64"))
        assertEquals(
            listOf("windows_amd64", "macos_amd64", "macos_arm64", "linux_amd64", "linux_arm64"),
            TargetPlatform.entries.map { TargetPlatform.duckdbClassifier.getValue(it) },
        )
    }

    @Test
    fun `unsupported host message names host and lists all targets`() {
        val message = TargetPlatform.unsupportedHostMessage("Windows 11", "aarch64")
        assertTrue("Windows 11" in message && "aarch64" in message, message)
        TargetPlatform.entries.forEach { assertTrue(it.token in message, message) }
    }
}
