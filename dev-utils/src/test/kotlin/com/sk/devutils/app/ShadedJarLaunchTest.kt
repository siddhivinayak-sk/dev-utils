package com.sk.devutils.app

import com.sk.cryptoutils.persist.store.StorageDirectory
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.fail
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir

/**
 * Launches the shaded JAR in a child process with `--version` and `--smoke-test` (Requirements 7.8, 14.3).
 *
 * Opt-in: runs only when the system property [JAR_PROPERTY] names the JAR, which the `:dev-utils:shadedJarLaunchTest`
 * task sets after building `shadowJar`. The regular `test` task skips it, so `build` and `test` are unchanged.
 */
class ShadedJarLaunchTest {

    @TempDir
    lateinit var workDirectory: Path

    @Test
    fun `isolated gateway helper launches from shaded jar and reports headless failure privately`() {
        val jar = shadedJar()
        val cookieHandler = java.net.CookieHandler.getDefault()
        val profile = Files.createDirectory(workDirectory.resolve("gateway-profile"))
        val process = ProcessBuilder(javaExecutable().toString(), NATIVE_ACCESS, "-Djava.awt.headless=true",
            "-cp", jar.toString(), "com.sk.devutils.util.http.oauth.GatewayLoginBrowser",
            "https://gateway.example/auth/.well-known/openid-configuration", profile.toString())
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            assertTrue(process.waitFor(VERSION_TIMEOUT_SECONDS, TimeUnit.SECONDS), "Gateway helper did not exit.")
            assertEquals(0, process.exitValue())
            val result = com.sk.devutils.util.http.HttpModelJson.mapper.readTree(process.inputStream.readNBytes(64 * 1024))
            assertFalse(result.path("ok").asBoolean())
            assertEquals("gateway_browser_failed", result.path("error").asText())
            assertFalse(result.has("cookies"))
            assertSame(cookieHandler, java.net.CookieHandler.getDefault())
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor(KILL_WAIT_SECONDS, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `version option prints the single version line and exits 0`() {
        val expectedVersion = System.getProperty(VERSION_PROPERTY)
        val jar = shadedJar()

        val result = launch(jar, "--version", timeoutSeconds = VERSION_TIMEOUT_SECONDS)

        assertEquals(0, result.exitCode, "stderr: ${result.stderr}")
        val line = result.stdout.removeSuffix("\n").removeSuffix("\r")
        assertTrue(line.none { it == '\n' || it == '\r' }, "expected one line, got: ${result.stdout}")
        if (expectedVersion != null) {
            val expected = VersionLine.render(
                appVersion = expectedVersion,
                runtimeVersion = Runtime.version().toString(),
                osName = System.getProperty("os.name"),
                osArch = System.getProperty("os.arch")
            )
            assertEquals(expected, line)
        } else {
            assertTrue(line.startsWith("Dev Utils "), "unexpected version line: $line")
        }
    }

    @Test
    fun `smoke test option exits 0 with the data directory override`() {
        val jar = shadedJar()
        val dataDirectory = workDirectory.resolve("data")

        val result = launch(
            jar,
            "--smoke-test",
            timeoutSeconds = SMOKE_TIMEOUT_SECONDS,
            environment = mapOf(SmokeTest.DATA_DIR_ENV to dataDirectory.toString())
        )

        assertEquals(0, result.exitCode, "stderr: ${result.stderr}")
        val location = StorageDirectory.locationIn(dataDirectory)
        assertTrue(Files.exists(location.databaseFile), "store not created in ${location.directory}")
    }

    private fun shadedJar(): Path {
        val value = System.getProperty(JAR_PROPERTY)
        assumeTrue(!value.isNullOrBlank(), "Set -D$JAR_PROPERTY or run :dev-utils:shadedJarLaunchTest")
        val jar = Path.of(value)
        assertTrue(Files.isRegularFile(jar), "Shaded JAR not found: $jar")
        return jar
    }

    private fun launch(
        jar: Path,
        option: String,
        timeoutSeconds: Long,
        environment: Map<String, String> = emptyMap()
    ): LaunchResult {
        val stdout = workDirectory.resolve("$option.out")
        val stderr = workDirectory.resolve("$option.err")
        val builder = ProcessBuilder(javaExecutable().toString(), NATIVE_ACCESS, "-jar", jar.toString(), option)
            .directory(workDirectory.toFile())
            .redirectOutput(stdout.toFile())
            .redirectError(stderr.toFile())
        builder.environment().putAll(environment)
        val process = builder.start()
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly().waitFor(KILL_WAIT_SECONDS, TimeUnit.SECONDS)
            fail("$option did not exit within $timeoutSeconds seconds; stderr: ${Files.readString(stderr)}")
        }
        return LaunchResult(process.exitValue(), Files.readString(stdout), Files.readString(stderr))
    }

    private fun javaExecutable(): Path {
        val name = if (System.getProperty("os.name").orEmpty().startsWith("Windows")) "java.exe" else "java"
        return Path.of(System.getProperty("java.home"), "bin", name)
    }

    private data class LaunchResult(val exitCode: Int, val stdout: String, val stderr: String)

    companion object {
        const val JAR_PROPERTY: String = "devutils.shadedJar"
        const val VERSION_PROPERTY: String = "devutils.expectedVersion"
        private const val NATIVE_ACCESS = "--enable-native-access=ALL-UNNAMED"
        private const val VERSION_TIMEOUT_SECONDS = 30L
        private const val SMOKE_TIMEOUT_SECONDS = 90L
        private const val KILL_WAIT_SECONDS = 10L
    }
}
