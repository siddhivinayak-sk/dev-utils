package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.OsFamily
import java.io.File

/**
 * The JDK tools of the packaging toolchain, located under `<javaHome>/bin` (Requirement 10.3).
 *
 * [javaHome] is the toolchain's `metadata.installationPath`, never the JVM running Gradle. Each accessor checks
 * the executable exists when it is first used, so a task only fails for the tools it actually runs.
 */
class ToolchainTools(val javaHome: File, private val hostOs: OsFamily) {

    val jlink: File get() = require("jlink")
    val jpackage: File get() = require("jpackage")
    val jdeps: File get() = require("jdeps")

    /** Path of the [tool] executable in the toolchain, with `.exe` on Windows. Does not check existence. */
    fun path(tool: String): File = javaHome.resolve("bin").resolve(if (hostOs == OsFamily.WINDOWS) "$tool.exe" else tool)

    /** Path of the [tool] executable, failing with the toolchain location when it is missing. */
    fun require(tool: String): File {
        val executable = path(tool)
        check(executable.isFile) {
            "'$tool' was not found at $executable. The Java toolchain at $javaHome must be a full JDK " +
                "that includes $tool (set jdkToolchainVersion in gradle.properties)."
        }
        return executable
    }
}
