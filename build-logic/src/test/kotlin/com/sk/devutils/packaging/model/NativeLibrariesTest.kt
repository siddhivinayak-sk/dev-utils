package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NativeLibrariesTest {

    @Test
    fun `webp-imageio native directories follow the verified JAR layout`() {
        assertEquals(
            mapOf(
                TargetPlatform.WINDOWS_X64 to "native/Windows/x86_64/",
                TargetPlatform.MACOS_X64 to "native/Mac/x86_64/",
                TargetPlatform.MACOS_ARM64 to "native/Mac/aarch64/",
                TargetPlatform.LINUX_X64 to "native/Linux/x86_64/",
                TargetPlatform.LINUX_ARM64 to "native/Linux/aarch64/",
            ),
            TargetPlatform.entries.associateWith(NativeLibraries::webpImageioNativeDirectory),
        )
    }

    @Test
    fun `webp-imageio native check needs a file under the host directory`() {
        val entries = listOf("native/", "native/Windows/", "native/Windows/x86/webp-imageio.dll", "native/Windows/x86_64/")
        assertFalse(NativeLibraries.hasWebpImageioNative(entries, TargetPlatform.WINDOWS_X64))
        assertTrue(
            NativeLibraries.hasWebpImageioNative(entries + "native/Windows/x86_64/webp-imageio.dll", TargetPlatform.WINDOWS_X64),
        )
        assertFalse(
            NativeLibraries.hasWebpImageioNative(listOf("native/Linux/x86_64/libwebp-imageio.so"), TargetPlatform.LINUX_ARM64),
        )
    }

    @Test
    fun `duckdb platform notation uses the classifier of the target`() {
        assertEquals("org.duckdb:duckdb_jdbc:2.0.1.0:windows_amd64",
            NativeLibraries.duckdbPlatformNotation("2.0.1.0", TargetPlatform.WINDOWS_X64))
        assertEquals("org.duckdb:duckdb_jdbc:2.0.1.0:macos_amd64",
            NativeLibraries.duckdbPlatformNotation("2.0.1.0", TargetPlatform.MACOS_X64))
    }

    @Test
    fun `missing native messages name the dependency, its version, and the target platform`() {
        val duckdb = NativeLibraries.duckdbPlatformJarMissingMessage("2.0.1.0", TargetPlatform.MACOS_X64, 0)
        listOf("org.duckdb:duckdb_jdbc", "2.0.1.0", "macos-x64", "org.duckdb:duckdb_jdbc:2.0.1.0:macos_amd64")
            .forEach { assertTrue(it in duckdb, duckdb) }

        val webp = NativeLibraries.webpImageioMissingMessage("0.9.0", TargetPlatform.LINUX_ARM64, "webp-imageio-0.9.0.jar")
        listOf("com.github.usefulness:webp-imageio", "0.9.0", "linux-arm64", "native/Linux/aarch64/")
            .forEach { assertTrue(it in webp, webp) }
    }

    @Test
    fun `module identity matches only the exact group and module`() {
        assertTrue(NativeLibraries.isDuckdb("org.duckdb", "duckdb_jdbc"))
        assertFalse(NativeLibraries.isDuckdb("org.duckdb", "duckdb_jdbc_extra"))
        assertTrue(NativeLibraries.isWebpImageio("com.github.usefulness", "webp-imageio"))
        assertFalse(NativeLibraries.isWebpImageio("com.twelvemonkeys.imageio", "imageio-webp"))
    }
}
