package com.sk.devutils.app

import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StaleNativeLibrariesTest {

    @Test
    fun `only old extracted native libraries are removed`() {
        val directory = createTempDirectory("devutils-stale")
        val now = Instant.now()
        val old = directory.resolve("libduckdb_java123.so").also { it.writeText("old") }
        val recent = directory.resolve("libduckdb_java456.so").also { it.writeText("recent") }
        val other = directory.resolve("somethingelse.so").also { it.writeText("other") }
        Files.setLastModifiedTime(old, FileTime.from(now.minus(Duration.ofHours(1))))
        Files.setLastModifiedTime(other, FileTime.from(now.minus(Duration.ofHours(1))))

        val removed = StaleNativeLibraries.cleanUp(directory, now)

        assertEquals(1, removed)
        assertFalse(old.exists())
        assertTrue(recent.exists())
        assertTrue(other.exists())
    }

    @Test
    fun `a missing directory removes nothing`() {
        val missing = createTempDirectory("devutils-stale").resolve("absent")
        assertEquals(0, StaleNativeLibraries.cleanUp(missing))
    }
}
