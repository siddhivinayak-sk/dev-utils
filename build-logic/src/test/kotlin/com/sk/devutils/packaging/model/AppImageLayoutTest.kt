package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppImageLayoutTest {

    @Test
    fun `jpackage app image paths per os`() {
        assertEquals("app/Dev Utils.cfg", AppImageLayout.launcherConfigPath("Dev Utils", OsFamily.WINDOWS))
        assertEquals("lib/app/Dev Utils.cfg", AppImageLayout.launcherConfigPath("Dev Utils", OsFamily.LINUX))
        assertEquals("Contents/app/Dev Utils.cfg", AppImageLayout.launcherConfigPath("Dev Utils", OsFamily.MACOS))

        assertEquals("runtime/release", AppImageLayout.runtimeReleasePath(OsFamily.WINDOWS))
        assertEquals("lib/runtime/release", AppImageLayout.runtimeReleasePath(OsFamily.LINUX))
        assertEquals("Contents/runtime/Contents/Home/release", AppImageLayout.runtimeReleasePath(OsFamily.MACOS))

        assertEquals("legal", AppImageLayout.legalDirectory(OsFamily.WINDOWS))
        assertEquals("lib/legal", AppImageLayout.legalDirectory(OsFamily.LINUX))
        assertEquals("Contents/legal", AppImageLayout.legalDirectory(OsFamily.MACOS))

        assertEquals("lib/Dev Utils.png", AppImageLayout.iconPath("Dev Utils", OsFamily.LINUX))
        assertEquals("Contents/Resources/Dev Utils.icns", AppImageLayout.iconPath("Dev Utils", OsFamily.MACOS))

        assertEquals(listOf("Dev Utils", "dev-utils-console"), AppImageLayout.launcherNames("Dev Utils", "dev-utils-console", OsFamily.WINDOWS))
        assertEquals(listOf("Dev Utils"), AppImageLayout.launcherNames("Dev Utils", "dev-utils-console", OsFamily.MACOS))
    }

    @Test
    fun `portable archive layout uses the same runtime directory`() {
        OsFamily.entries.forEach { assertEquals(AppImageLayout.runtimeDirectory(it), PortableArchiveLayout.runtimeDirectory(it)) }
    }
}
