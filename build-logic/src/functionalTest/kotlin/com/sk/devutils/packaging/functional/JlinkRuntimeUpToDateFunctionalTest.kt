package com.sk.devutils.packaging.functional

import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Requirement 10.4: a packaging task run twice without input changes is up to date, with the configuration cache. */
class JlinkRuntimeUpToDateFunctionalTest {

    @Test
    fun `jlinkRuntime is up to date on the second run with the configuration cache`() {
        val fixture = FixtureProject.create("jlink-up-to-date")

        val first = fixture.runner("jlinkRuntime", "--configuration-cache").build()
        assertEquals(TaskOutcome.SUCCESS, first.task(":jlinkRuntime")?.outcome, first.output)
        assertTrue("Configuration cache entry stored" in first.normalizedOutput, first.output)
        val release = fixture.file("build/runtime/release")
        assertTrue(release.isFile, "jlink wrote no $release")
        assertTrue("java.desktop" in release.readText(), release.readText())

        val second = fixture.runner("jlinkRuntime", "--configuration-cache").build()
        assertTrue("Reusing configuration cache" in second.normalizedOutput, second.output)
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(":jlinkRuntime")?.outcome, second.output)
    }
}
