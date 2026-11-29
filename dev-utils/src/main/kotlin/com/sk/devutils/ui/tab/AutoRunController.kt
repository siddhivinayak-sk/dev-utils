package com.sk.devutils.ui.tab

import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.isSatisfiedBy
import javax.swing.Timer

interface AutoRunTimer {
    fun restart()
    fun stop()
}

fun interface AutoRunTimerFactory {
    fun create(delayMillis: Int, action: () -> Unit): AutoRunTimer
}

object SwingAutoRunTimers : AutoRunTimerFactory {
    override fun create(delayMillis: Int, action: () -> Unit): AutoRunTimer {
        val timer = Timer(delayMillis) { action() }
        timer.isRepeats = false
        return object : AutoRunTimer {
            override fun restart() = timer.restart()

            override fun stop() = timer.stop()
        }
    }
}

interface AutoRunHost {
    val autoRunEnabled: Boolean
    val runnable: Boolean
    val running: Boolean
    val optionValues: Map<String, String>

    fun startAutoRun(): Boolean

    fun cancelRun()
}

class AutoRunController(
    private val host: AutoRunHost,
    private val condition: OptionCondition?,
    timers: AutoRunTimerFactory = SwingAutoRunTimers,
    delayMillis: Int = DEFAULT_DELAY_MILLIS
) : AutoCloseable {

    private val timer = timers.create(delayMillis) { fire() }
    private var closed = false

    var inFlight: Boolean = false
        private set

    fun changed() {
        if (closed) return
        if (!host.autoRunEnabled) {
            timer.stop()
            return
        }
        if (inFlight) host.cancelRun()
        timer.restart()
    }

    fun cancelPending() {
        timer.stop()
    }

    fun runFinished() {
        inFlight = false
    }

    override fun close() {
        closed = true
        timer.stop()
        if (inFlight) host.cancelRun()
    }

    private fun fire() {
        if (closed || !host.autoRunEnabled) return
        if (host.running) {
            timer.restart()
            return
        }
        if (!eligible()) return
        inFlight = host.startAutoRun()
    }

    private fun eligible(): Boolean = host.runnable && condition.isSatisfiedBy(host.optionValues)

    companion object {
        const val DEFAULT_DELAY_MILLIS = 400
    }
}
