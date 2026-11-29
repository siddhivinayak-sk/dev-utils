package com.sk.cryptoutils.persist.secret

import com.sk.cryptoutils.crypto.spi.KeyFormat

enum class SecretProtection { PLAINTEXT, AESGCM }

data class StoredSecret(
    val protection: SecretProtection,
    val format: KeyFormat,
    val bytes: ByteArray,
    val salt: ByteArray?,
    val nonce: ByteArray?
)
