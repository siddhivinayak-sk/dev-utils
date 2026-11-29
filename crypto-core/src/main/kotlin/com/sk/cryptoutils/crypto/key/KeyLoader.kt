package com.sk.cryptoutils.crypto.key

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.PublicKeyData
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.jwk.JWK
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.OctetKeyPair
import com.nimbusds.jose.jwk.OctetSequenceKey
import com.nimbusds.jose.jwk.RSAKey
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.cert.CertificateFactory
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.edec.EdECObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.pkcs.RSAPrivateKey as Asn1RsaPrivateKey
import org.bouncycastle.asn1.pkcs.RSAPublicKey as Asn1RsaPublicKey
import org.bouncycastle.asn1.sec.ECPrivateKey as Asn1EcPrivateKey
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.Ed448PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed448PublicKeyParameters
import org.bouncycastle.crypto.params.RSAKeyParameters
import org.bouncycastle.crypto.params.RSAPrivateCrtKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.params.X448PrivateKeyParameters
import org.bouncycastle.crypto.params.X448PublicKeyParameters
import org.bouncycastle.crypto.util.PrivateKeyFactory
import org.bouncycastle.crypto.util.SubjectPublicKeyInfoFactory
import org.bouncycastle.openssl.PEMEncryptedKeyPair
import org.bouncycastle.openssl.PEMKeyPair
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import org.bouncycastle.openssl.jcajce.JceOpenSSLPKCS8DecryptorProviderBuilder
import org.bouncycastle.openssl.jcajce.JcePEMDecryptorProviderBuilder
import org.bouncycastle.pkcs.PKCS8EncryptedPrivateKeyInfo

class KeyLoader {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    private val provider = CryptoProviderRegistry.providerName
    private val converter = JcaPEMKeyConverter().setProvider(provider)
    private val certFactory = CertificateFactory.getInstance("X.509")

    private class InteractionNeeded(val interaction: RequiredInteraction) : RuntimeException()

    fun load(source: KeySource, hints: KeyLoadHints = KeyLoadHints()): KeyLoadResult {
        val bytes = readBytes(source)
        val text = readText(source, bytes)
        val attempts = mutableListOf<FormatAttempt>()
        unarmoredDer(text)?.let { der ->
            try {
                return loadDer(der, hints)
            } catch (needed: InteractionNeeded) {
                return KeyLoadResult(null, null, emptyList(), needed.interaction)
            } catch (failure: Exception) {
                attempts += FormatAttempt(KeyFormat.DER, failure.message ?: failure.javaClass.simpleName)
            }
        }
        for (format in detectOrder(bytes, text)) {
            try {
                return dispatch(format, bytes, text, hints)
            } catch (needed: InteractionNeeded) {
                return KeyLoadResult(null, null, emptyList(), needed.interaction)
            } catch (failure: Exception) {
                attempts += FormatAttempt(format, failure.message ?: failure.javaClass.simpleName)
            }
        }
        return KeyLoadResult(null, null, attempts)
    }

    private fun dispatch(
        format: KeyFormat,
        bytes: ByteArray,
        text: String?,
        hints: KeyLoadHints
    ): KeyLoadResult = when (format) {
        KeyFormat.PEM -> loadPem(requireText(text), hints)
        KeyFormat.JWK -> loadJwk(requireText(text), hints)
        KeyFormat.JWK_SET -> loadJwkSet(requireText(text), hints)
        KeyFormat.PKCS12 -> loadKeystore(KeyFormat.PKCS12, "PKCS12", bytes, hints)
        KeyFormat.JKS -> loadKeystore(KeyFormat.JKS, "JKS", bytes, hints)
        KeyFormat.DER -> loadDer(bytes, hints)
        KeyFormat.RAW_HEX -> loadRawHex(requireText(text))
        KeyFormat.RAW_BASE64 -> loadRawBase64(requireText(text))
    }

    private fun readBytes(source: KeySource): ByteArray = when (source) {
        is KeySource.File -> java.nio.file.Files.readAllBytes(source.path)
        is KeySource.Text -> source.content.toByteArray(StandardCharsets.UTF_8)
    }

    private fun readText(source: KeySource, bytes: ByteArray): String? = when (source) {
        is KeySource.Text -> source.content
        is KeySource.File -> runCatching { String(bytes, StandardCharsets.UTF_8) }.getOrNull()
    }

    private fun requireText(text: String?): String =
        text ?: throw IllegalArgumentException("Textual content is not available")

    private fun detectOrder(bytes: ByteArray, text: String?): List<KeyFormat> {
        val trimmed = text?.trim()
        if (trimmed != null && trimmed.contains("-----BEGIN")) {
            return listOf(KeyFormat.PEM)
        }
        if (trimmed != null && trimmed.startsWith("{")) {
            return if (Regex("\"keys\"\\s*:").containsMatchIn(trimmed)) {
                listOf(KeyFormat.JWK_SET, KeyFormat.JWK)
            } else {
                listOf(KeyFormat.JWK, KeyFormat.JWK_SET)
            }
        }
        val order = mutableListOf<KeyFormat>()
        if (trimmed != null) {
            when {
                isHex(trimmed) -> order.add(KeyFormat.RAW_HEX)
                isBase64(trimmed) -> order.add(KeyFormat.RAW_BASE64)
            }
        }
        when {
            hasJksMagic(bytes) -> order.addAll(listOf(KeyFormat.JKS, KeyFormat.PKCS12, KeyFormat.DER))
            startsWithDerSequence(bytes) -> order.addAll(listOf(KeyFormat.DER, KeyFormat.PKCS12, KeyFormat.JKS))
        }
        if (order.isEmpty()) {
            order.addAll(listOf(KeyFormat.DER, KeyFormat.PKCS12, KeyFormat.JKS))
        }
        return order
    }

    private fun unarmoredDer(text: String?): ByteArray? {
        val trimmed = text?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.contains("-----BEGIN") || trimmed.startsWith("{") || isHex(trimmed) || !isBase64(trimmed)) {
            return null
        }
        val decoded = runCatching { Base64.getDecoder().decode(trimmed.filterNot { it.isWhitespace() }) }.getOrNull()
            ?: return null
        if (!startsWithDerSequence(decoded)) return null
        return decoded.takeIf { runCatching { ASN1Primitive.fromByteArray(it) }.isSuccess }
    }

    private fun hasJksMagic(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0].toInt() and 0xFF == 0xFE &&
            bytes[1].toInt() and 0xFF == 0xED &&
            bytes[2].toInt() and 0xFF == 0xFE &&
            bytes[3].toInt() and 0xFF == 0xED

    private fun startsWithDerSequence(bytes: ByteArray): Boolean =
        bytes.isNotEmpty() && bytes[0].toInt() and 0xFF == 0x30

    private fun isHex(text: String): Boolean {
        val stripped = text.filterNot { it.isWhitespace() }
        return stripped.isNotEmpty() && stripped.length % 2 == 0 &&
            stripped.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }

    private fun isBase64(text: String): Boolean {
        val stripped = text.filterNot { it.isWhitespace() }
        return stripped.isNotEmpty() &&
            stripped.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' || it == '=' }
    }

    private fun loadPem(text: String, hints: KeyLoadHints): KeyLoadResult {
        val keyPairs = mutableListOf<java.security.KeyPair>()
        val privateKeys = mutableListOf<PrivateKey>()
        val publicKeys = mutableListOf<PublicKey>()
        val certificates = mutableListOf<ByteArray>()
        PEMParser(StringReader(text)).use { parser ->
            var obj = parser.readObject()
            while (obj != null) {
                consumePemObject(obj, hints, keyPairs, privateKeys, publicKeys, certificates)
                obj = parser.readObject()
            }
        }
        return assemble(KeyFormat.PEM, keyPairs, privateKeys, publicKeys, certificates)
    }

    private fun consumePemObject(
        obj: Any,
        hints: KeyLoadHints,
        keyPairs: MutableList<java.security.KeyPair>,
        privateKeys: MutableList<PrivateKey>,
        publicKeys: MutableList<PublicKey>,
        certificates: MutableList<ByteArray>
    ) {
        when (obj) {
            is PEMKeyPair -> keyPairs.add(converter.getKeyPair(obj))
            is PrivateKeyInfo -> privateKeys.add(converter.getPrivateKey(obj))
            is PEMEncryptedKeyPair -> {
                val password = requirePassword(hints, KeyFormat.PEM)
                val decryptor = JcePEMDecryptorProviderBuilder().setProvider(provider).build(password)
                keyPairs.add(converter.getKeyPair(obj.decryptKeyPair(decryptor)))
            }
            is PKCS8EncryptedPrivateKeyInfo -> {
                val password = requirePassword(hints, KeyFormat.PEM)
                val decryptor = JceOpenSSLPKCS8DecryptorProviderBuilder().setProvider(provider).build(password)
                privateKeys.add(converter.getPrivateKey(obj.decryptPrivateKeyInfo(decryptor)))
            }
            is SubjectPublicKeyInfo -> publicKeys.add(converter.getPublicKey(obj))
            is X509CertificateHolder -> certificates.add(obj.encoded)
            is Asn1RsaPublicKey -> {
                val info = SubjectPublicKeyInfo(
                    AlgorithmIdentifier(PKCSObjectIdentifiers.rsaEncryption, org.bouncycastle.asn1.DERNull.INSTANCE),
                    obj
                )
                publicKeys.add(converter.getPublicKey(info))
            }
            else -> throw IllegalArgumentException("Unsupported PEM object: ${obj.javaClass.simpleName}")
        }
    }

    private fun loadDer(bytes: ByteArray, hints: KeyLoadHints): KeyLoadResult {
        runCatching { return certificateResult(KeyFormat.DER, listOf(bytes)) }
        runCatching {
            val info = PrivateKeyInfo.getInstance(ASN1Primitive.fromByteArray(bytes))
            val priv = converter.getPrivateKey(info)
            return privateKeyResult(KeyFormat.DER, priv)
        }
        runCatching {
            val info = SubjectPublicKeyInfo.getInstance(ASN1Primitive.fromByteArray(bytes))
            val pub = converter.getPublicKey(info)
            return publicKeyResult(KeyFormat.DER, pub)
        }
        runCatching {
            val rsa = Asn1RsaPrivateKey.getInstance(ASN1Primitive.fromByteArray(bytes))
            val info = PrivateKeyInfo(AlgorithmIdentifier(PKCSObjectIdentifiers.rsaEncryption, DERNull.INSTANCE), rsa)
            return privateKeyResult(KeyFormat.DER, converter.getPrivateKey(info))
        }
        runCatching {
            val ec = Asn1EcPrivateKey.getInstance(ASN1Primitive.fromByteArray(bytes))
            val parameters = requireNotNull(ec.parametersObject) { "The EC private key does not name its curve" }
            val info = PrivateKeyInfo(AlgorithmIdentifier(X9ObjectIdentifiers.id_ecPublicKey, parameters), ec)
            return privateKeyResult(KeyFormat.DER, converter.getPrivateKey(info))
        }
        runCatching {
            val rsa = Asn1RsaPublicKey.getInstance(ASN1Primitive.fromByteArray(bytes))
            val info = SubjectPublicKeyInfo(AlgorithmIdentifier(PKCSObjectIdentifiers.rsaEncryption, DERNull.INSTANCE), rsa)
            return publicKeyResult(KeyFormat.DER, converter.getPublicKey(info))
        }
        val encrypted = PKCS8EncryptedPrivateKeyInfo(bytes)
        val password = requirePassword(hints, KeyFormat.DER)
        val decryptor = JceOpenSSLPKCS8DecryptorProviderBuilder().setProvider(provider).build(password)
        val priv = converter.getPrivateKey(encrypted.decryptPrivateKeyInfo(decryptor))
        return privateKeyResult(KeyFormat.DER, priv)
    }

    private fun loadJwk(text: String, hints: KeyLoadHints): KeyLoadResult =
        materialFromJwk(JWK.parse(text), KeyFormat.JWK)

    private fun loadJwkSet(text: String, hints: KeyLoadHints): KeyLoadResult {
        val keys = JWKSet.parse(text).keys
        if (keys.isEmpty()) {
            throw IllegalArgumentException("JWK Set contains no keys")
        }
        val selected = when {
            keys.size == 1 -> keys.first()
            hints.selectedKid != null -> keys.firstOrNull { it.keyID == hints.selectedKid }
                ?: throw IllegalArgumentException("No key with kid ${hints.selectedKid}")
            else -> throw InteractionNeeded(
                RequiredInteraction(InteractionKind.KID, KeyFormat.JWK_SET, keys.map { it.keyID ?: "" })
            )
        }
        return materialFromJwk(selected, KeyFormat.JWK_SET)
    }

    private fun materialFromJwk(jwk: JWK, format: KeyFormat): KeyLoadResult = when (jwk) {
        is OctetSequenceKey -> symmetricResult(jwk.toByteArray(), KeyFormat.RAW_BASE64, format)
        is RSAKey -> keyPairResult(
            format,
            jwk.toRSAPublicKey(),
            if (jwk.isPrivate) jwk.toPrivateKey() else null
        )
        is ECKey -> keyPairResult(
            format,
            jwk.toECPublicKey(),
            if (jwk.isPrivate) jwk.toPrivateKey() else null
        )
        is OctetKeyPair -> octetKeyPairResult(jwk, format)
        else -> throw IllegalArgumentException("Unsupported JWK key type: ${jwk.keyType}")
    }

    private fun octetKeyPairResult(jwk: OctetKeyPair, format: KeyFormat): KeyLoadResult {
        val x = jwk.decodedX
        val d = if (jwk.isPrivate) jwk.decodedD else null
        val curve = jwk.curve.name
        val publicParams = when (curve) {
            "Ed25519" -> Ed25519PublicKeyParameters(x, 0)
            "Ed448" -> Ed448PublicKeyParameters(x, 0)
            "X25519" -> X25519PublicKeyParameters(x, 0)
            "X448" -> X448PublicKeyParameters(x, 0)
            else -> throw IllegalArgumentException("Unsupported OKP curve: $curve")
        }
        val publicInfo = SubjectPublicKeyInfoFactory.createSubjectPublicKeyInfo(publicParams)
        val publicKey = converter.getPublicKey(publicInfo)
        val privateKey = if (d != null) {
            val privateParams = when (curve) {
                "Ed25519" -> Ed25519PrivateKeyParameters(d, 0)
                "Ed448" -> Ed448PrivateKeyParameters(d, 0)
                "X25519" -> X25519PrivateKeyParameters(d, 0)
                else -> X448PrivateKeyParameters(d, 0)
            }
            val privateInfo = org.bouncycastle.crypto.util.PrivateKeyInfoFactory.createPrivateKeyInfo(privateParams)
            converter.getPrivateKey(privateInfo)
        } else {
            null
        }
        return keyPairResult(format, publicKey, privateKey)
    }

    private fun loadKeystore(
        format: KeyFormat,
        type: String,
        bytes: ByteArray,
        hints: KeyLoadHints
    ): KeyLoadResult {
        val keyStore = if (type == "PKCS12") KeyStore.getInstance(type, provider) else KeyStore.getInstance(type)
        val password = hints.password
        try {
            keyStore.load(ByteArrayInputStream(bytes), password)
        } catch (failure: Exception) {
            if (password == null) {
                throw InteractionNeeded(RequiredInteraction(InteractionKind.PASSWORD, format))
            }
            throw failure
        }
        val entries = keyStore.aliases().toList()
            .filter { keyStore.isKeyEntry(it) || keyStore.isCertificateEntry(it) }
        if (entries.isEmpty()) {
            throw IllegalArgumentException("Keystore contains no usable entries")
        }
        val alias = when {
            hints.alias != null -> hints.alias.takeIf { entries.contains(it) }
                ?: throw IllegalArgumentException("Alias ${hints.alias} is not present")
            entries.size == 1 -> entries.first()
            else -> throw InteractionNeeded(RequiredInteraction(InteractionKind.ALIAS, format, entries))
        }
        return keystoreEntryResult(format, keyStore, alias, password)
    }

    private fun keystoreEntryResult(
        format: KeyFormat,
        keyStore: KeyStore,
        alias: String,
        password: CharArray?
    ): KeyLoadResult {
        if (keyStore.isKeyEntry(alias)) {
            val key = keyStore.getKey(alias, password ?: CharArray(0))
            if (key is PrivateKey) {
                val chain = keyStore.getCertificateChain(alias)?.map { it.encoded } ?: emptyList()
                if (chain.isNotEmpty()) {
                    return certificateResult(format, chain, key)
                }
                return privateKeyResult(format, key)
            }
            return symmetricResult(key.encoded, KeyFormat.RAW_BASE64, format)
        }
        val certificate = keyStore.getCertificate(alias)
            ?: throw IllegalArgumentException("Alias $alias has no certificate")
        return certificateResult(format, listOf(certificate.encoded))
    }

    private fun loadRawHex(text: String): KeyLoadResult {
        val stripped = text.filterNot { it.isWhitespace() }
        require(isHex(stripped)) { "Input is not valid hexadecimal" }
        val bytes = ByteArray(stripped.length / 2)
        for (index in bytes.indices) {
            bytes[index] = stripped.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
        return symmetricResult(bytes, KeyFormat.RAW_HEX, KeyFormat.RAW_HEX)
    }

    private fun loadRawBase64(text: String): KeyLoadResult {
        val stripped = text.filterNot { it.isWhitespace() }
        val bytes = Base64.getDecoder().decode(stripped)
        return symmetricResult(bytes, KeyFormat.RAW_BASE64, KeyFormat.RAW_BASE64)
    }

    private fun assemble(
        format: KeyFormat,
        keyPairs: List<java.security.KeyPair>,
        privateKeys: List<PrivateKey>,
        publicKeys: List<PublicKey>,
        certificates: List<ByteArray>
    ): KeyLoadResult {
        val privateKey = keyPairs.firstOrNull()?.private ?: privateKeys.firstOrNull()
        if (certificates.isNotEmpty()) {
            return certificateResult(format, certificates, privateKey)
        }
        if (privateKey != null) {
            val publicKey = keyPairs.firstOrNull()?.public
                ?: publicKeys.firstOrNull()
                ?: derivePublicKey(privateKey)
            return if (publicKey != null) {
                keyPairResult(format, publicKey, privateKey)
            } else {
                privateKeyResult(format, privateKey)
            }
        }
        val publicKey = publicKeys.firstOrNull()
            ?: throw IllegalArgumentException("No key material found in input")
        return publicKeyResult(format, publicKey)
    }

    private fun keyPairResult(format: KeyFormat, publicKey: PublicKey, privateKey: PrivateKey?): KeyLoadResult {
        val description = describePublic(publicKey, format)
        val publicData = PublicKeyData(publicKey.encoded, KeyFormat.DER, description.publicFingerprintSha256!!)
        val material = if (privateKey != null) {
            KeyMaterial.Pair(publicData, SecretMaterial(privateKey.encoded, KeyFormat.DER))
        } else {
            KeyMaterial.PublicOnly(publicData)
        }
        return KeyLoadResult(material, description, emptyList())
    }

    private fun publicKeyResult(format: KeyFormat, publicKey: PublicKey): KeyLoadResult =
        keyPairResult(format, publicKey, null)

    private fun privateKeyResult(format: KeyFormat, privateKey: PrivateKey): KeyLoadResult {
        val publicKey = derivePublicKey(privateKey)
        if (publicKey != null) {
            return keyPairResult(format, publicKey, privateKey)
        }
        val description = KeyDescription(KeyKind.NONE, privateKey.algorithm, null, null, null, format)
        val material = KeyMaterial.PrivateOnly(SecretMaterial(privateKey.encoded, KeyFormat.DER))
        return KeyLoadResult(material, description, emptyList())
    }

    private fun certificateResult(
        format: KeyFormat,
        chain: List<ByteArray>,
        privateKey: PrivateKey? = null
    ): KeyLoadResult {
        val leaf = certFactory.generateCertificate(ByteArrayInputStream(chain.first()))
        val publicKey = leaf.publicKey
        val base = describePublic(publicKey, format)
        val description = base.copy(keyKind = KeyKind.CERTIFICATE)
        val secret = privateKey?.let { SecretMaterial(it.encoded, KeyFormat.DER) }
        val material = KeyMaterial.Certificate(chain, secret)
        return KeyLoadResult(material, description, emptyList())
    }

    private fun symmetricResult(bytes: ByteArray, representation: KeyFormat, format: KeyFormat): KeyLoadResult {
        val description = KeyDescription(
            KeyKind.SYMMETRIC,
            "RAW",
            bytes.size * 8,
            null,
            fingerprint(bytes),
            format
        )
        val material = KeyMaterial.Symmetric(SecretMaterial(bytes, representation), bytes.size * 8)
        return KeyLoadResult(material, description, emptyList())
    }

    private fun derivePublicKey(privateKey: PrivateKey): PublicKey? {
        val params = runCatching { PrivateKeyFactory.createKey(privateKey.encoded) }.getOrNull() ?: return null
        val publicParams = when (params) {
            is RSAPrivateCrtKeyParameters -> RSAKeyParameters(false, params.modulus, params.publicExponent)
            is ECPrivateKeyParameters -> {
                val domain = params.parameters
                val point = domain.g.multiply(params.d).normalize()
                ECPublicKeyParameters(point, domain)
            }
            is Ed25519PrivateKeyParameters -> params.generatePublicKey()
            is Ed448PrivateKeyParameters -> params.generatePublicKey()
            is X25519PrivateKeyParameters -> params.generatePublicKey()
            is X448PrivateKeyParameters -> params.generatePublicKey()
            else -> return null
        }
        val info = SubjectPublicKeyInfoFactory.createSubjectPublicKeyInfo(publicParams)
        return converter.getPublicKey(info)
    }

    private fun describePublic(publicKey: PublicKey, format: KeyFormat): KeyDescription {
        val info = SubjectPublicKeyInfo.getInstance(ASN1Primitive.fromByteArray(publicKey.encoded))
        val algorithmOid = info.algorithm.algorithm
        val fingerprintValue = fingerprint(publicKey.encoded)
        return when (algorithmOid) {
            PKCSObjectIdentifiers.rsaEncryption -> KeyDescription(
                KeyKind.RSA,
                "RSA",
                (publicKey as RSAPublicKey).modulus.bitLength(),
                null,
                fingerprintValue,
                format
            )
            X9ObjectIdentifiers.id_ecPublicKey -> describeEc(publicKey, info, fingerprintValue, format)
            EdECObjectIdentifiers.id_Ed25519 -> edwards("Ed25519", KeyKind.EDWARDS, fingerprintValue, format)
            EdECObjectIdentifiers.id_Ed448 -> edwards("Ed448", KeyKind.EDWARDS, fingerprintValue, format)
            EdECObjectIdentifiers.id_X25519 -> edwards("X25519", KeyKind.MONTGOMERY, fingerprintValue, format)
            EdECObjectIdentifiers.id_X448 -> edwards("X448", KeyKind.MONTGOMERY, fingerprintValue, format)
            else -> KeyDescription(KeyKind.NONE, publicKey.algorithm, null, null, fingerprintValue, format)
        }
    }

    private fun describeEc(
        publicKey: PublicKey,
        info: SubjectPublicKeyInfo,
        fingerprintValue: String,
        format: KeyFormat
    ): KeyDescription {
        val parameters = info.algorithm.parameters
        val curveName = if (parameters is ASN1ObjectIdentifier) {
            mapCurveName(ECNamedCurveTable.getName(parameters))
        } else {
            null
        }
        val bitLength = (publicKey as ECPublicKey).params.curve.field.fieldSize
        return KeyDescription(KeyKind.EC, "EC", bitLength, curveName, fingerprintValue, format)
    }

    private fun edwards(name: String, kind: KeyKind, fingerprintValue: String, format: KeyFormat): KeyDescription =
        KeyDescription(kind, name, null, name, fingerprintValue, format)

    private fun mapCurveName(name: String?): String? = when (name) {
        null -> null
        "secp256r1" -> "P-256"
        "secp384r1" -> "P-384"
        "secp521r1" -> "P-521"
        else -> name
    }

    private fun requirePassword(hints: KeyLoadHints, format: KeyFormat): CharArray =
        hints.password ?: throw InteractionNeeded(RequiredInteraction(InteractionKind.PASSWORD, format))

    private fun fingerprint(encoded: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(encoded)
        return digest.joinToString(":") { String.format("%02X", it.toInt() and 0xFF) }
    }
}
