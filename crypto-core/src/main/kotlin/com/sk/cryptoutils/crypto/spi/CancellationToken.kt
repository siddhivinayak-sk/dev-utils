package com.sk.cryptoutils.crypto.spi

interface CancellationToken {

    val cancelled: Boolean

    companion object {
        val NEVER: CancellationToken = object : CancellationToken {
            override val cancelled: Boolean = false
        }
    }
}
