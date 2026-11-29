package com.sk.cryptoutils.crypto.hash

import java.util.zip.Checksum
import org.bouncycastle.crypto.Digest
import org.bouncycastle.crypto.Xof

internal interface HashEngine {
    fun update(data: ByteArray, offset: Int, length: Int)
    fun finish(): ByteArray
}

internal class DigestHashEngine(private val digest: Digest) : HashEngine {

    override fun update(data: ByteArray, offset: Int, length: Int) {
        digest.update(data, offset, length)
    }

    override fun finish(): ByteArray {
        val output = ByteArray(digest.digestSize)
        digest.doFinal(output, 0)
        return output
    }
}

internal class XofHashEngine(private val xof: Xof, private val outputLength: Int) : HashEngine {

    override fun update(data: ByteArray, offset: Int, length: Int) {
        xof.update(data, offset, length)
    }

    override fun finish(): ByteArray {
        val output = ByteArray(outputLength)
        xof.doFinal(output, 0, outputLength)
        return output
    }
}

internal class ChecksumHashEngine(
    private val checksum: Checksum,
    private val outputBytes: Int
) : HashEngine {

    override fun update(data: ByteArray, offset: Int, length: Int) {
        checksum.update(data, offset, length)
    }

    override fun finish(): ByteArray {
        val value = checksum.value
        val output = ByteArray(outputBytes)
        for (index in 0 until outputBytes) {
            val shift = (outputBytes - 1 - index) * 8
            output[index] = (value ushr shift).toByte()
        }
        return output
    }
}
