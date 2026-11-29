package com.sk.devutils.app

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.util.concurrent.CompletableFuture

class UtilityExecution internal constructor(
    val id: String,
    val utilityId: String,
    val cancellation: CancellationToken,
    val outcome: CompletableFuture<UtilityOutcome>,
    private val canceller: () -> Unit
) {
    fun cancel() {
        canceller()
    }
}
