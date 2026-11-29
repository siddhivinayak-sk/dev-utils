package com.sk.devutils.util.crypto
import com.sk.cryptoutils.crypto.encoding.DecodeResult
import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.DataEncoding
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
enum class CryptoTextEncoding(val dataEncoding: DataEncoding?) {
    AUTO(null),
    RAW(null),
    HEX(DataEncoding.HEX),
    BASE64(DataEncoding.BASE64),
    BASE64URL(DataEncoding.BASE64URL),
    BASE32(DataEncoding.BASE32);
    fun decode(text: String, charset: Charset): ByteArray? {
        val encoding = dataEncoding ?: return text.toByteArray(charset)
        return when (val decoded = EncodingCodec.decode(text, EncodingScheme.fromDataEncoding(encoding))) {
            is DecodeResult.Success -> decoded.bytes
            is DecodeResult.Failure -> null
        }
    }
    fun encode(bytes: ByteArray, charset: Charset): ByteArray {
        val encoding = dataEncoding ?: return bytes
        return EncodingCodec.encode(bytes, EncodingScheme.fromDataEncoding(encoding)).toByteArray(charset)
    }
    companion object {
        val explicit: List<CryptoTextEncoding> = entries.filter { it != AUTO }
        val names: List<String> = entries.map { it.name }
        val explicitNames: List<String> = explicit.map { it.name }
        fun parse(token: String): CryptoTextEncoding? {
            val normalized = token.trim().uppercase(Locale.ROOT)
            return entries.firstOrNull { it.name == normalized }
        }
        fun isPrintableText(bytes: ByteArray): Boolean {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val text = try {
                decoder.decode(ByteBuffer.wrap(bytes))
            } catch (malformed: CharacterCodingException) {
                return false
            }
            return text.all { !it.isISOControl() || it == '\n' || it == '\r' || it == '\t' }
        }
    }
}
