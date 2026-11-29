package com.sk.cryptoutils.crypto.mac

internal class MacComputation(
    private val updateBlock: (ByteArray, Int, Int) -> Unit,
    private val finishBlock: () -> ByteArray
) {

    fun update(data: ByteArray, offset: Int, length: Int) {
        updateBlock(data, offset, length)
    }

    fun finish(): ByteArray = finishBlock()
}
