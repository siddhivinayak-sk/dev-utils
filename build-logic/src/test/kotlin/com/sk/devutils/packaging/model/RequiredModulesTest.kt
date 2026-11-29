package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class RequiredModulesTest {

    @Test
    fun `load returns the declared Required_Module_Set in order`() {
        assertEquals(
            listOf(
                "java.desktop", "java.sql", "java.naming", "java.logging", "java.xml",
                "java.xml.crypto", "java.security.jgss", "java.prefs", "java.management",
                "java.net.http", "java.compiler", "jdk.jfr", "jdk.crypto.ec", "jdk.crypto.cryptoki", "jdk.localedata",
                "jdk.charsets", "jdk.zipfs", "jdk.httpserver", "jdk.unsupported",
                "jdk.unsupported.desktop", "jdk.security.auth",
            ),
            RequiredModules.load(),
        )
    }

    @Test
    fun `parse ignores blank lines, comments, and surrounding whitespace`() {
        val text = "# header\r\n\r\n  java.sql  \r\n   \r\njava.xml # trailing comment\n#java.prefs\n"

        assertEquals(listOf("java.sql", "java.xml"), RequiredModules.parse(text))
    }

    @Test
    fun `parse rejects a duplicate module and names both lines`() {
        val text = "java.sql\n# comment\njava.xml\n java.sql\n"

        val error = assertThrows<IllegalArgumentException> { RequiredModules.parse(text, "test.txt") }

        val message = error.message.orEmpty()
        assertTrue(message.contains("'java.sql'"), message)
        assertTrue(message.contains("test.txt"), message)
        assertTrue(message.contains("line 4") && message.contains("line 1"), message)
    }

    @Test
    fun `parse of an empty declaration returns an empty list`() {
        assertEquals(emptyList<String>(), RequiredModules.parse("\n# only comments\n"))
    }
}
