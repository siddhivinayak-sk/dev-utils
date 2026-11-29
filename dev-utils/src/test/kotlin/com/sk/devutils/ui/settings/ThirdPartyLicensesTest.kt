package com.sk.devutils.ui.settings

import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThirdPartyLicensesTest {

    private val libraries = ThirdPartyLicenses.load()

    @Test
    fun bundledListNamesEveryLibraryWithALicense() {
        assertTrue(libraries.size >= REQUIRED_NAMES.size)
        assertTrue(libraries.all { it.name.isNotBlank() && it.license.isNotBlank() && it.url.startsWith("https://") })
        assertEquals(libraries.size, libraries.map { it.name }.toSet().size)
        REQUIRED_NAMES.forEach { required ->
            assertTrue(libraries.any { it.name.contains(required, ignoreCase = true) }, "missing $required")
        }
    }

    @Test
    fun everyListedLibraryIsOnTheRuntimeClasspath() {
        val missing = libraries.filterNot { ThirdPartyLicenses.isPresent(it) }.map { it.name }
        assertEquals(emptyList(), missing)
    }

    @Test
    fun keyLicensesMatchTheirProjects() {
        val expected = mapOf(
            "FlatLaf and FlatLaf Extras" to "Apache License 2.0",
            "RSyntaxTextArea" to "BSD 3-Clause License",
            "flexmark-java" to "BSD 2-Clause License",
            "sql-formatter" to "MIT License",
            "DuckDB JDBC Driver" to "MIT License",
            "TwelveMonkeys ImageIO" to "BSD 3-Clause License"
        )
        expected.forEach { (name, license) -> assertEquals(license, libraries.first { it.name == name }.license) }
    }

    @Test
    fun parseOrdersByIndexAndSkipsIncompleteEntries() {
        val properties = Properties().apply {
            setProperty("library.10.name", "Second")
            setProperty("library.10.license", "MIT License")
            setProperty("library.2.name", "First")
            setProperty("library.2.license", "Apache License 2.0")
            setProperty("library.2.url", "https://example.org")
            setProperty("library.3.name", "No license")
            setProperty("library.x.name", "Bad index")
        }
        val parsed = ThirdPartyLicenses.parse(properties)
        assertEquals(listOf("First", "Second"), parsed.map { it.name })
        assertEquals("https://example.org", parsed.first().url)
        assertNull(parsed.last().probeClass)
    }

    @Test
    fun versionResolvesFromMavenMetadataOrIsAbsent() {
        val jsoup = libraries.first { it.name == "jsoup" }
        assertNotNull(ThirdPartyLicenses.versionOf(jsoup))
        val unknown = ThirdPartyLibrary("Unknown", "MIT License", "", "no.such.Type", "no.such:artifact")
        assertNull(ThirdPartyLicenses.versionOf(unknown))
    }

    private companion object {
        val REQUIRED_NAMES = listOf(
            "FlatLaf",
            "RSyntaxTextArea",
            "RSTAUI",
            "java-diff-utils",
            "flexmark",
            "cron-utils",
            "sql-formatter",
            "json-schema-validator",
            "JsonPath",
            "webp-imageio",
            "TwelveMonkeys",
            "Bouncy Castle",
            "Nimbus",
            "Tink",
            "DuckDB",
            "Jackson"
        )
    }
}
