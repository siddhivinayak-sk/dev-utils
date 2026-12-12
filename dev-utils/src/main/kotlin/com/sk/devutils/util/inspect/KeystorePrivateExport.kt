package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.key.KeyEncryption
import com.sk.cryptoutils.crypto.key.KeyEncryptionProfile
import com.sk.cryptoutils.crypto.key.KeyExportRequest
import com.sk.cryptoutils.crypto.key.KeyScope
import com.sk.cryptoutils.crypto.key.KeyWriter
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.security.UnrecoverableEntryException
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal object KeystorePrivateExport {
    fun extract(store: KeyStore, type: String, request: UtilityRequest): UtilityResult {
        checkCancelled(request)
        val alias = request.options[KeystoreTool.ALIAS].orEmpty()
        require(alias in store.aliases().toList()) { text("error.aliasMissing") }
        require(store.entryInstanceOf(alias, KeyStore.PrivateKeyEntry::class.java)) { text("error.notPrivateEntry") }
        val sourcePassword = request.options[KeystoreTool.SOURCE_KEY_PASSWORD].orEmpty().toCharArray()
        val outputPassword = request.options.getValue(KeystoreTool.EXTRACT_PASSWORD).toCharArray()
        try {
            val entry = try {
                KeystoreMigration.withPassword(sourcePassword) { store.getEntry(alias, it) } as? KeyStore.PrivateKeyEntry
                    ?: throw IllegalArgumentException(text("error.notPrivateEntry"))
            } catch (failure: UnrecoverableEntryException) {
                throw IllegalArgumentException(text("error.entryPassword"), failure)
            }
            val chain = entry.certificateChain
            require(chain.isNotEmpty() && chain.size <= 64 && chain.sumOf { it.encoded.size.toLong() } <= 8_000_000) {
                text("error.extractChain")
            }
            val privateBytes = entry.privateKey.encoded ?: throw IllegalArgumentException(text("error.privateEncoding"))
            try {
                require(entry.privateKey.format.equals("PKCS#8", ignoreCase = true)) { text("error.privateEncoding") }
                checkCancelled(request)
                val encrypted = KeyWriter().export(
                    KeyMaterial.PrivateOnly(SecretMaterial(privateBytes, KeyFormat.DER)),
                    KeyExportRequest(KeyFormat.PEM, KeyScope.PRIVATE,
                        encryption = KeyEncryption(outputPassword, KeyEncryptionProfile.PBKDF2_SHA256))
                ).bytes
                val output = ByteArrayOutputStream()
                ZipOutputStream(output).use { zip ->
                    zip.putNextEntry(ZipEntry("private-key.pem"))
                    zip.write(encrypted)
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("certificate-chain.pem"))
                    for (certificate in chain) {
                        checkCancelled(request)
                        zip.write(KeystoreTool.pem(certificate).toByteArray(Charsets.US_ASCII))
                    }
                    zip.closeEntry()
                }
                checkCancelled(request)
                return UtilityResult(output.toByteArray(), SyntaxStyle.NONE,
                    mapOf("type" to type, "alias" to alias, "certificates" to chain.size.toString()),
                    listOf(text("warning.extractedPrivate"), text("warning.trust")) +
                        if (type == KeystoreTool.PKCS12) listOf(text("warning.integrity")) else emptyList(),
                    null, OutputKind.BINARY, "zip", "application/zip")
            } finally {
                privateBytes.fill(0)
            }
        } finally {
            sourcePassword.fill('\u0000')
            outputPassword.fill('\u0000')
        }
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(KeystoreTool.ID)
    }

    private fun text(key: String) = Messages.text("utility.${KeystoreTool.ID}.$key")
}
