package com.sk.devutils.packaging.functional

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Requirement 1.5 against the real `:dev-utils` build: the JARs in `dev-utils/build/jpackage-input` hold the same
 * classes and resources as the shaded JAR, except the DuckDB `libduckdb_java.so_*` entries (rules in
 * [ClasspathParity]).
 *
 * Building the real project inside TestKit would compile and resolve the whole application in a separate Gradle
 * user home, so the test reads the outputs of the real build instead. Produce them first with
 * `./gradlew :dev-utils:prepareAppClasspath :dev-utils:shadowJar`; the `functionalTest` task passes their paths
 * and tracks them as inputs. The test is skipped when they do not exist.
 */
class ClasspathParityFunctionalTest {

    @Test
    fun `jpackage input JARs hold the same classes and resources as the shaded JAR`() {
        val inputDir = File(System.getProperty("functionalTest.parity.inputDir").orEmpty())
        val shadedJar = File(System.getProperty("functionalTest.parity.shadedJar").orEmpty())
        assumeTrue(
            inputDir.isDirectory && shadedJar.isFile,
            "Skipped: run ./gradlew :dev-utils:prepareAppClasspath :dev-utils:shadowJar first ($inputDir, $shadedJar)",
        )
        val inputJars = inputDir.listFiles { file -> file.isFile && file.name.endsWith(".jar") }.orEmpty().sortedBy { it.name }
        assertTrue(inputJars.isNotEmpty(), "no JARs in $inputDir")

        val differences = ClasspathParity.differences(inputJars, shadedJar)

        assertTrue(differences.isEmpty(), differences.joinToString("\n"))
    }
}
