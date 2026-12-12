package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.Key
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.MessageDigest
import java.security.UnrecoverableEntryException
import java.security.cert.Certificate
import java.util.concurrent.CancellationException
import tools.jackson.core.JacksonException
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper

internal object KeystoreMigration {
    private val mapper = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build()

    fun migrate(source: KeyStore, sourceType: String, request: UtilityRequest): UtilityResult {
        val options = request.options
        val aliases = source.aliases().toList().sorted()
        val selected = if ((options[KeystoreTool.SCOPE] ?: KeystoreTool.ALL) == KeystoreTool.SINGLE) {
            val alias = options[KeystoreTool.ALIAS].orEmpty()
            require(alias in aliases) { text("error.aliasMissing") }
            listOf(alias)
        } else aliases
        val overrides = passwordOverrides(options[KeystoreTool.SOURCE_KEY_PASSWORDS].orEmpty())
        require(overrides.keys.all { it in selected && source.isKeyEntry(it) }) { text("error.passwordAliases") }
        val destinationType = options[KeystoreTool.DESTINATION_TYPE] ?: KeystoreTool.PKCS12
        val storePassword = options[KeystoreTool.DESTINATION_PASSWORD].orEmpty().toCharArray()
        val keyPassword = options[KeystoreTool.DESTINATION_KEY_PASSWORD].orEmpty().toCharArray()
        try {
            val destination = KeyStore.getInstance(destinationType)
            destination.load(null, storePassword)
            val entries = linkedMapOf<String, KeyStore.Entry>()
            for (alias in selected) {
                checkCancelled(request)
                require(!destination.containsAlias(alias)) { text("error.aliasCollision") }
                val entry = if (source.isCertificateEntry(alias)) {
                    source.getEntry(alias, null)
                } else {
                    val password = (overrides[alias] ?: options[KeystoreTool.SOURCE_KEY_PASSWORD].orEmpty()).toCharArray()
                    try {
                        withPassword(password) { protection -> source.getEntry(alias, protection) }
                    } catch (failure: UnrecoverableEntryException) {
                        throw IllegalArgumentException(text("error.entryPassword"), failure)
                    } finally {
                        password.fill('\u0000')
                    }
                }
                require(entry is KeyStore.PrivateKeyEntry || entry is KeyStore.SecretKeyEntry ||
                    entry is KeyStore.TrustedCertificateEntry) { text("error.unsupportedEntry") }
                try {
                    if (entry is KeyStore.TrustedCertificateEntry) destination.setEntry(alias, entry, null)
                    else withPassword(keyPassword) { protection -> destination.setEntry(alias, entry, protection) }
                } catch (failure: KeyStoreException) {
                    throw IllegalArgumentException(text("error.destinationEntry"), failure)
                }
                entries[alias] = entry
            }
            checkCancelled(request)
            val bytes = ByteArrayOutputStream().also { destination.store(it, storePassword) }.toByteArray()
            val verified = KeyStore.getInstance(destinationType)
            verified.load(ByteArrayInputStream(bytes), storePassword)
            require(verified.aliases().toList().toSet() == entries.keys) { text("error.verify") }
            for ((alias, expected) in entries) {
                checkCancelled(request)
                val actual = if (expected is KeyStore.TrustedCertificateEntry) verified.getEntry(alias, null)
                    else withPassword(keyPassword) { protection -> verified.getEntry(alias, protection) }
                require(sameEntry(expected, actual)) { text("error.verify") }
            }
            checkCancelled(request)
            return UtilityResult(
                output = bytes,
                outputSyntax = SyntaxStyle.NONE,
                details = mapOf("type" to destinationType, "entries" to entries.size.toString()),
                warnings = listOf(text("warning.migration"), text("warning.sensitiveOutput")) +
                    (if (sourceType == KeystoreTool.PKCS12) listOf(text("warning.integrity")) else emptyList()) +
                    if (storePassword.isEmpty() || (entries.values.any { it !is KeyStore.TrustedCertificateEntry } && keyPassword.isEmpty())) {
                        listOf(text("warning.emptyDestinationPassword"))
                    } else emptyList(),
                preview = null,
                outputKind = OutputKind.BINARY,
                fileExtension = if (destinationType == KeystoreTool.JKS) "jks" else "p12",
                mediaType = if (destinationType == KeystoreTool.JKS) "application/octet-stream" else "application/x-pkcs12"
            )
        } finally {
            storePassword.fill('\u0000')
            keyPassword.fill('\u0000')
        }
    }

    internal fun passwordOverrides(json: String): Map<String, String> {
        if (json.isBlank()) return emptyMap()
        require(json.length <= 32_000) { text("error.passwordMap") }
        val node = try {
            mapper.readTree(json)
        } catch (_: JacksonException) {
            throw IllegalArgumentException(text("error.passwordMap"))
        }
        require(node != null && node.isObject) { text("error.passwordMap") }
        return node.properties().associate { (alias, value) ->
            require(value.isString) { text("error.passwordMap") }
            alias to value.stringValue()
        }
    }

    internal fun <T> withPassword(password: CharArray, block: (KeyStore.PasswordProtection) -> T): T {
        val protection = KeyStore.PasswordProtection(password)
        return try {
            block(protection)
        } finally {
            protection.destroy()
        }
    }

    internal fun sameEntry(expected: KeyStore.Entry, actual: KeyStore.Entry?): Boolean = when {
        expected is KeyStore.TrustedCertificateEntry && actual is KeyStore.TrustedCertificateEntry ->
            sameCertificate(expected.trustedCertificate, actual.trustedCertificate)
        expected is KeyStore.PrivateKeyEntry && actual is KeyStore.PrivateKeyEntry ->
            sameKey(expected.privateKey, actual.privateKey) &&
                expected.certificateChain.size == actual.certificateChain.size &&
                expected.certificateChain.zip(actual.certificateChain).all { (left, right) -> sameCertificate(left, right) }
        expected is KeyStore.SecretKeyEntry && actual is KeyStore.SecretKeyEntry ->
            sameKey(expected.secretKey, actual.secretKey)
        else -> false
    }

    private fun sameCertificate(left: Certificate, right: Certificate): Boolean =
        left.type == right.type && MessageDigest.isEqual(left.encoded, right.encoded)

    private fun sameKey(left: Key, right: Key): Boolean {
        if (!left.algorithm.equals(right.algorithm, ignoreCase = true) || left.format != right.format) return false
        val first = left.encoded ?: return false
        val second = right.encoded
        try {
            return second != null && MessageDigest.isEqual(first, second)
        } finally {
            first.fill(0)
            second?.fill(0)
        }
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(KeystoreTool.ID)
    }

    private fun text(key: String) = Messages.text("utility.${KeystoreTool.ID}.$key")
}
