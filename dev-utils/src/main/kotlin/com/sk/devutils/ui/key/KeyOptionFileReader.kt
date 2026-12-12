package com.sk.devutils.ui.key

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.crypto.key.InteractionKind
import com.sk.cryptoutils.crypto.key.KeyExportRequest
import com.sk.cryptoutils.crypto.key.KeyLoadHints
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeyScope
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.key.KeyWriter
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.tab.OptionFileContent
import com.sk.devutils.ui.tab.OptionFileReader
import com.sk.devutils.ui.tab.TabFileIo
import com.sk.devutils.ui.tab.TextOptionFileReader
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Path

interface KeyLoadPrompts {
    fun password(fileName: String, retry: Boolean): CharArray?

    fun alias(fileName: String, choices: List<String>): String?
}

class KeyOptionFileReader(
    private val prompts: KeyLoadPrompts = SwingKeyLoadPrompts(),
    private val limitBytes: Long = TextOptionFileReader.DEFAULT_LIMIT_BYTES,
    private val loader: () -> KeyLoader = { KeyLoader() },
    private val writer: () -> KeyWriter = { KeyWriter() }
) : OptionFileReader {
    init {
        require(limitBytes in 0 until Int.MAX_VALUE) { "The file size limit must be from 0 to ${Int.MAX_VALUE - 1} bytes" }
    }

    override fun read(path: Path): OptionFileContent {
        val name = TabFileIo.nameOf(path)
        return try {
            val bytes = TextOptionFileReader.readLimited(path, limitBytes)
                ?: return TextOptionFileReader.tooLarge(name, limitBytes)
            textOf(bytes)?.let { return OptionFileContent.Loaded(it) }
            if (!looksLikeKeyBinary(bytes)) return OptionFileContent.Rejected(Messages.text("option.key.file.notKey", name))
            convert(path, name)
        } catch (failure: IOException) {
            failed(name, failure)
        } catch (failure: RuntimeException) {
            failed(name, failure)
        }
    }

    private fun textOf(bytes: ByteArray): String? {
        val text = try {
            TextOptionFileReader.decodeUtf8(bytes)
        } catch (binary: CharacterCodingException) {
            return null
        }
        return if (text.any(::isBinaryControl)) null else text
    }

    private fun looksLikeKeyBinary(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        if (bytes[0] == DER_SEQUENCE) return true
        return bytes.size >= JKS_MAGIC.size && JKS_MAGIC.indices.all { bytes[it] == JKS_MAGIC[it] }
    }

    private fun isBinaryControl(char: Char): Boolean =
        (char < ' ' && char != '\t' && char != '\n' && char != '\r') || char == DELETE

    private fun convert(path: Path, name: String): OptionFileContent {
        val keyLoader = loader()
        var password: CharArray? = null
        var alias: String? = null
        try {
            repeat(MAX_ROUNDS) {
                val result = keyLoader.load(KeySource.File(path), KeyLoadHints(password = password, alias = alias, preservePrivateEncoding = true))
                result.material?.let { return OptionFileContent.Loaded(toPem(it)) }
                val kind = result.requiredInteraction?.kind
                val choices = result.requiredInteraction?.choices.orEmpty()
                when {
                    kind == InteractionKind.ALIAS && alias == null ->
                        alias = prompts.alias(name, choices) ?: return OptionFileContent.Cancelled
                    kind == InteractionKind.PASSWORD && password == null ->
                        password = prompts.password(name, false) ?: return OptionFileContent.Cancelled
                    password != null -> {
                        password.fill(Char.MIN_VALUE)
                        password = prompts.password(name, true) ?: return OptionFileContent.Cancelled
                    }
                    else -> return OptionFileContent.Rejected(Messages.text("option.key.file.notKey", name))
                }
            }
            return OptionFileContent.Rejected(Messages.text("option.key.file.wrongPassword", name))
        } finally {
            password?.fill(Char.MIN_VALUE)
        }
    }

    private fun toPem(material: KeyMaterial): String {
        val keyWriter = writer()
        try {
            val blocks = when (material) {
                is KeyMaterial.Pair -> listOf(pem(keyWriter, material, KeyScope.PRIVATE), pem(keyWriter, material, KeyScope.PUBLIC))
                is KeyMaterial.PrivateOnly -> listOf(pem(keyWriter, material, KeyScope.PRIVATE))
                is KeyMaterial.PublicOnly -> listOf(pem(keyWriter, material, KeyScope.PUBLIC))
                is KeyMaterial.Certificate -> listOfNotNull(
                    material.privateKey?.let { pem(keyWriter, material, KeyScope.PRIVATE) },
                    pem(keyWriter, material, KeyScope.CERTIFICATE)
                )
                is KeyMaterial.Symmetric, is KeyMaterial.Password ->
                    listOf(text(keyWriter, material, KeyExportRequest(KeyFormat.RAW_HEX)))
            }
            return blocks.joinToString(BLOCK_SEPARATOR) + LINE_END
        } finally {
            wipe(material)
        }
    }

    private fun pem(keyWriter: KeyWriter, material: KeyMaterial, scope: KeyScope): String =
        text(keyWriter, material, KeyExportRequest(KeyFormat.PEM, scope))

    private fun text(keyWriter: KeyWriter, material: KeyMaterial, request: KeyExportRequest): String =
        keyWriter.export(material, request).asText().replace("\r\n", LINE_END).trimEnd()

    private fun wipe(material: KeyMaterial) {
        when (material) {
            is KeyMaterial.Pair -> material.privateKey.bytes.fill(0)
            is KeyMaterial.PrivateOnly -> material.privateKey.bytes.fill(0)
            is KeyMaterial.Certificate -> material.privateKey?.bytes?.fill(0)
            is KeyMaterial.Symmetric -> material.secret.bytes.fill(0)
            is KeyMaterial.Password -> material.secret.bytes.fill(0)
            is KeyMaterial.PublicOnly -> Unit
        }
    }

    private fun failed(name: String, failure: Exception): OptionFileContent {
        AppLogger.warn("error=${failure.javaClass.name} stage=option-key-load")
        return OptionFileContent.Rejected(Messages.text("option.file.failed", name))
    }

    private companion object {
        const val MAX_ROUNDS = 8
        const val DELETE = '\u007F'
        const val BLOCK_SEPARATOR = "\n\n"
        const val LINE_END = "\n"
        const val DER_SEQUENCE: Byte = 0x30
        val JKS_MAGIC = byteArrayOf(0xFE.toByte(), 0xED.toByte(), 0xFE.toByte(), 0xED.toByte())
    }
}
