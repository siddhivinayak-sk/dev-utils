package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.concurrent.thread

object StaleNativeLibraries {

    private const val PATTERN = "libduckdb_java*.so"
    private const val THREAD_NAME = "dev-utils-temp-cleanup"
    private val MIN_AGE: Duration = Duration.ofMinutes(10)

    fun cleanUpInBackground() {
        thread(isDaemon = true, name = THREAD_NAME) {
            val removed = cleanUp()
            if (removed > 0) AppLogger.info("component=bootstrap stage=temp-cleanup removed=$removed")
        }
    }

    fun cleanUp(
        directory: Path = Path.of(System.getProperty("java.io.tmpdir").orEmpty()),
        now: Instant = Instant.now()
    ): Int {
        val candidates = try {
            Files.newDirectoryStream(directory, PATTERN).use { stream -> stream.toList() }
        } catch (failure: IOException) {
            return 0
        }
        return candidates.count { file -> isStale(file, now) && delete(file) }
    }

    private fun isStale(file: Path, now: Instant): Boolean =
        try {
            Files.isRegularFile(file) && Duration.between(Files.getLastModifiedTime(file).toInstant(), now) >= MIN_AGE
        } catch (failure: IOException) {
            false
        }

    private fun delete(file: Path): Boolean =
        try {
            Files.deleteIfExists(file)
        } catch (failure: IOException) {
            false
        }
}
