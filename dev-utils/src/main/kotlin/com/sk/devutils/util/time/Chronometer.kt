package com.sk.devutils.util.time

import java.util.Locale

class Chronometer(private val nanoTime: () -> Long = System::nanoTime) {
    data class Lap(val totalNanos: Long, val splitNanos: Long)

    private var accumulated = 0L
    private var startedAt = 0L
    private var previousLap = 0L
    private val recordedLaps = mutableListOf<Lap>()
    var running = false
        private set
    val lapCount: Int get() = recordedLaps.size

    fun lapAt(index: Int): Lap = recordedLaps[index]

    fun start() {
        check(!running)
        startedAt = nanoTime()
        running = true
    }

    fun pause() {
        check(running)
        accumulated = elapsedNanos()
        running = false
    }

    fun reset() {
        running = false
        accumulated = 0
        previousLap = 0
        recordedLaps.clear()
    }

    fun setElapsedMillis(millis: Long) {
        require(millis in 0..Long.MAX_VALUE / 1_000_000)
        reset()
        accumulated = millis * 1_000_000
    }

    fun elapsedNanos(): Long = if (running) accumulated + (nanoTime() - startedAt) else accumulated

    fun lap(): Lap {
        check(running)
        check(recordedLaps.size < MAX_LAPS)
        val total = elapsedNanos()
        return Lap(total, total - previousLap).also {
            recordedLaps += it
            previousLap = total
        }
    }

    companion object {
        const val MAX_LAPS = 1000

        fun formatMillis(millis: Long): String {
            require(millis >= 0)
            val hours = millis / 3_600_000
            val minutes = millis / 60_000 % 60
            val seconds = millis / 1_000 % 60
            return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis % 1_000)
        }
    }
}
