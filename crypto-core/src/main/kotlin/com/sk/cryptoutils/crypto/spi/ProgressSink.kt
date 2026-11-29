package com.sk.cryptoutils.crypto.spi

fun interface ProgressSink {

    fun report(percentComplete: Int)

    companion object {
        val IGNORED: ProgressSink = ProgressSink { }
    }
}
