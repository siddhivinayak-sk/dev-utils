package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.PublicKeyData
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import java.util.Base64

internal data class SecretRow(
    val role: String,
    val format: KeyFormat,
    val bytes: ByteArray
)

internal object ConfigurationCodec {

    const val ROLE_SYMMETRIC = "SYMMETRIC"
    const val ROLE_PRIVATE = "PRIVATE"
    const val ROLE_PASSWORD = "PASSWORD"

    private const val KIND_SYMMETRIC = "SYMMETRIC"
    private const val KIND_PUBLIC_ONLY = "PUBLIC_ONLY"
    private const val KIND_PRIVATE_ONLY = "PRIVATE_ONLY"
    private const val KIND_PAIR = "PAIR"
    private const val KIND_CERTIFICATE = "CERTIFICATE"
    private const val KIND_PASSWORD = "PASSWORD"

    private const val PARAM_TYPE = "t"
    private const val PARAM_VALUE = "v"
    private const val PARAM_ENCODING = "e"
    private const val TYPE_TEXT = "text"
    private const val TYPE_INTEGER = "int"
    private const val TYPE_BOOL = "bool"
    private const val TYPE_BYTES = "bytes"
    private const val TYPE_CHOICE = "choice"

    private const val META_FINGERPRINT = "fingerprint"
    private const val META_BIT_LENGTH = "bitLength"
    private const val META_CHAIN = "chain"

    fun encodeParameters(parameters: ParameterValues): String {
        val root = LinkedHashMap<String, Any?>()
        for ((name, value) in parameters.values) {
            root[name] = encodeParameter(value)
        }
        return Json.write(root)
    }

    fun decodeParameters(json: String): ParameterValues {
        val root = Json.parse(json) as? Map<*, *>
            ?: throw IllegalArgumentException("Parameters are not a JSON object")
        val values = LinkedHashMap<String, ParameterValue>()
        for ((name, encoded) in root) {
            values[name.toString()] = decodeParameter(encoded)
        }
        return ParameterValues(values)
    }

    fun keyKind(material: KeyMaterial?): String? =
        when (material) {
            null -> null
            is KeyMaterial.Symmetric -> KIND_SYMMETRIC
            is KeyMaterial.PublicOnly -> KIND_PUBLIC_ONLY
            is KeyMaterial.PrivateOnly -> KIND_PRIVATE_ONLY
            is KeyMaterial.Pair -> KIND_PAIR
            is KeyMaterial.Certificate -> KIND_CERTIFICATE
            is KeyMaterial.Password -> KIND_PASSWORD
        }

    fun publicFormat(material: KeyMaterial?): String? =
        publicKeyData(material)?.format?.name

    fun publicBytes(material: KeyMaterial?): ByteArray? =
        publicKeyData(material)?.encoded

    fun encodeKeyMeta(material: KeyMaterial?): String? {
        val meta = LinkedHashMap<String, Any?>()
        publicKeyData(material)?.let { meta[META_FINGERPRINT] = it.fingerprintSha256 }
        if (material is KeyMaterial.Symmetric) {
            meta[META_BIT_LENGTH] = material.bitLength.toLong()
        }
        if (material is KeyMaterial.Certificate) {
            meta[META_CHAIN] = material.chain.map { encodeBytes(it) }
        }
        return if (meta.isEmpty()) null else Json.write(meta)
    }

    fun secretsOf(material: KeyMaterial?): List<SecretRow> =
        when (material) {
            null, is KeyMaterial.PublicOnly -> emptyList()
            is KeyMaterial.Symmetric -> listOf(secretRow(ROLE_SYMMETRIC, material.secret))
            is KeyMaterial.PrivateOnly -> listOf(secretRow(ROLE_PRIVATE, material.privateKey))
            is KeyMaterial.Pair -> listOf(secretRow(ROLE_PRIVATE, material.privateKey))
            is KeyMaterial.Password -> listOf(secretRow(ROLE_PASSWORD, material.secret))
            is KeyMaterial.Certificate ->
                material.privateKey?.let { listOf(secretRow(ROLE_PRIVATE, it)) } ?: emptyList()
        }

    fun buildKeyMaterial(
        kind: String?,
        publicFormat: String?,
        publicBytes: ByteArray?,
        metaJson: String?,
        secrets: Map<String, SecretMaterial>
    ): KeyMaterial? {
        if (kind == null) return null
        val meta = metaJson?.let { Json.parse(it) as? Map<*, *> } ?: emptyMap<Any?, Any?>()
        return when (kind) {
            KIND_SYMMETRIC -> KeyMaterial.Symmetric(
                secret = requireSecret(secrets, ROLE_SYMMETRIC),
                bitLength = (meta[META_BIT_LENGTH] as? Long)?.toInt() ?: 0
            )
            KIND_PUBLIC_ONLY -> KeyMaterial.PublicOnly(
                publicKey = buildPublicKey(publicFormat, publicBytes, meta)
            )
            KIND_PRIVATE_ONLY -> KeyMaterial.PrivateOnly(
                privateKey = requireSecret(secrets, ROLE_PRIVATE)
            )
            KIND_PAIR -> KeyMaterial.Pair(
                publicKey = buildPublicKey(publicFormat, publicBytes, meta),
                privateKey = requireSecret(secrets, ROLE_PRIVATE)
            )
            KIND_CERTIFICATE -> KeyMaterial.Certificate(
                chain = decodeChain(meta),
                privateKey = secrets[ROLE_PRIVATE]
            )
            KIND_PASSWORD -> KeyMaterial.Password(
                secret = requireSecret(secrets, ROLE_PASSWORD)
            )
            else -> throw IllegalArgumentException("Unknown key kind $kind")
        }
    }

    private fun encodeParameter(value: ParameterValue): Map<String, Any?> =
        when (value) {
            is ParameterValue.Text -> mapOf(PARAM_TYPE to TYPE_TEXT, PARAM_VALUE to value.value)
            is ParameterValue.Integer -> mapOf(PARAM_TYPE to TYPE_INTEGER, PARAM_VALUE to value.value)
            is ParameterValue.Bool -> mapOf(PARAM_TYPE to TYPE_BOOL, PARAM_VALUE to value.value)
            is ParameterValue.Choice -> mapOf(PARAM_TYPE to TYPE_CHOICE, PARAM_VALUE to value.value)
            is ParameterValue.Bytes -> mapOf(
                PARAM_TYPE to TYPE_BYTES,
                PARAM_VALUE to encodeBytes(value.value),
                PARAM_ENCODING to value.encoding.name
            )
        }

    private fun decodeParameter(encoded: Any?): ParameterValue {
        val entry = encoded as? Map<*, *>
            ?: throw IllegalArgumentException("Parameter entry is not a JSON object")
        return when (val type = entry[PARAM_TYPE]) {
            TYPE_TEXT -> ParameterValue.Text(stringField(entry, PARAM_VALUE))
            TYPE_INTEGER -> ParameterValue.Integer(longField(entry, PARAM_VALUE))
            TYPE_BOOL -> ParameterValue.Bool(entry[PARAM_VALUE] as Boolean)
            TYPE_CHOICE -> ParameterValue.Choice(stringField(entry, PARAM_VALUE))
            TYPE_BYTES -> ParameterValue.Bytes(
                value = decodeBytes(stringField(entry, PARAM_VALUE)),
                encoding = DataEncoding.valueOf(stringField(entry, PARAM_ENCODING))
            )
            else -> throw IllegalArgumentException("Unknown parameter type $type")
        }
    }

    private fun buildPublicKey(
        format: String?,
        bytes: ByteArray?,
        meta: Map<*, *>
    ): PublicKeyData {
        val encoded = bytes ?: throw IllegalArgumentException("Missing public key bytes")
        val formatName = format ?: throw IllegalArgumentException("Missing public key format")
        return PublicKeyData(
            encoded = encoded,
            format = KeyFormat.valueOf(formatName),
            fingerprintSha256 = meta[META_FINGERPRINT] as? String ?: ""
        )
    }

    private fun decodeChain(meta: Map<*, *>): List<ByteArray> {
        val chain = meta[META_CHAIN] as? List<*> ?: return emptyList()
        return chain.map { decodeBytes(it.toString()) }
    }

    private fun publicKeyData(material: KeyMaterial?): PublicKeyData? =
        when (material) {
            is KeyMaterial.PublicOnly -> material.publicKey
            is KeyMaterial.Pair -> material.publicKey
            else -> null
        }

    private fun secretRow(role: String, secret: SecretMaterial): SecretRow =
        SecretRow(role, secret.representation, secret.bytes)

    private fun requireSecret(secrets: Map<String, SecretMaterial>, role: String): SecretMaterial =
        secrets[role] ?: throw IllegalArgumentException("Missing secret for role $role")

    private fun stringField(entry: Map<*, *>, field: String): String =
        entry[field] as? String ?: throw IllegalArgumentException("Missing string field $field")

    private fun longField(entry: Map<*, *>, field: String): Long =
        entry[field] as? Long ?: throw IllegalArgumentException("Missing integer field $field")

    private fun encodeBytes(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(bytes)

    private fun decodeBytes(text: String): ByteArray =
        Base64.getDecoder().decode(text)
}
