import java.util.Properties

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

// Included builds do not inherit the parent build's gradle.properties, so the shared
// versions are read from the single declaration in ../gradle.properties.
val parentProperties = Properties().apply {
    settingsDir.resolve("../gradle.properties").reader(Charsets.UTF_8).use { load(it) }
}

fun parentProperty(name: String): String =
    requireNotNull(parentProperties.getProperty(name)) {
        "Property '$name' is missing from ${settingsDir.resolve("../gradle.properties").normalize()}"
    }

dependencyResolutionManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") {
            version("jdkToolchain", parentProperty("jdkToolchainVersion"))
            version("kotest", parentProperty("kotestVersion"))
            version("junit", parentProperty("junitVersion"))
            // Used only by the functional tests (fixture projects and the real-project class-path parity check).
            version("shadow", parentProperty("shadowVersion"))
            version("duckdb", parentProperty("duckdbVersion"))
            version("app", parentProperty("appVersion"))
            library("kotest-property", "io.kotest", "kotest-property").versionRef("kotest")
            library("junit-jupiter", "org.junit.jupiter", "junit-jupiter").versionRef("junit")
            library("junit-platform-launcher", "org.junit.platform", "junit-platform-launcher").withoutVersion()
        }
    }
}

rootProject.name = "build-logic"
