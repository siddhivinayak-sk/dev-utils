package com.sk.devutils.app

import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.OpenOutcome
import com.sk.devutils.i18n.Messages
import java.awt.HeadlessException

enum class StartupFailureKind(val exitCode: Int) {
    HEADLESS(2),
    DATABASE_LOCKED(3),
    DATABASE_CORRUPT(4),
    DATABASE_FAILED(5),
    UNEXPECTED(1)
}

class StartupFailure(
    val kind: StartupFailureKind,
    val userMessage: String,
    cause: Throwable? = null
) : RuntimeException(kind.name, cause, false, false) {

    val exitCode: Int get() = kind.exitCode

    companion object {

        fun headless(): StartupFailure =
            StartupFailure(StartupFailureKind.HEADLESS, Messages.text("startup.error.headless"))

        fun database(outcome: OpenOutcome, location: DatabaseLocation): StartupFailure {
            val file = location.databaseFile.toAbsolutePath().toString()
            return when (outcome) {
                is OpenOutcome.LockConflict ->
                    StartupFailure(StartupFailureKind.DATABASE_LOCKED, Messages.text("startup.error.locked", file))
                is OpenOutcome.Corrupt ->
                    StartupFailure(StartupFailureKind.DATABASE_CORRUPT, Messages.text("startup.error.corrupt", file))
                is OpenOutcome.Failed ->
                    StartupFailure(
                        StartupFailureKind.DATABASE_FAILED,
                        Messages.text("startup.error.database", file),
                        outcome.cause
                    )
                is OpenOutcome.NativeLibraryUnavailable ->
                    StartupFailure(
                        StartupFailureKind.DATABASE_FAILED,
                        Messages.text("startup.error.database", file),
                        outcome.cause
                    )
                is OpenOutcome.Opened ->
                    StartupFailure(StartupFailureKind.UNEXPECTED, Messages.text("startup.error.database", file))
            }
        }

        fun of(failure: Throwable, location: DatabaseLocation): StartupFailure {
            if (failure is StartupFailure) return failure
            if (failure is HeadlessException) return headless()
            val logs = location.directory.resolve(DevUtilsBootstrap.LOGS_DIRECTORY).toAbsolutePath().toString()
            return StartupFailure(
                StartupFailureKind.UNEXPECTED,
                Messages.text("startup.error.unexpected", failure.javaClass.simpleName, logs),
                failure
            )
        }

        fun causeChain(failure: Throwable): String =
            generateSequence(failure) { current -> current.cause?.takeIf { it !== current } }
                .take(MAX_CAUSE_DEPTH)
                .joinToString(">") { it.javaClass.name }

        private const val MAX_CAUSE_DEPTH = 6
    }
}
