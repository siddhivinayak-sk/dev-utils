package com.sk.devutils.ui.key

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.crypto.KeyFieldContext
import com.sk.devutils.util.crypto.KeyGeneratorTool
import com.sk.devutils.util.crypto.KeyGeneratorTool.AsymmetricFormat
import com.sk.devutils.util.crypto.KeyGeneratorTool.KeyType
import com.sk.devutils.util.crypto.KeyHalf
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest

class GeneratedKeyText(val keyType: KeyType, val privateText: String, val publicText: String?) {
    fun fieldText(half: KeyHalf): String = if (half == KeyHalf.PUBLIC) publicText ?: privateText else privateText

    fun otherHalf(half: KeyHalf): String? = if (half == KeyHalf.PUBLIC) privateText.takeIf { publicText != null } else publicText

    val pairText: String?
        get() {
            val public = publicText ?: return null
            if (!privateText.trimStart().startsWith(PEM_BEGIN)) return privateText
            return privateText.trimEnd() + PAIR_SEPARATOR + public
        }

    private companion object {
        const val PEM_BEGIN = "-----BEGIN"
        const val PAIR_SEPARATOR = "\n\n"
    }

    override fun toString(): String = "GeneratedKeyText(keyType=$keyType, hasPublic=${publicText != null})"
}

class KeyGeneratorController(
    val context: KeyFieldContext,
    private val tool: KeyGeneratorTool = KeyGeneratorTool()
) {
    val options: List<UtilityOption> = tool.descriptor.options.mapNotNull(::adapt)

    private val keys: Set<String> = options.mapTo(HashSet()) { it.key }

    fun validate(values: Map<String, String>): List<UtilityFinding> = tool.validate(request(values))

    fun generate(values: Map<String, String>): GeneratedKeyText {
        val type = keyTypeOf(values)
        val output = String(tool.run(request(values)).output, Charsets.UTF_8).trimEnd()
        val split = output.indexOf(KeyGeneratorTool.BLOCK_SEPARATOR)
        if (type.symmetric || split < 0) return GeneratedKeyText(type, output + LINE_END, null)
        val privateText = output.substring(0, split).trimEnd() + LINE_END
        val publicText = output.substring(split + KeyGeneratorTool.BLOCK_SEPARATOR.length).trim() + LINE_END
        return GeneratedKeyText(type, privateText, publicText)
    }

    fun keyTypeOf(values: Map<String, String>): KeyType {
        val named = values[KeyGeneratorTool.OPTION_KEY_TYPE]?.trim()?.let { value -> KeyType.entries.firstOrNull { it.name == value } }
        return named?.takeIf { it in context.keyTypes } ?: context.keyTypes.first()
    }

    private fun request(values: Map<String, String>): UtilityRequest {
        val sanitized = values.filterKeys { it in keys } + (KeyGeneratorTool.OPTION_KEY_TYPE to keyTypeOf(values).name)
        return UtilityRequest(ByteArray(0), null, sanitized, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
    }

    private fun adapt(option: UtilityOption): UtilityOption? = when (option.key) {
        KeyGeneratorTool.OPTION_PRIVATE_KEY_PASSWORD, KeyGeneratorTool.OPTION_DOCUMENT, KeyGeneratorTool.OPTION_DSA_PARAMETERS,
        KeyGeneratorTool.OPTION_SUBJECT, KeyGeneratorTool.OPTION_VALIDITY_DAYS -> null
        KeyGeneratorTool.OPTION_KEY_TYPE -> (option as UtilityOption.Choice).let { choice ->
            val names = context.keyTypes.map { it.name }
            choice.copy(values = names, default = names.first())
        }
        KeyGeneratorTool.OPTION_FORMAT -> (option as UtilityOption.Choice).copy(values = FIELD_FORMATS, default = AsymmetricFormat.PEM.name)
        else -> option
    }

    companion object {
        val FIELD_FORMATS: List<String> = listOf(AsymmetricFormat.PEM.name, AsymmetricFormat.JWK.name)
        private const val LINE_END = "\n"
    }
}
