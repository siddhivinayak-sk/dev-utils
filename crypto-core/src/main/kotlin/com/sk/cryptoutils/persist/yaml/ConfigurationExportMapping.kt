package com.sk.cryptoutils.persist.yaml

import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.PublicKeyData
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.persist.secret.PassphraseSealer
import java.security.SecureRandom
import java.util.Base64

data class SecretEntry(val role: String, val secret: SecretMaterial)

object ConfigurationExportMapping {

    const val ROLE_SYMMETRIC = "SYMMETRIC"
    const val ROLE_PRIVATE = "PRIVATE"
    const val ROLE_PASSWORD = "PASSWORD"
    const val ROLE_CERTIFICATE = "CERTIFICATE"

    const val PROTECTION_PLAINTEXT = "PLAINTEXT"
    const val PROTECTION_AESGCM = "AESGCM"

    private const val TYPE_TEXT = "text"
    private const val TYPE_INTEGER = "int"
    private const val TYPE_BOOL = "bool"
    private const val TYPE_BYTES = "bytes"
    private const val TYPE_CHOICE = "choice"

    private val encoder: Base64.Encoder = Base64.getEncoder()
    private val decoder: Base64.Decoder = Base64.getDecoder()

    fun toExportParameters(values: ParameterValues): Map<String, ExportParameter> {
        val result = sortedMapOf<String, ExportParameter>()
        for ((name, value) in values.values) {
            result[name] = toExportParameter(value)
        }
        return result
    }

    fun fromExportParameters(parameters: Map<String, ExportParameter>): ParameterValues {
        val values = LinkedHashMap<String, ParameterValue>()
        for ((name, parameter) in parameters) {
            values[name] = fromExportParameter(parameter)
        }
        return ParameterValues(values)
    }

    fun toExportPublicKey(material: KeyMaterial?): ExportPublicKey? =
        when (material) {
            is KeyMaterial.PublicOnly -> fromPublicKeyData(material.publicKey)
            is KeyMaterial.Pair -> fromPublicKeyData(material.publicKey)
            is KeyMaterial.Certificate -> certificatePublicKey(material)
            else -> null
        }

    fun secretRoles(material: KeyMaterial?): List<SecretEntry> =
        when (material) {
            null, is KeyMaterial.PublicOnly -> emptyList()
            is KeyMaterial.Symmetric -> listOf(SecretEntry(ROLE_SYMMETRIC, material.secret))
            is KeyMaterial.PrivateOnly -> listOf(SecretEntry(ROLE_PRIVATE, material.privateKey))
            is KeyMaterial.Pair -> listOf(SecretEntry(ROLE_PRIVATE, material.privateKey))
            is KeyMaterial.Password -> listOf(SecretEntry(ROLE_PASSWORD, material.secret))
            is KeyMaterial.Certificate ->
                material.privateKey?.let { listOf(SecretEntry(ROLE_CERTIFICATE, it)) } ?: emptyList()
        }

    fun toKeyMaterial(
        publicKey: ExportPublicKey?,
        secrets: Map<String, SecretMaterial>
    ): KeyMaterial? {
        val public = publicKey?.let { toPublicKeyData(it) }
        return when {
            secrets.containsKey(ROLE_SYMMETRIC) -> {
                val secret = secrets.getValue(ROLE_SYMMETRIC)
                KeyMaterial.Symmetric(secret, secret.bytes.size * 8)
            }
            secrets.containsKey(ROLE_PASSWORD) ->
                KeyMaterial.Password(secrets.getValue(ROLE_PASSWORD))
            secrets.containsKey(ROLE_CERTIFICATE) ->
                KeyMaterial.Certificate(
                    chain = public?.let { listOf(it.encoded) } ?: emptyList(),
                    privateKey = secrets.getValue(ROLE_CERTIFICATE)
                )
            secrets.containsKey(ROLE_PRIVATE) -> {
                val secret = secrets.getValue(ROLE_PRIVATE)
                if (public != null) {
                    KeyMaterial.Pair(public, secret)
                } else {
                    KeyMaterial.PrivateOnly(secret)
                }
            }
            public != null -> KeyMaterial.PublicOnly(public)
            else -> null
        }
    }

    fun excludedSecret(): ExportSecret =
        ExportSecret(
            present = false,
            protection = null,
            format = null,
            value = null,
            kdfSalt = null,
            nonce = null
        )

    fun plaintextSecret(secret: SecretMaterial): ExportSecret =
        ExportSecret(
            present = true,
            protection = PROTECTION_PLAINTEXT,
            format = secret.representation.name,
            value = encoder.encodeToString(secret.bytes),
            kdfSalt = null,
            nonce = null
        )

    fun encryptedSecret(
        secret: SecretMaterial,
        key: ByteArray,
        salt: ByteArray,
        random: SecureRandom
    ): ExportSecret {
        val sealed = PassphraseSealer.seal(key, secret.bytes, random)
        return ExportSecret(
            present = true,
            protection = PROTECTION_AESGCM,
            format = secret.representation.name,
            value = encoder.encodeToString(sealed.bytes),
            kdfSalt = encoder.encodeToString(salt),
            nonce = encoder.encodeToString(sealed.nonce)
        )
    }

    fun revealSecret(secret: ExportSecret, key: ByteArray?): SecretMaterial {
        require(secret.present) { "Secret is not present in the export" }
        val format = KeyFormat.valueOf(requireField(secret.format, "format"))
        val value = decoder.decode(requireField(secret.value, "value"))
        return when (secret.protection) {
            PROTECTION_PLAINTEXT -> SecretMaterial(value, format)
            PROTECTION_AESGCM -> {
                val derived = key ?: throw IllegalArgumentException("Missing export key for sealed secret")
                val nonce = decoder.decode(requireField(secret.nonce, "nonce"))
                SecretMaterial(PassphraseSealer.open(derived, PassphraseSealer.Sealed(nonce, value)), format)
            }
            else -> throw IllegalArgumentException("Unknown secret protection ${secret.protection}")
        }
    }

    fun newKdfSalt(random: SecureRandom): ByteArray = PassphraseSealer.newSalt(random)

    fun deriveExportKey(passphrase: CharArray, salt: ByteArray): ByteArray =
        PassphraseSealer.deriveKey(passphrase, salt)

    fun exportSaltOf(secrets: Map<String, ExportSecret>): ByteArray? {
        val sealed = secrets.values.firstOrNull { it.protection == PROTECTION_AESGCM } ?: return null
        val salt = sealed.kdfSalt ?: return null
        return decoder.decode(salt)
    }

    private fun toExportParameter(value: ParameterValue): ExportParameter =
        when (value) {
            is ParameterValue.Text -> ExportParameter(TYPE_TEXT, value.value, null)
            is ParameterValue.Integer -> ExportParameter(TYPE_INTEGER, value.value.toString(), null)
            is ParameterValue.Bool -> ExportParameter(TYPE_BOOL, value.value.toString(), null)
            is ParameterValue.Choice -> ExportParameter(TYPE_CHOICE, value.value, null)
            is ParameterValue.Bytes -> ExportParameter(
                TYPE_BYTES,
                encoder.encodeToString(value.value),
                value.encoding.name
            )
        }

    private fun fromExportParameter(parameter: ExportParameter): ParameterValue =
        when (parameter.type) {
            TYPE_TEXT -> ParameterValue.Text(parameter.value)
            TYPE_INTEGER -> ParameterValue.Integer(parameter.value.toLong())
            TYPE_BOOL -> ParameterValue.Bool(parameter.value.toBooleanStrict())
            TYPE_CHOICE -> ParameterValue.Choice(parameter.value)
            TYPE_BYTES -> ParameterValue.Bytes(
                decoder.decode(parameter.value),
                DataEncoding.valueOf(requireField(parameter.encoding, "encoding"))
            )
            else -> throw IllegalArgumentException("Unknown parameter type ${parameter.type}")
        }

    private fun fromPublicKeyData(data: PublicKeyData): ExportPublicKey =
        ExportPublicKey(
            format = data.format.name,
            value = encoder.encodeToString(data.encoded),
            fingerprintSha256 = data.fingerprintSha256
        )

    private fun toPublicKeyData(data: ExportPublicKey): PublicKeyData =
        PublicKeyData(
            encoded = decoder.decode(data.value),
            format = KeyFormat.valueOf(data.format),
            fingerprintSha256 = data.fingerprintSha256
        )

    private fun certificatePublicKey(material: KeyMaterial.Certificate): ExportPublicKey? {
        val leaf = material.chain.firstOrNull() ?: return null
        return ExportPublicKey(
            format = KeyFormat.DER.name,
            value = encoder.encodeToString(leaf),
            fingerprintSha256 = ""
        )
    }

    private fun requireField(value: String?, name: String): String =
        value ?: throw IllegalArgumentException("Missing field $name")
}
