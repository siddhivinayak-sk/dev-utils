package com.sk.devutils.ui.settings

import com.sk.cryptoutils.app.AppLogger
import java.io.IOException
import java.nio.charset.Charset
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class ProcessCommandRunner(
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val maxOutputBytes: Int = DEFAULT_MAX_OUTPUT_BYTES
) : CommandRunner {

    override fun run(command: List<String>): CommandOutput? {
        val process = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (unavailable: IOException) {
            return null
        } catch (denied: SecurityException) {
            return null
        }
        return try {
            process.outputStream.close()
            if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                null
            } else {
                val bytes = process.inputStream.use { it.readNBytes(maxOutputBytes) }
                CommandOutput(process.exitValue(), String(bytes, Charset.defaultCharset()))
            }
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            process.destroyForcibly()
            null
        } catch (failed: IOException) {
            process.destroyForcibly()
            null
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS: Long = 2_000
        const val DEFAULT_MAX_OUTPUT_BYTES: Int = 4_096
    }
}

class SystemThemeDetector(
    private val probes: List<ThemeProbe> = currentPlatformProbes(),
    private val runner: CommandRunner = ProcessCommandRunner(),
    private val pollMillis: Long = DEFAULT_POLL_MILLIS
) {

    @Volatile
    var lastKnownDark: Boolean? = null
        private set

    private val lock = Any()
    private var scheduler: ScheduledExecutorService? = null
    private var watch: ScheduledFuture<*>? = null

    fun detectDark(): Boolean {
        val dark = SystemThemeRules.decide(probes, runner)
        lastKnownDark = dark
        return dark
    }

    fun startWatching(onChange: (Boolean) -> Unit) {
        synchronized(lock) {
            if (watch != null) return
            val executor = scheduler ?: Executors.newSingleThreadScheduledExecutor { task ->
                Thread(task, THREAD_NAME).apply { isDaemon = true }
            }.also { scheduler = it }
            watch = executor.scheduleWithFixedDelay({ poll(onChange) }, 0, pollMillis, TimeUnit.MILLISECONDS)
        }
    }

    fun stopWatching() {
        synchronized(lock) {
            watch?.cancel(false)
            watch = null
        }
    }

    val isWatching: Boolean
        get() = synchronized(lock) { watch != null }

    fun shutdown() {
        synchronized(lock) {
            watch?.cancel(false)
            watch = null
            scheduler?.shutdownNow()
            scheduler = null
        }
    }

    private fun poll(onChange: (Boolean) -> Unit) {
        try {
            val previous = lastKnownDark
            val current = detectDark()
            if (previous != current) onChange(current)
        } catch (failure: RuntimeException) {
            AppLogger.warn("System theme detection failed (${failure.javaClass.simpleName})")
        }
    }

    companion object {
        const val DEFAULT_POLL_MILLIS: Long = 2_000
        private const val THREAD_NAME = "dev-utils-system-theme"
        private const val DESKTOP_VARIABLE = "XDG_CURRENT_DESKTOP"

        fun currentPlatformProbes(): List<ThemeProbe> =
            SystemThemeRules.probesFor(
                OsFamily.fromOsName(System.getProperty("os.name").orEmpty()),
                System.getenv(DESKTOP_VARIABLE)
            )
    }
}
