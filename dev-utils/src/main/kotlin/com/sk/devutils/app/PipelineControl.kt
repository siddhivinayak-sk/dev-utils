package com.sk.devutils.app

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class PipelineControl : CancellationToken {
    private val cancelFlag = AtomicBoolean(false)
    private val current = AtomicReference<UtilityExecution?>()

    override val cancelled: Boolean
        get() = cancelFlag.get()

    fun cancel() {
        cancelFlag.set(true)
        current.get()?.cancel()
    }

    internal fun attach(execution: UtilityExecution) {
        current.set(execution)
        if (cancelFlag.get()) execution.cancel()
    }

    internal fun detach(execution: UtilityExecution) {
        current.compareAndSet(execution, null)
    }
}
