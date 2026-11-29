package com.sk.cryptoutils.crypto.hash

import java.util.zip.Checksum

internal class Crc16 : Checksum {

    private var current = 0

    override fun update(value: Int) {
        var crc = current xor (value and 0xFF)
        repeat(8) {
            crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1
        }
        current = crc and 0xFFFF
    }

    override fun update(buffer: ByteArray, offset: Int, length: Int) {
        for (index in offset until offset + length) {
            update(buffer[index].toInt())
        }
    }

    override fun getValue(): Long = (current and 0xFFFF).toLong()

    override fun reset() {
        current = 0
    }
}
