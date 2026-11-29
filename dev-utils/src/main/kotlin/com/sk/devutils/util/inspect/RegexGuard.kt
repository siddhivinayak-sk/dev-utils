package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class RegexTimeoutException : TimeoutException("The regular expression exceeded its time limit")

class RegexCancelledException : InterruptedException("The regular expression operation was cancelled")

class RegexStackExhaustedError(cause: StackOverflowError) :
    OutOfMemoryError("The regular expression recursed too deeply for this input") {
    init {
        initCause(cause)
    }
}

object RegexGuard {
    fun deadlineAfter(timeoutMillis: Long): Long =
        System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)

    fun guard(
        text: CharSequence,
        deadlineNanos: Long? = null,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): CharSequence = RegexGuardedText(text, deadlineNanos, cancellation)
}

private class RegexGuardedText(
    private val base: CharSequence,
    private val deadlineNanos: Long?,
    private val cancellation: CancellationToken
) : CharSequence {
    private var reads = 0

    override val length: Int
        get() = base.length

    override fun get(index: Int): Char {
        reads++
        if ((reads and CHECK_MASK) == 0) checkLimits()
        return base[index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        RegexGuardedText(base.subSequence(startIndex, endIndex), deadlineNanos, cancellation)

    override fun toString(): String = base.toString()

    private fun checkLimits() {
        if (cancellation.cancelled) throw RegexCancelledException()
        val deadline = deadlineNanos ?: return
        if (System.nanoTime() - deadline > 0) throw RegexTimeoutException()
    }

    private companion object {
        const val CHECK_MASK = 0x3FF
    }
}
