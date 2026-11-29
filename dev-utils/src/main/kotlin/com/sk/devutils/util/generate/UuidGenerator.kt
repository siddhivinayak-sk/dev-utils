package com.sk.devutils.util.generate

import java.security.SecureRandom
import java.time.Clock
import java.util.UUID

class UuidGenerator(private val random: SecureRandom, private val clock: Clock) {

    private val node: Long by lazy { (random.nextLong() and UuidLayout.NODE_MASK) or MULTICAST_BIT }
    private val clockSequence: Int by lazy { random.nextInt(UuidLayout.CLOCK_SEQUENCE_MASK + 1) }
    private var lastGregorian: Long = Long.MIN_VALUE
    private var lastUnixMillis: Long = Long.MIN_VALUE
    private var counter: Int = 0

    @Synchronized
    fun next(version: Int): UUID = when (version) {
        UuidLayout.VERSION_GREGORIAN -> UuidLayout.timeV1(nextGregorian(), clockSequence, node)
        UuidLayout.VERSION_RANDOM -> UuidLayout.randomV4(ByteArray(UuidLayout.UUID_BYTES).also { random.nextBytes(it) })
        UuidLayout.VERSION_REORDERED -> UuidLayout.timeV6(nextGregorian(), clockSequence, node)
        UuidLayout.VERSION_UNIX -> nextUnix()
        else -> throw IllegalArgumentException("Version $version is not a generated UUID version")
    }

    private fun nextGregorian(): Long {
        val now = UuidLayout.gregorianTimestamp(clock.instant())
        lastGregorian = if (now > lastGregorian) now else lastGregorian + 1
        return lastGregorian
    }

    private fun nextUnix(): UUID {
        val now = clock.millis() and UuidLayout.UNIX_MILLIS_MASK
        if (now > lastUnixMillis) {
            lastUnixMillis = now
            counter = random.nextInt(COUNTER_SEED_LIMIT)
        } else if (counter < UuidLayout.RAND_A_MASK) {
            counter++
        } else {
            lastUnixMillis++
            counter = random.nextInt(COUNTER_SEED_LIMIT)
        }
        return UuidLayout.unixV7(lastUnixMillis, counter, random.nextLong())
    }

    companion object {
        const val MULTICAST_BIT: Long = 0x010000000000L
        const val COUNTER_SEED_LIMIT = 0x800
    }
}
