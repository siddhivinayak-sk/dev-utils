package com.sk.devutils.app

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.util.concurrent.atomic.AtomicBoolean

class UtilityCancellation(
    private val delegate: CancellationToken = CancellationToken.NEVER
) : CancellationToken {

    private val cancelFlag = AtomicBoolean(false)
    private val timeoutFlag = AtomicBoolean(false)

    fun cancel() {
        cancelFlag.set(true)
    }

    internal fun expire() {
        timeoutFlag.set(true)
        cancelFlag.set(true)
    }

    val timedOut: Boolean
        get() = timeoutFlag.get()

    override val cancelled: Boolean
        get() = cancelFlag.get() || delegate.cancelled
}
