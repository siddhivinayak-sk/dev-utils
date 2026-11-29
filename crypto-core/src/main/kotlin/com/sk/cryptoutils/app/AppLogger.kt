package com.sk.cryptoutils.app

import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.logging.FileHandler
import java.util.logging.Formatter
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

object AppLogger {

    private const val LOGGER_NAME = "com.sk.cryptoutils"
    private const val LOGS_DIRECTORY_NAME = "logs"
    private const val LOG_FILE_PATTERN = "crypto-utils.%g.log"
    private const val MAX_FILE_BYTES = 10 * 1024 * 1024
    private const val RETAINED_ROTATIONS = 5
    private const val GENERATION_COUNT = RETAINED_ROTATIONS + 1
    private const val APPEND_TO_EXISTING = true

    private val logger: Logger = Logger.getLogger(LOGGER_NAME)
    private var fileHandler: FileHandler? = null

    @Synchronized
    fun init(storageDir: Path) {
        if (fileHandler != null) {
            return
        }
        val logsDirectory = storageDir.resolve(LOGS_DIRECTORY_NAME)
        Files.createDirectories(logsDirectory)
        val pattern = logsDirectory.resolve(LOG_FILE_PATTERN).toString()
        val handler = FileHandler(pattern, MAX_FILE_BYTES, GENERATION_COUNT, APPEND_TO_EXISTING)
        handler.level = Level.ALL
        handler.formatter = ReadableFormatter()
        logger.useParentHandlers = false
        logger.level = Level.ALL
        logger.addHandler(handler)
        fileHandler = handler
    }

    fun info(message: String) = logger.log(Level.INFO, message)

    fun warn(message: String) = logger.log(Level.WARNING, message)

    fun error(message: String) = logger.log(Level.SEVERE, message)

    fun error(message: String, cause: Throwable) = logger.log(Level.SEVERE, message, cause)

    @Synchronized
    fun shutdown() {
        fileHandler?.let {
            logger.removeHandler(it)
            it.close()
        }
        fileHandler = null
    }

    private class ReadableFormatter : Formatter() {

        private val timestampFormat =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

        override fun format(record: LogRecord): String {
            val builder = StringBuilder()
            builder.append(timestampFormat.format(Instant.ofEpochMilli(record.millis)))
            builder.append(' ').append(levelLabel(record.level))
            builder.append(' ').append(record.loggerName ?: LOGGER_NAME)
            builder.append(' ').append(formatMessage(record))
            builder.append(System.lineSeparator())
            record.thrown?.let { builder.append(it).append(System.lineSeparator()) }
            return builder.toString()
        }

        private fun levelLabel(level: Level): String = when (level) {
            Level.SEVERE -> "ERROR"
            Level.WARNING -> "WARN"
            else -> "INFO"
        }
    }
}
