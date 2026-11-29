package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.persist.store.ConfigurationStoreFactory
import com.sk.cryptoutils.persist.store.StorageDirectory
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.io.TempDir

/** `--smoke-test` mode (Requirements 14.3, 14.4). */
class SmokeTestTest {

    @TempDir
    lateinit var dataDirectory: Path

    private val stderrBytes = ByteArrayOutputStream()
    private val stderr = PrintStream(stderrBytes, true, Charsets.UTF_8)

    @AfterTest
    fun releaseLog() {
        AppLogger.shutdown()
    }

    @Test
    fun `successful run against the data directory override returns 0`() {
        val code = SmokeTestRunner(environment(), stderr).run()

        assumeFalse(
            code == StartupFailureKind.HEADLESS.exitCode && "HeadlessException" in stderrText(),
            "The look and feel cannot be installed without a display: ${stderrText()}"
        )
        assertEquals(SmokeTest.EXIT_SUCCESS, code, stderrText())
        assertEquals("", stderrText())
        val location = StorageDirectory.locationIn(dataDirectory)
        assertTrue(Files.exists(location.databaseFile), "store not created in ${location.directory}")
        assertTrue(Files.isDirectory(dataDirectory.resolve(DevUtilsBootstrap.LOGS_DIRECTORY)))
    }

    @Test
    fun `failing step prints the step and cause and returns its exit code`() {
        val ran = ArrayList<String>()
        val steps = listOf(
            SmokeStep("first") { ran.add("first") },
            SmokeStep("broken") { throw IllegalStateException("boom") },
            SmokeStep("after") { ran.add("after") }
        )

        val code = SmokeTestRunner(environment(), stderr, steps).run()

        assertEquals(SmokeTest.EXIT_STEP_FAILED, code)
        assertEquals("step=broken cause=java.lang.IllegalStateException: boom", stderrText().trim())
        assertEquals(listOf("first"), ran)
    }

    @Test
    fun `step failure with an explicit code returns that code`() {
        val steps = listOf(SmokeStep("store") { throw SmokeStepFailure(4, IllegalStateException("corrupt file")) })

        val code = SmokeTestRunner(environment(), stderr, steps).run()

        assertEquals(4, code)
        assertEquals("step=store cause=java.lang.IllegalStateException: corrupt file", stderrText().trim())
    }

    @Test
    fun `missing DuckDB native library fails the configuration store step with exit 5`() {
        val factory = ConfigurationStoreFactory { throw UnsatisfiedLinkError("no duckdb_java in java.library.path") }
        val steps = SmokeSteps.defaults(factory).filter { it.name == SmokeSteps.CONFIGURATION_STORE }

        val code = SmokeTestRunner(environment(), stderr, steps).run()

        assertEquals(StartupFailureKind.DATABASE_FAILED.exitCode, code)
        assertEquals(5, code)
        assertEquals(
            "step=configuration-store cause=java.lang.UnsatisfiedLinkError: no duckdb_java in java.library.path",
            stderrText().trim()
        )
        assertFalse(Files.exists(StorageDirectory.locationIn(dataDirectory).databaseFile))
    }

    @Test
    fun `data directory defaults to the user data directory without the override`() {
        SmokeSession { null }.use { session ->
            assertEquals(StorageDirectory.defaultLocation(), session.location)
        }
        SmokeSession { name -> if (name == SmokeTest.DATA_DIR_ENV) " " else null }.use { session ->
            assertEquals(StorageDirectory.defaultLocation(), session.location)
        }
        SmokeSession(environment()).use { session ->
            assertEquals(StorageDirectory.locationIn(dataDirectory), session.location)
        }
    }

    private fun environment(): (String) -> String? = { name ->
        if (name == SmokeTest.DATA_DIR_ENV) dataDirectory.toString() else null
    }

    private fun stderrText(): String = stderrBytes.toString(Charsets.UTF_8)

    companion object {
        @JvmStatic
        @BeforeAll
        fun useHeadlessToolkit() {
            if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        }
    }
}
