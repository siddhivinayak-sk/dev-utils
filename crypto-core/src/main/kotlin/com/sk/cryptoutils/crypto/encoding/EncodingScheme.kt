package com.sk.cryptoutils.crypto.encoding

import com.sk.cryptoutils.crypto.spi.DataEncoding

enum class EncodingScheme(val displayName: String) {
    UTF_8("UTF-8"),
    HEX("Hex"),
    BASE64("Base64"),
    BASE64_MIME("Base64 MIME"),
    BASE64URL("Base64URL"),
    BASE64URL_NO_PADDING("Base64URL (no padding)"),
    BASE32("Base32"),
    BASE58("Base58"),
    URL_PERCENT("URL percent"),
    HTML_ENTITIES("HTML entities"),
    UNICODE_ESCAPE("Unicode escapes"),
    QUOTED_PRINTABLE("Quoted-printable"),
    BINARY_STRING("Binary string");

    companion object {
        fun fromDataEncoding(encoding: DataEncoding): EncodingScheme =
            when (encoding) {
                DataEncoding.UTF_8 -> UTF_8
                DataEncoding.HEX -> HEX
                DataEncoding.BASE64 -> BASE64
                DataEncoding.BASE64URL -> BASE64URL
                DataEncoding.BASE32 -> BASE32
            }
    }
}
