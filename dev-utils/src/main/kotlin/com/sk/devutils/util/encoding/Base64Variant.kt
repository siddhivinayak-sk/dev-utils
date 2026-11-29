package com.sk.devutils.util.encoding
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
enum class Base64Variant(
    val scheme: EncodingScheme,
    val unwrappedScheme: EncodingScheme,
    val padded: Boolean,
    val urlSafe: Boolean
) {
    STANDARD(EncodingScheme.BASE64, EncodingScheme.BASE64, true, false),
    STANDARD_NO_PADDING(EncodingScheme.BASE64, EncodingScheme.BASE64, false, false),
    URL_SAFE(EncodingScheme.BASE64URL, EncodingScheme.BASE64URL, true, true),
    URL_SAFE_NO_PADDING(EncodingScheme.BASE64URL_NO_PADDING, EncodingScheme.BASE64URL_NO_PADDING, false, true),
    MIME(EncodingScheme.BASE64_MIME, EncodingScheme.BASE64, true, false);
    val alternateScheme: EncodingScheme
        get() = if (urlSafe) EncodingScheme.BASE64 else EncodingScheme.BASE64URL
    val alternateVariant: Base64Variant
        get() = when {
            urlSafe && padded -> STANDARD
            urlSafe -> STANDARD_NO_PADDING
            padded -> URL_SAFE
            else -> URL_SAFE_NO_PADDING
        }
    companion object {
        val names: List<String> = entries.map { it.name }
        fun of(name: String?): Base64Variant? = entries.firstOrNull { it.name == name }
    }
}
enum class Base64LineSeparator(val text: String) {
    CRLF("\r\n"),
    LF("\n"),
    CR("\r");
    companion object {
        val names: List<String> = entries.map { it.name }
        fun of(name: String?): Base64LineSeparator? = entries.firstOrNull { it.name == name }
    }
}
