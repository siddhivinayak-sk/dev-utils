package com.sk.devutils.util.time

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChronometerTest {
    @Test
    fun pauseResumeAndLapsMeasureOnlyRunningIntervals() {
        var now = 0L
        val watch = Chronometer { now }
        watch.start()
        now = 1_500_000_000
        assertEquals(Chronometer.Lap(1_500_000_000, 1_500_000_000), watch.lap())
        now = 2_000_000_000
        watch.pause()
        now = 12_000_000_000
        assertEquals(2_000_000_000, watch.elapsedNanos())
        watch.start()
        now += 1_000_000_000
        assertEquals(Chronometer.Lap(3_000_000_000, 1_500_000_000), watch.lap())
        watch.reset()
        assertFalse(watch.running)
        assertEquals(0, watch.elapsedNanos())
        assertEquals(0, watch.lapCount)
    }

    @Test
    fun lapsAreBoundedAndResetClearsThem() {
        val watch = Chronometer { 0 }
        assertFailsWith<IllegalStateException> { watch.lap() }
        watch.start()
        repeat(Chronometer.MAX_LAPS) { watch.lap() }
        assertFailsWith<IllegalStateException> { watch.lap() }
        watch.reset()
        assertEquals(0, watch.lapCount)
    }

    @Test
    fun callableFormatsValidDurationsAndRejectsInvalidInput() {
        val utility = ChronometerUtility()
        fun request(text: String, cancellation: CancellationToken = CancellationToken.NEVER) =
            UtilityRequest(text.toByteArray(), null, emptyMap(), Charsets.UTF_8, cancellation, ProgressSink.IGNORED)
        assertEquals("00:02:03.456", utility.run(request("123456")).output.toString(Charsets.UTF_8))
        assertEquals("25:00:00.001", utility.run(request("90000001")).output.toString(Charsets.UTF_8))
        for (invalid in listOf("", "-1", "1.5", "9223372036854775808")) {
            assertTrue(utility.validate(request(invalid)).isNotEmpty())
            assertFailsWith<IllegalArgumentException> { utility.run(request(invalid)) }
        }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { utility.run(request("0", cancelled)) }
    }
}
