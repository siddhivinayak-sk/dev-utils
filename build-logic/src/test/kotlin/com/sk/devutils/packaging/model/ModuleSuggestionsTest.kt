package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ModuleSuggestionsTest {

    @Test
    fun `parseJdepsOutput splits the comma-separated module line`() {
        assertEquals(
            listOf("java.base", "java.desktop", "jdk.unsupported"),
            ModuleSuggestions.parseJdepsOutput("java.base,java.desktop,jdk.unsupported\r\n"),
        )
    }

    @Test
    fun `parseJdepsOutput skips warning lines and takes the last module line`() {
        val stdout = "Warning: split package: org.foo found in a.jar and b.jar\n\njava.base,java.sql\n"

        assertEquals(listOf("java.base", "java.sql"), ModuleSuggestions.parseJdepsOutput(stdout))
    }

    @Test
    fun `parseJdepsOutput accepts a single module`() {
        assertEquals(listOf("java.base"), ModuleSuggestions.parseJdepsOutput("java.base"))
    }

    @Test
    fun `parseJdepsOutput fails when no module list is printed`() {
        val error = assertThrows<IllegalArgumentException> { ModuleSuggestions.parseJdepsOutput("Error: something broke\n") }

        assertTrue("something broke" in error.message.orEmpty(), error.message)
    }

    @Test
    fun `compare reports detected modules missing from the required set and required modules not detected`() {
        val suggestion = ModuleSuggestions.compare(
            detected = listOf("java.base", "java.desktop", "java.sql", "jdk.jfr"),
            required = listOf("java.desktop", "java.sql", "jdk.localedata", "jdk.charsets"),
        )

        // java.base is implicit in every jlink image, so it is never reported as missing.
        assertEquals(listOf("jdk.jfr"), suggestion.missingFromRequired)
        assertEquals(listOf("jdk.localedata", "jdk.charsets"), suggestion.notDetected)
        assertFalse(suggestion.isCovered)
    }

    @Test
    fun `compare of identical sets has no differences`() {
        val suggestion = ModuleSuggestions.compare(listOf("java.sql", "java.xml"), listOf("java.xml", "java.sql"))

        assertTrue(suggestion.isCovered)
        assertEquals(emptyList<String>(), suggestion.notDetected)
    }

    @Test
    fun `undetectedReason explains service and provider modules`() {
        listOf("jdk.localedata", "jdk.charsets", "jdk.crypto.ec", "jdk.crypto.cryptoki", "jdk.zipfs")
            .forEach { assertNotNull(ModuleSuggestions.undetectedReason(it), it) }
        assertNull(ModuleSuggestions.undetectedReason("java.desktop"))
    }

    @Test
    fun `report highlights missing modules and annotates undetected ones`() {
        val lines = ModuleSuggestions.report(
            ModuleSuggestions.compare(listOf("java.desktop", "jdk.jfr"), listOf("java.desktop", "jdk.localedata")),
        )

        assertTrue(lines.any { it.startsWith("WARNING") }, lines.joinToString("\n"))
        assertTrue("  + jdk.jfr" in lines, lines.joinToString("\n"))
        assertTrue(lines.any { it.startsWith("  = jdk.localedata - ") }, lines.joinToString("\n"))
    }
}
