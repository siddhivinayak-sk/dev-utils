package com.sk.devutils.ui.settings

import com.sk.cryptoutils.app.VersionInfo
import com.sk.devutils.ui.shell.ApplicationVersionText
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AboutInfoTest {

    @Test
    fun aboutShowsTheStatusBarVersionRuntimeAndLibraries() {
        val info = AboutInfoFactory.create()
        assertEquals(ApplicationVersionText.format(VersionInfo.applicationVersion), info.versionLabel)
        assertTrue(info.javaRuntime.startsWith(Runtime.version().toString()))
        assertEquals(ThirdPartyLicenses.libraries.map { it.name }, info.libraries.map { it.name })
        assertTrue(info.libraries.all { it.license.isNotBlank() })
    }

    @Test
    fun versionLabelIsTheAppVersionAndRuntimeIsTheRunningJava() {
        val appVersion = bundledAppVersion()
        assertTrue(Regex("""\d+\.\d+\.\d+(-.+)?""").matches(appVersion), "unresolved App_Version: $appVersion")
        assertEquals(appVersion, VersionInfo.applicationVersion)

        val info = AboutInfoFactory.create()

        assertEquals("v$appVersion", info.versionLabel)
        assertEquals("v1.2.0-rc.1", ApplicationVersionText.format("1.2.0-rc.1"))
        val expectedRuntime = AboutInfoFactory.javaRuntime(
            Runtime.version().toString(),
            System.getProperty("java.vendor"),
            System.getProperty("java.vm.name")
        )
        assertEquals(expectedRuntime, info.javaRuntime)
        assertTrue(info.javaRuntime.startsWith("${Runtime.version().feature()}"))
    }

    @Test
    fun missingBuildTimestampIsReportedAsUnknown() {
        assertNull(AboutInfoFactory.buildDate(null))
        assertNull(AboutInfoFactory.buildDate("unknown"))
        assertNull(AboutInfoFactory.buildDate("\${buildTimestamp}"))
        assertNull(AboutInfoFactory.buildDate("  "))
        assertEquals("2026-11-27 09:30 UTC", AboutInfoFactory.buildDate("2026-11-27T09:30:15Z"))
        assertEquals("27 Nov 2026", AboutInfoFactory.buildDate(" 27 Nov 2026 "))
    }

    @Test
    fun runtimeAndOperatingSystemTextOmitMissingParts() {
        assertEquals("25+36 (Oracle Corporation, OpenJDK 64-Bit Server VM)",
            AboutInfoFactory.javaRuntime("25+36", "Oracle Corporation", "OpenJDK 64-Bit Server VM"))
        assertEquals("25", AboutInfoFactory.javaRuntime("25", " ", null))
        assertEquals("Windows 11 10.0 (amd64)", AboutInfoFactory.operatingSystem("Windows 11", "10.0", "amd64"))
        assertEquals("unknown", AboutInfoFactory.operatingSystem(null, null, null))
    }

    @Test
    fun authorAndRepositoryComeFromTheBuildGeneratedVersionProperties() {
        val bundled = Properties()
        val stream = assertNotNull(VersionInfo::class.java.getResourceAsStream("/version.properties"))
        stream.use { bundled.load(it) }

        val info = AboutInfoFactory.create()

        assertEquals(bundled.getProperty("author").trim(), info.author)
        assertEquals(bundled.getProperty("repositoryUrl").trim(), info.repositoryUrl)
        assertEquals(bundled.getProperty("issuesUrl").trim(), info.issuesUrl)
        assertNotNull(info.author)
        assertNotNull(AboutLinks.toUri(info.repositoryUrl))
        assertEquals("${info.repositoryUrl}/issues", info.issuesUrl)
    }

    @Test
    fun unrecordedAuthorAndLinksDefaultToNull() {
        assertNull(AboutInfoFactory.recordedValue(null))
        assertNull(AboutInfoFactory.recordedValue(" "))
        assertNull(AboutInfoFactory.recordedValue("unknown"))
        assertNull(AboutInfoFactory.recordedValue("\${appAuthor}"))
        assertEquals("Sandeep Kumar", AboutInfoFactory.recordedValue(" Sandeep Kumar "))
        assertNull(AboutInfo("v1", null, "25", "os", emptyList()).author)
    }

    /** The App_Version token the build writes into `version.properties` from `appVersion` in `gradle.properties`. */
    private fun bundledAppVersion(): String {
        val properties = Properties()
        val stream = assertNotNull(VersionInfo::class.java.getResourceAsStream("/version.properties"))
        stream.use { properties.load(it) }
        return assertNotNull(properties.getProperty("version")).trim()
    }
}
