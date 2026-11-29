package com.sk.devutils.packaging.functional

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Requirement 10.5: applying `devutils.packaging` leaves `build`, `test`, `check`, and `shadowJar` unchanged.
 *
 * Two identical fixtures with `java`, `com.gradleup.shadow`, and a JUnit test, one with and one without the
 * plugin, run `build shadowJar`. The executed task sets must be equal (so no packaging task joins the lifecycle),
 * the `jar` and `shadowJar` archives must hold the same entries with the same CRCs, and the test results must list
 * the same test cases.
 */
class UnchangedBuildOutputsFunctionalTest {

    private val packagingTasks = listOf(
        "checkPackagingEnvironment", "jlinkRuntime", "generateIconSet", "prepareAppClasspath", "suggestModules",
        "appImage", "verifyPackage", "portableArchive", "nativeInstallers", "checksums", "packageAll",
    )

    @Test
    fun `build, test, check, and shadowJar produce the same outputs with the plugin applied`() {
        val without = FixtureProject.create("outputs-without-packaging", applyPackaging = false, applyShadow = true, withJUnitTest = true)
        val with = FixtureProject.create("outputs-with-packaging", applyPackaging = true, applyShadow = true, withJUnitTest = true)

        val withoutResult = without.runner("build", "shadowJar").build()
        val withResult = with.runner("build", "shadowJar").build()

        assertEquals(executedTasks(withoutResult), executedTasks(withResult))
        listOf(":build", ":check", ":test", ":jar", ":shadowJar").forEach { path ->
            assertEquals(TaskOutcome.SUCCESS, withResult.task(path)?.outcome, "$path in\n${withResult.output}")
        }
        packagingTasks.forEach { name ->
            assertEquals(null, withResult.task(":$name"), "packaging task :$name ran during build")
        }

        val withoutArchives = archives(without)
        val withArchives = archives(with)
        assertEquals(setOf("${FixtureProject.PROJECT_NAME}.jar", "${FixtureProject.PROJECT_NAME}-all.jar"), withoutArchives.keys)
        assertEquals(withoutArchives.keys, withArchives.keys)
        withoutArchives.forEach { (name, jar) ->
            assertEquals(JarContents.fingerprint(jar), JarContents.fingerprint(withArchives.getValue(name)), name)
        }

        val testCases = testCases(without)
        assertTrue(testCases.isNotEmpty(), "no test results in ${without.dir}")
        assertEquals(testCases, testCases(with))
    }

    /** Executed task paths with their outcomes. */
    private fun executedTasks(result: BuildResult): Map<String, TaskOutcome> =
        result.tasks.associate { it.path to it.outcome }

    private fun archives(fixture: FixtureProject): Map<String, File> =
        fixture.file("build/libs").listFiles().orEmpty().filter { it.name.endsWith(".jar") }.associateBy { it.name }

    /** `classname#name` of every `<testcase>` in the JUnit XML results. */
    private fun testCases(fixture: FixtureProject): Set<String> =
        fixture.file("build/test-results/test").listFiles { file -> file.name.endsWith(".xml") }.orEmpty()
            .flatMap { xml ->
                TESTCASE.findAll(xml.readText()).map { "${it.groupValues[2]}#${it.groupValues[1]}" }.toList()
            }.toSet()

    private companion object {
        val TESTCASE = Regex("""<testcase name="([^"]+)" classname="([^"]+)"""")
    }
}
