package com.sk.devutils.packaging.model

import com.sk.devutils.packaging.model.LauncherVerifier.LaunchResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LauncherVerifierTest {

    private val command = listOf("/img/bin/Dev Utils", "--smoke-test")

    @Test
    fun `launchers come from the app image layout, console launcher for the windows version check`() {
        assertEquals("Dev Utils.exe", LauncherVerifier.smokeTestLauncher("Dev Utils", OsFamily.WINDOWS))
        assertEquals("bin/Dev Utils", LauncherVerifier.smokeTestLauncher("Dev Utils", OsFamily.LINUX))
        assertEquals("Contents/MacOS/Dev Utils", LauncherVerifier.smokeTestLauncher("Dev Utils", OsFamily.MACOS))
        assertEquals("dev-utils-console.exe", LauncherVerifier.versionLauncher("Dev Utils", "dev-utils-console", OsFamily.WINDOWS))
        assertEquals("bin/Dev Utils", LauncherVerifier.versionLauncher("Dev Utils", "dev-utils-console", OsFamily.LINUX))
        assertEquals(listOf("x", "--version"), LauncherVerifier.versionCommand("x"))
    }

    @Test
    fun `smoke test runs under xvfb-run only on linux without a display`() {
        assertEquals(listOf("xvfb-run", "-a", "L", "--smoke-test"), LauncherVerifier.smokeTestCommand("L", OsFamily.LINUX, null))
        assertEquals(listOf("xvfb-run", "-a", "L", "--smoke-test"), LauncherVerifier.smokeTestCommand("L", OsFamily.LINUX, " "))
        assertEquals(listOf("L", "--smoke-test"), LauncherVerifier.smokeTestCommand("L", OsFamily.LINUX, ":0"))
        assertEquals(listOf("L", "--smoke-test"), LauncherVerifier.smokeTestCommand("L", OsFamily.WINDOWS, null))
        assertEquals(listOf("L", "--smoke-test"), LauncherVerifier.smokeTestCommand("L", OsFamily.MACOS, null))
        assertTrue("sudo apt-get install xvfb" in LauncherVerifier.xvfbMissingMessage())
    }

    @Test
    fun `smoke test passes on exit code 0 and reports the exit code and stderr otherwise`() {
        assertNull(LauncherVerifier.smokeTestFailure(command, LaunchResult.Exited(0, "", ""), 90))
        val message = LauncherVerifier.smokeTestFailure(command, LaunchResult.Exited(3, "", "step: configuration store\ncause: locked"), 90)!!
        assertTrue("exited with code 3" in message, message)
        assertTrue("'/img/bin/Dev Utils' --smoke-test" in message, message)
        assertTrue("step: configuration store" in message && "cause: locked" in message, message)
    }

    @Test
    fun `a run that does not exit in time is reported as a timeout`() {
        val message = LauncherVerifier.smokeTestFailure(command, LaunchResult.TimedOut("", ""), 90)!!
        assertTrue(message.startsWith("Smoke test timed out") && "within 90 seconds" in message && "stopped" in message, message)
    }

    @Test
    fun `version line must start with the full app version`() {
        val version = listOf("c", "--version")
        val line = "Dev Utils 1.2.0-rc.1 (Java 25.0.5+8-LTS, Windows 11 amd64)\n"
        assertNull(LauncherVerifier.versionFailure(version, LaunchResult.Exited(0, "\r\n$line", ""), "1.2.0-rc.1", 90))

        val mismatch = LauncherVerifier.versionFailure(version, LaunchResult.Exited(0, line, ""), "1.2.0", 90)!!
        assertTrue("expected a line starting with 'Dev Utils 1.2.0 ('" in mismatch && "printed 'Dev Utils 1.2.0-rc.1" in mismatch, mismatch)

        assertTrue("exited with code 1" in LauncherVerifier.versionFailure(version, LaunchResult.Exited(1, line, ""), "1.2.0-rc.1", 90)!!)
        assertTrue("timed out" in LauncherVerifier.versionFailure(version, LaunchResult.TimedOut("", ""), "1.2.0-rc.1", 90)!!)
    }
}
