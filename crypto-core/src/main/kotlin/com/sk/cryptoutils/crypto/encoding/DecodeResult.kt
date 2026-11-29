package com.sk.cryptoutils.crypto.encoding

data class InvalidCharacter(val position: Int, val reason: String)

sealed interface DecodeResult {

    data class Success(val bytes: ByteArray) : DecodeResult {

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Success) return false
            return bytes.contentEquals(other.bytes)
        }

        override fun hashCode(): Int = bytes.contentHashCode()
    }

    data class Failure(val error: InvalidCharacter) : DecodeResult
}
