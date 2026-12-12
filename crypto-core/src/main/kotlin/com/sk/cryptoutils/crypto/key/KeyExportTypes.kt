package com.sk.cryptoutils.crypto.key

import com.sk.cryptoutils.crypto.spi.KeyFormat
import java.nio.charset.StandardCharsets

enum class KeyScope { AUTO, PUBLIC, PRIVATE, CERTIFICATE, SYMMETRIC }

enum class PemBlockType {
    AUTO,
    PKCS1,
    PKCS8,
    ENCRYPTED_PKCS8,
    SUBJECT_PUBLIC_KEY_INFO,
    SEC1,
    DSA_TRADITIONAL,
    CERTIFICATE
}

enum class KeyEncryptionProfile { COMPATIBILITY, PBKDF2_SHA256 }

data class KeyEncryption(
    val password: CharArray,
    val profile: KeyEncryptionProfile = KeyEncryptionProfile.COMPATIBILITY
)

data class KeystoreOptions(
    val alias: String = "key",
    val storePassword: CharArray,
    val keyPassword: CharArray? = null,
    val certificateSubject: String = "CN=crypto-utils"
)

data class JwkParameters(
    val kid: String? = null,
    val use: String? = null,
    val alg: String? = null,
    val keyOps: List<String> = emptyList(),
    val publicOnly: Boolean = false
)

data class KeyExportRequest(
    val format: KeyFormat,
    val scope: KeyScope = KeyScope.AUTO,
    val pemBlock: PemBlockType = PemBlockType.AUTO,
    val encryption: KeyEncryption? = null,
    val keystore: KeystoreOptions? = null,
    val jwk: JwkParameters = JwkParameters()
)

data class KeyExportResult(
    val bytes: ByteArray,
    val format: KeyFormat,
    val textual: Boolean
) {
    fun asText(): String = String(bytes, StandardCharsets.UTF_8)
}
