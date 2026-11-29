package com.sk.cryptoutils.app

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

class AppLoggerTest {

    @AfterTest
    fun cleanup() {
        AppLogger.shutdown()
    }

    @Test
    fun writesSeverityLabelledEntriesToRotatingFile() {
        val storageDir = Files.createTempDirectory("crypto-utils-log")
        AppLogger.init(storageDir)

        AppLogger.info("startup complete")
        AppLogger.warn("legacy algorithm selected")
        AppLogger.error("execution failed")
        AppLogger.shutdown()

        val logFile = storageDir.resolve("logs").resolve("crypto-utils.0.log")
        val contents = logFile.readText()
        assertTrue(contents.contains("INFO com.sk.cryptoutils startup complete"))
        assertTrue(contents.contains("WARN com.sk.cryptoutils legacy algorithm selected"))
        assertTrue(contents.contains("ERROR com.sk.cryptoutils execution failed"))
    }

    @Test
    fun createsLogsDirectoryUnderStorageDirectory() {
        val storageDir: Path = Files.createTempDirectory("crypto-utils-log")
        AppLogger.init(storageDir)

        assertTrue(Files.isDirectory(storageDir.resolve("logs")))
    }
}
