package com.sk.devutils.packaging.functional

import org.gradle.testkit.runner.GradleRunner
import java.io.File

/**
 * A minimal synthetic Gradle project for the TestKit functional tests: `java` (optionally `com.gradleup.shadow`
 * and a JUnit test), the `devutils.packaging` plugin under test (optional), a tiny `Main` class, and a
 * `gradle.properties` with App_Version, the toolchain version, Package_Metadata, and `duckdbVersion`.
 *
 * The fixture build runs in a TestKit daemon on the JVM of the test (JDK 25, because `build-logic` uses the
 * Java 25 toolchain). TestKit uses its own Gradle user home, so the toolchain is pinned to that JVM with
 * `org.gradle.java.installations.paths` and auto-detection and auto-download are switched off; the packaging
 * plugin's `launcherFor { languageVersion = 25 }` then resolves without network access or `~/.gradle/jdks`.
 */
class FixtureProject private constructor(val dir: File) {

    /** A runner for this fixture with the plugin-under-test classpath and [arguments]. */
    fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(dir)
            .withTestKitDir(testKitDir)
            .withPluginClasspath()
            .withArguments(arguments.toList() + "--stacktrace")

    fun file(path: String): File = dir.resolve(path)

    companion object {
        const val PROJECT_NAME = "fixture-app"
        const val APP_VERSION = "1.0.0"

        private fun requiredProperty(name: String): String =
            requireNotNull(System.getProperty(name)) { "System property '$name' is not set; run the functionalTest task" }

        private val projectsDir: File get() = File(requiredProperty("functionalTest.projectsDir"))

        /** Shared TestKit Gradle user home, so downloaded fixture dependencies are reused between runs. */
        private val testKitDir: File get() = projectsDir.resolveSibling("functional-test-kit")

        val shadowVersion: String get() = requiredProperty("functionalTest.shadowVersion")
        val junitVersion: String get() = requiredProperty("functionalTest.junitVersion")
        val duckdbVersion: String get() = requiredProperty("functionalTest.duckdbVersion")
        val jdkToolchainVersion: String get() = requiredProperty("functionalTest.jdkToolchainVersion")

        /**
         * Creates (or recreates) the fixture in `build/functional-test-projects/<name>`. The directory is reused
         * instead of a JUnit temp directory because TestKit daemons can keep files open on Windows.
         */
        fun create(
            name: String,
            applyPackaging: Boolean = true,
            applyShadow: Boolean = false,
            withJUnitTest: Boolean = false,
        ): FixtureProject {
            check(Runtime.version().feature().toString() == jdkToolchainVersion) {
                "The functional tests must run on JDK $jdkToolchainVersion (found ${Runtime.version()})"
            }
            val dir = projectsDir.resolve(name)
            dir.deleteRecursively()
            dir.mkdirs()
            val fixture = FixtureProject(dir)
            fixture.file("settings.gradle.kts").writeText(settingsScript())
            fixture.file("build.gradle.kts").writeText(buildScript(applyPackaging, applyShadow, withJUnitTest))
            fixture.file("gradle.properties").writeText(gradleProperties())
            fixture.file("src/main/java/fixture/Main.java").apply { parentFile.mkdirs() }.writeText(MAIN_SOURCE)
            fixture.file("src/main/resources/fixture/message.properties").apply { parentFile.mkdirs() }
                .writeText("greeting=hello\n")
            if (withJUnitTest) {
                fixture.file("src/test/java/fixture/MainTest.java").apply { parentFile.mkdirs() }.writeText(TEST_SOURCE)
            }
            return fixture
        }

        private fun settingsScript() = """
            pluginManagement {
                repositories {
                    gradlePluginPortal()
                }
            }
            dependencyResolutionManagement {
                repositories {
                    mavenCentral()
                }
            }
            rootProject.name = "$PROJECT_NAME"
        """.trimIndent() + "\n"

        private fun buildScript(applyPackaging: Boolean, applyShadow: Boolean, withJUnitTest: Boolean): String = buildString {
            appendLine("plugins {")
            appendLine("    java")
            if (applyShadow) appendLine("    id(\"com.gradleup.shadow\") version \"$shadowVersion\"")
            if (applyPackaging) appendLine("    id(\"devutils.packaging\")")
            appendLine("}")
            if (withJUnitTest) {
                appendLine(
                    """
                    dependencies {
                        testImplementation("org.junit.jupiter:junit-jupiter:$junitVersion")
                        testRuntimeOnly("org.junit.platform:junit-platform-launcher")
                    }
                    tasks.test {
                        useJUnitPlatform()
                    }
                    """.trimIndent(),
                )
            }
            appendLine(
                """
                tasks.jar {
                    manifest {
                        attributes(mapOf("Main-Class" to "fixture.Main"))
                    }
                }
                """.trimIndent(),
            )
        }

        private fun gradleProperties(): String {
            val javaHome = File(System.getProperty("java.home")).absolutePath.replace('\\', '/')
            return """
                appVersion=$APP_VERSION
                jdkToolchainVersion=$jdkToolchainVersion
                duckdbVersion=$duckdbVersion
                jpackageAppName=Fixture App
                jpackageVendor=Fixture Vendor
                jpackageCopyright=Copyright 2026 Fixture Vendor
                jpackageDescription=Fixture application for the packaging functional tests
                jpackageMacBundleId=com.example.fixture
                jpackageWinUpgradeUuid=00000000-0000-4000-8000-000000000001
                jpackageLinuxPackageName=fixture-app
                jpackageHomepage=https://example.com/fixture
                jpackageLicense=Proprietary
                jpackageJavaOptions=--enable-native-access=ALL-UNNAMED
                wixCliVersion=5.0.2
                org.gradle.java.installations.auto-detect=false
                org.gradle.java.installations.auto-download=false
                org.gradle.java.installations.paths=$javaHome
            """.trimIndent() + "\n"
        }

        private val MAIN_SOURCE = """
            package fixture;

            public final class Main {
                public static String greeting() {
                    return "hello";
                }

                public static void main(String[] args) {
                    System.out.println(greeting());
                }
            }
        """.trimIndent() + "\n"

        private val TEST_SOURCE = """
            package fixture;

            import static org.junit.jupiter.api.Assertions.assertEquals;

            import org.junit.jupiter.api.Test;

            class MainTest {
                @Test
                void greets() {
                    assertEquals("hello", Main.greeting());
                }
            }
        """.trimIndent() + "\n"
    }
}

/** [output] with Windows line endings normalised, for substring assertions. */
val org.gradle.testkit.runner.BuildResult.normalizedOutput: String get() = output.replace("\r\n", "\n")
