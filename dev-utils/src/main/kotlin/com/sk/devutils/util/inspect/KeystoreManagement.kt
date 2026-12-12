package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.UnrecoverableEntryException
import java.util.concurrent.CancellationException
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal object KeystoreManagement {
    fun modify(store: KeyStore, type: String, request: UtilityRequest): UtilityResult {
        val options = request.options
        val action = options.getValue(KeystoreTool.ACTION)
        val alias = options[KeystoreTool.ALIAS].orEmpty()
        val aliases = store.aliases().toList().sorted()
        if (action != KeystoreTool.CHANGE_STORE_PASSWORD && action != KeystoreTool.IMPORT_PASSWORD) {
            require(alias in aliases) { text("error.aliasMissing") }
        }
        if (action == KeystoreTool.IMPORT_PASSWORD) {
            require(!store.containsAlias(alias)) { text("error.renameCollision") }
        }
        if (action == KeystoreTool.CHANGE_KEY_PASSWORD) {
            require(store.isKeyEntry(alias)) { text("error.notKeyEntry") }
        }
        val newAlias = options[KeystoreTool.NEW_ALIAS].orEmpty()
        if (action == KeystoreTool.RENAME) {
            require(KeystoreTool.validNewAlias(newAlias)) { text("error.newAlias") }
            require(!store.containsAlias(newAlias)) { text("error.renameCollision") }
        }
        val retained = if (action == KeystoreTool.DELETE) aliases.filterNot { it == alias } else aliases
        val overrides = KeystoreMigration.passwordOverrides(options[KeystoreTool.SOURCE_KEY_PASSWORDS].orEmpty())
        require(overrides.keys.all { it in retained && store.isKeyEntry(it) }) { text("error.passwordAliases") }
        val passwords = linkedMapOf<String, CharArray>()
        val entries = linkedMapOf<String, KeyStore.Entry>()
        val storePassword = (if (action == KeystoreTool.CHANGE_STORE_PASSWORD) options[KeystoreTool.NEW_PASSWORD]
            else options[KeystoreTool.PASSWORD]).orEmpty().toCharArray()
        try {
            for (name in retained) {
                checkCancelled(request)
                val entry = if (store.isCertificateEntry(name)) {
                    store.getEntry(name, null)
                } else if (store.isKeyEntry(name)) {
                    val password = (overrides[name] ?: options[KeystoreTool.SOURCE_KEY_PASSWORD].orEmpty()).toCharArray()
                    passwords[name] = password
                    try {
                        KeystoreMigration.withPassword(password) { store.getEntry(name, it) }
                    } catch (failure: UnrecoverableEntryException) {
                        throw IllegalArgumentException(text("error.entryPassword"), failure)
                    }
                } else {
                    throw IllegalArgumentException(text("error.unsupportedEntry"))
                }
                require(entry is KeyStore.PrivateKeyEntry || entry is KeyStore.SecretKeyEntry ||
                    entry is KeyStore.TrustedCertificateEntry) { text("error.unsupportedEntry") }
                entries[name] = entry
            }
            checkCancelled(request)
            var actualAlias: String? = null
            if (action == KeystoreTool.RENAME) {
                val entry = entries.getValue(alias)
                try {
                    if (entry is KeyStore.TrustedCertificateEntry) store.setEntry(newAlias, entry, null)
                    else KeystoreMigration.withPassword(passwords.getValue(alias)) { store.setEntry(newAlias, entry, it) }
                } catch (failure: KeyStoreException) {
                    throw IllegalArgumentException(text("error.destinationEntry"), failure)
                }
                actualAlias = (store.aliases().toList().toSet() - aliases.toSet()).singleOrNull()
                require(actualAlias != null) { text("error.verify") }
                entries.remove(alias)
                entries[actualAlias] = entry
                passwords.remove(alias)?.let { passwords[actualAlias] = it }
            }
            if (action == KeystoreTool.DELETE || action == KeystoreTool.RENAME) store.deleteEntry(alias)
            if (action == KeystoreTool.CHANGE_KEY_PASSWORD) {
                passwords.put(alias, options.getValue(KeystoreTool.NEW_PASSWORD).toCharArray())?.fill('\u0000')
                try {
                    KeystoreMigration.withPassword(passwords.getValue(alias)) { store.setEntry(alias, entries.getValue(alias), it) }
                } catch (failure: KeyStoreException) {
                    throw IllegalArgumentException(text("error.destinationEntry"), failure)
                }
            }
            if (action == KeystoreTool.IMPORT_PASSWORD) {
                val value = options.getValue(KeystoreTool.IMPORT_VALUE).toCharArray()
                val expected = options.getValue(KeystoreTool.IMPORT_VALUE).toByteArray(Charsets.UTF_8)
                val spec = PBEKeySpec(value)
                try {
                    val secret = try {
                        if ((options[KeystoreTool.IMPORT_FORMAT] ?: KeystoreTool.PBE) == KeystoreTool.PBE) {
                            SecretKeyFactory.getInstance("PBE").generateSecret(spec)
                        } else {
                            SecretKeySpec(expected, "HmacSHA256")
                        }
                    } catch (failure: GeneralSecurityException) {
                        throw IllegalArgumentException(text("error.importProvider"), failure)
                    }
                    val encoded = secret.encoded
                    try {
                        require(encoded != null && MessageDigest.isEqual(expected, encoded)) { text("error.importEncoding") }
                    } finally {
                        encoded?.fill(0)
                    }
                    val entry = KeyStore.SecretKeyEntry(secret)
                    val protection = options.getValue(KeystoreTool.NEW_PASSWORD).toCharArray()
                    passwords[alias] = protection
                    try {
                        KeystoreMigration.withPassword(protection) { store.setEntry(alias, entry, it) }
                    } catch (failure: KeyStoreException) {
                        throw IllegalArgumentException(text("error.destinationEntry"), failure)
                    }
                    actualAlias = (store.aliases().toList().toSet() - aliases.toSet()).singleOrNull()
                    require(actualAlias != null) { text("error.verify") }
                    if (actualAlias != alias) passwords[actualAlias] = passwords.remove(alias)!!
                    entries[actualAlias] = entry
                } finally {
                    value.fill('\u0000')
                    expected.fill(0)
                    spec.clearPassword()
                }
            }
            checkCancelled(request)
            val bytes = ByteArrayOutputStream().also { store.store(it, storePassword) }.toByteArray()
            val verified = KeyStore.getInstance(type)
            verified.load(ByteArrayInputStream(bytes), storePassword)
            require(verified.aliases().toList().toSet() == entries.keys) { text("error.verify") }
            for ((name, expected) in entries) {
                checkCancelled(request)
                val actual = if (expected is KeyStore.TrustedCertificateEntry) verified.getEntry(name, null)
                    else KeystoreMigration.withPassword(passwords.getValue(name)) { verified.getEntry(name, it) }
                require(KeystoreMigration.sameEntry(expected, actual)) { text("error.verify") }
            }
            checkCancelled(request)
            val details = linkedMapOf("type" to type, "action" to action, "entries" to entries.size.toString())
            if (action != KeystoreTool.CHANGE_STORE_PASSWORD) details["alias"] = alias
            if (actualAlias != null) details["newAlias"] = actualAlias
            if (action == KeystoreTool.IMPORT_PASSWORD) details["format"] = options[KeystoreTool.IMPORT_FORMAT] ?: KeystoreTool.PBE
            return UtilityResult(bytes, SyntaxStyle.NONE, details,
                listOf(text("warning.management"), text("warning.sensitiveOutput")) +
                    if (type == KeystoreTool.PKCS12) listOf(text("warning.integrity")) else emptyList(),
                null, OutputKind.BINARY, if (type == KeystoreTool.JKS) "jks" else "p12",
                if (type == KeystoreTool.JKS) "application/octet-stream" else "application/x-pkcs12")
        } finally {
            storePassword.fill('\u0000')
            passwords.values.forEach { it.fill('\u0000') }
        }
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(KeystoreTool.ID)
    }

    private fun text(key: String) = Messages.text("utility.${KeystoreTool.ID}.$key")
}
