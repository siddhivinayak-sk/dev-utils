package com.sk.devutils.ui.editor

import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import java.nio.charset.Charset

enum class CopyAsFormat(private val scheme: EncodingScheme?) {
    PLAIN(null),
    BASE64(EncodingScheme.BASE64),
    HEX(EncodingScheme.HEX);

    val messageKey: String
        get() = "editor.copyAs." + name.lowercase()

    fun render(text: String, charset: Charset): String {
        val target = scheme ?: return text
        return EncodingCodec.encode(text.toByteArray(charset), target)
    }
}
