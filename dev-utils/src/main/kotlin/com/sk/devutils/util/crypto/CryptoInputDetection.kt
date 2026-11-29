package com.sk.devutils.util.crypto

import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import java.nio.charset.Charset

internal object CryptoInputDetection {
    private val ENCODED_REVERSE_INPUT = setOf(
        OperationCategory.SYMMETRIC_CIPHER,
        OperationCategory.ASYMMETRIC_CIPHER,
        OperationCategory.KEY_ENCAPSULATION
    )
    private const val MIN_HEX_LENGTH = 2

    fun detect(tool: CryptoToolSpec, direction: OperationDirection, input: ByteArray, charset: Charset): CryptoTextEncoding {
        if (direction != OperationDirection.REVERSE || tool.category !in ENCODED_REVERSE_INPUT) return CryptoTextEncoding.RAW
        if (input.isEmpty() || !CryptoTextEncoding.isPrintableText(input)) return CryptoTextEncoding.RAW
        val text = String(input, charset)
        val compact = text.filterNot { it.isWhitespace() }
        if (compact.isEmpty()) return CryptoTextEncoding.RAW
        return candidates(compact).firstOrNull { it.decode(text, charset) != null } ?: CryptoTextEncoding.RAW
    }

    private fun candidates(compact: String): List<CryptoTextEncoding> = buildList {
        if (compact.length >= MIN_HEX_LENGTH && compact.length % 2 == 0 && compact.all(::isHexDigit)) add(CryptoTextEncoding.HEX)
        if (compact.any { it == '-' || it == '_' }) add(CryptoTextEncoding.BASE64URL) else add(CryptoTextEncoding.BASE64)
    }

    private fun isHexDigit(character: Char): Boolean =
        character in '0'..'9' || character in 'a'..'f' || character in 'A'..'F'
}
