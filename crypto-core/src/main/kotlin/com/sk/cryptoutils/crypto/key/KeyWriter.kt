package com.sk.cryptoutils.crypto.key

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.PublicKeyData
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.nimbusds.jose.jwk.Curve
import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.jwk.JWK
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.OctetKeyPair
import com.nimbusds.jose.jwk.OctetSequenceKey
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.util.Base64URL
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.Date
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.edec.EdECObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.sec.ECPrivateKey as Asn1EcPrivateKey
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.DSAParameter
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.Ed448PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed448PublicKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.params.X448PrivateKeyParameters
import org.bouncycastle.crypto.params.X448PublicKeyParameters
import org.bouncycastle.crypto.util.PrivateKeyFactory
import org.bouncycastle.crypto.util.PublicKeyFactory
import org.bouncycastle.openssl.PKCS8Generator
import org.bouncycastle.openssl.jcajce.JcaPKCS8Generator
import org.bouncycastle.openssl.jcajce.JceOpenSSLPKCS8EncryptorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter

class KeyWriter(private val secureRandom: SecureRandom = SecureRandomFactory.shared()) {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    private val provider = CryptoProviderRegistry.providerName
    private val converter = org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter().setProvider(provider)
    private val certFactory = CertificateFactory.getInstance("X.509")

    fun export(key: GeneratedKey, request: KeyExportRequest): KeyExportResult =
        export(key.keyMaterial, request)

    fun export(material: KeyMaterial, request: KeyExportRequest): KeyExportResult = when (request.format) {
        KeyFormat.PEM -> text(pemBytes(material, request), KeyFormat.PEM)
        KeyFormat.DER -> binary(derBytes(material, request), KeyFormat.DER)
        KeyFormat.JWK -> text(jwkJson(material, request).toByteArray(StandardCharsets.UTF_8), KeyFormat.JWK)
        KeyFormat.JWK_SET -> text(jwkSetJson(material, request).toByteArray(StandardCharsets.UTF_8), KeyFormat.JWK_SET)
        KeyFormat.PKCS12 -> binary(keystoreBytes(material, "PKCS12", request), KeyFormat.PKCS12)
        KeyFormat.JKS -> binary(keystoreBytes(material, "JKS", request), KeyFormat.JKS)
        KeyFormat.RAW_HEX -> text(hex(rawBytes(material, request)).toByteArray(StandardCharsets.UTF_8), KeyFormat.RAW_HEX)
        KeyFormat.RAW_BASE64 -> text(
            Base64.getEncoder().encodeToString(rawBytes(material, request)).toByteArray(StandardCharsets.UTF_8),
            KeyFormat.RAW_BASE64
        )
    }

    private fun text(bytes: ByteArray, format: KeyFormat) = KeyExportResult(bytes, format, true)

    private fun binary(bytes: ByteArray, format: KeyFormat) = KeyExportResult(bytes, format, false)

    private fun resolveScope(material: KeyMaterial, requested: KeyScope): KeyScope {
        if (requested != KeyScope.AUTO) {
            return requested
        }
        return when (material) {
            is KeyMaterial.Symmetric -> KeyScope.SYMMETRIC
            is KeyMaterial.Password -> KeyScope.SYMMETRIC
            is KeyMaterial.PublicOnly -> KeyScope.PUBLIC
            is KeyMaterial.PrivateOnly -> KeyScope.PRIVATE
            is KeyMaterial.Pair -> KeyScope.PRIVATE
            is KeyMaterial.Certificate -> KeyScope.CERTIFICATE
        }
    }

    private fun publicData(material: KeyMaterial): PublicKeyData? = when (material) {
        is KeyMaterial.PublicOnly -> material.publicKey
        is KeyMaterial.Pair -> material.publicKey
        else -> null
    }

    private fun privateSecret(material: KeyMaterial): SecretMaterial? = when (material) {
        is KeyMaterial.PrivateOnly -> material.privateKey
        is KeyMaterial.Pair -> material.privateKey
        is KeyMaterial.Certificate -> material.privateKey
        else -> null
    }

    private fun certificateChain(material: KeyMaterial): List<ByteArray>? = when (material) {
        is KeyMaterial.Certificate -> material.chain
        else -> null
    }

    private fun symmetricBytes(material: KeyMaterial): ByteArray? = when (material) {
        is KeyMaterial.Symmetric -> material.secret.bytes
        is KeyMaterial.Password -> material.secret.bytes
        else -> null
    }

    private fun requirePublic(material: KeyMaterial): PublicKeyData =
        publicData(material) ?: throw IllegalArgumentException("No public key available for export")

    private fun requirePrivate(material: KeyMaterial): SecretMaterial =
        privateSecret(material) ?: throw IllegalArgumentException("No private key available for export")

    private fun requireChain(material: KeyMaterial): List<ByteArray> {
        val chain = certificateChain(material)
        if (chain.isNullOrEmpty()) {
            throw IllegalArgumentException("No certificate available for export")
        }
        return chain
    }

    private fun requireSymmetric(material: KeyMaterial): ByteArray =
        symmetricBytes(material) ?: throw IllegalArgumentException("No symmetric key available for export")

    private fun rawBytes(material: KeyMaterial, request: KeyExportRequest): ByteArray =
        when (resolveScope(material, request.scope)) {
            KeyScope.SYMMETRIC -> requireSymmetric(material)
            KeyScope.PRIVATE -> requirePrivate(material).bytes
            KeyScope.PUBLIC -> requirePublic(material).encoded
            KeyScope.CERTIFICATE -> requireChain(material).first()
            KeyScope.AUTO -> throw IllegalStateException("Scope must be resolved")
        }

    private fun derBytes(material: KeyMaterial, request: KeyExportRequest): ByteArray =
        when (resolveScope(material, request.scope)) {
            KeyScope.SYMMETRIC -> requireSymmetric(material)
            KeyScope.PUBLIC -> requirePublic(material).encoded
            KeyScope.CERTIFICATE -> requireChain(material).first()
            KeyScope.PRIVATE -> {
                val secret = requirePrivate(material)
                if (request.encryption != null) {
                    encryptedPkcs8(toPrivateKey(secret), request.encryption).content
                } else {
                    secret.bytes
                }
            }
            KeyScope.AUTO -> throw IllegalStateException("Scope must be resolved")
        }

    private fun pemBytes(material: KeyMaterial, request: KeyExportRequest): ByteArray {
        val scope = resolveScope(material, request.scope)
        val block = resolvePemBlock(scope, request.pemBlock, request.encryption != null)
        require(request.encryption == null || block !in setOf(PemBlockType.PKCS1, PemBlockType.SEC1, PemBlockType.DSA_TRADITIONAL)) {
            "Traditional PEM export does not support an output password"
        }
        val objects = pemObjects(material, request, block, scope)
        val writer = StringWriter()
        PemWriter(writer).use { pem ->
            objects.forEach { pem.writeObject(it) }
        }
        return writer.toString().toByteArray(StandardCharsets.UTF_8)
    }

    private fun resolvePemBlock(scope: KeyScope, requested: PemBlockType, encrypted: Boolean): PemBlockType {
        if (requested != PemBlockType.AUTO) {
            return requested
        }
        return when (scope) {
            KeyScope.PUBLIC -> PemBlockType.SUBJECT_PUBLIC_KEY_INFO
            KeyScope.CERTIFICATE -> PemBlockType.CERTIFICATE
            KeyScope.PRIVATE -> if (encrypted) PemBlockType.ENCRYPTED_PKCS8 else PemBlockType.PKCS8
            KeyScope.SYMMETRIC -> throw IllegalArgumentException("PEM export is not supported for symmetric keys")
            KeyScope.AUTO -> throw IllegalStateException("Scope must be resolved")
        }
    }

    private fun pemObjects(
        material: KeyMaterial,
        request: KeyExportRequest,
        block: PemBlockType,
        scope: KeyScope
    ): List<PemObject> = when (block) {
        PemBlockType.CERTIFICATE -> requireChain(material).map { PemObject("CERTIFICATE", it) }
        PemBlockType.SUBJECT_PUBLIC_KEY_INFO -> listOf(PemObject("PUBLIC KEY", requirePublic(material).encoded))
        PemBlockType.PKCS8 -> listOf(PemObject("PRIVATE KEY", requirePrivate(material).bytes))
        PemBlockType.ENCRYPTED_PKCS8 -> {
            val encryption = request.encryption
                ?: throw IllegalArgumentException("Encrypted PKCS#8 requires a password")
            listOf(encryptedPkcs8(toPrivateKey(requirePrivate(material)), encryption))
        }
        PemBlockType.PKCS1 -> listOf(PemObject("RSA PRIVATE KEY", pkcs1Bytes(requirePrivate(material))))
        PemBlockType.SEC1 -> listOf(PemObject("EC PRIVATE KEY", sec1Bytes(requirePrivate(material))))
        PemBlockType.DSA_TRADITIONAL -> listOf(PemObject("DSA PRIVATE KEY", dsaBytes(material)))
        PemBlockType.AUTO -> throw IllegalStateException("Block type must be resolved")
    }

    private fun dsaBytes(material: KeyMaterial): ByteArray {
        require(material is KeyMaterial.PrivateOnly || material is KeyMaterial.Pair) {
            "Traditional DSA export requires a DSA private key without a certificate"
        }
        val secret = requirePrivate(material)
        require(secret.bytes.size in 1..16384) { "DSA private-key encoding exceeds the supported size" }
        val info = PrivateKeyInfo.getInstance(secret.bytes)
        require(info.privateKeyAlgorithm.algorithm == X9ObjectIdentifiers.id_dsa) { "Traditional DSA export requires a DSA private key" }
        val params = DSAParameter.getInstance(info.privateKeyAlgorithm.parameters)
            ?: throw IllegalArgumentException("DSA domain parameters are required")
        val p = params.p
        val q = params.q
        val g = params.g
        val x = ASN1Integer.getInstance(info.parsePrivateKey()).value
        require((p.bitLength() to q.bitLength()) in setOf(1024 to 160, 2048 to 224, 2048 to 256, 3072 to 256) &&
            p.signum() > 0 && q.signum() > 0 && g > BigInteger.ONE && g < p && x.signum() > 0 && x < q
        ) { "Invalid or unsupported DSA parameters" }
        val y = g.modPow(x, p)
        if (info.hasPublicKey()) {
            require(ASN1Integer.getInstance(info.parsePublicKey()).value == y) { "DSA public and private keys do not match" }
        }
        if (material is KeyMaterial.Pair) {
            require(material.publicKey.encoded.size in 1..16384) { "DSA public-key encoding exceeds the supported size" }
            val publicInfo = SubjectPublicKeyInfo.getInstance(material.publicKey.encoded)
            require(publicInfo.algorithm.algorithm == X9ObjectIdentifiers.id_dsa) { "A DSA public key is required" }
            val publicParams = DSAParameter.getInstance(publicInfo.algorithm.parameters)
                ?: throw IllegalArgumentException("DSA public-key parameters are required")
            require(publicParams.p == p && publicParams.q == q && publicParams.g == g &&
                ASN1Integer.getInstance(publicInfo.parsePublicKey()).value == y
            ) { "DSA public and private keys do not match" }
        }
        val values = ASN1EncodableVector()
        listOf(BigInteger.ZERO, p, q, g, y, x).forEach { values.add(ASN1Integer(it)) }
        return DERSequence(values).encoded
    }

    private fun pkcs1Bytes(secret: SecretMaterial): ByteArray {
        val info = PrivateKeyInfo.getInstance(secret.bytes)
        if (info.privateKeyAlgorithm.algorithm != PKCSObjectIdentifiers.rsaEncryption) {
            throw IllegalArgumentException("PKCS#1 export requires an RSA private key")
        }
        return info.parsePrivateKey().toASN1Primitive().encoded
    }

    private fun sec1Bytes(secret: SecretMaterial): ByteArray {
        val info = PrivateKeyInfo.getInstance(secret.bytes)
        if (info.privateKeyAlgorithm.algorithm != X9ObjectIdentifiers.id_ecPublicKey) {
            throw IllegalArgumentException("SEC1 export requires an EC private key")
        }
        val parameters = info.privateKeyAlgorithm.parameters
            ?: throw IllegalArgumentException("EC private key has no domain parameters")
        val key = Asn1EcPrivateKey.getInstance(info.parsePrivateKey())
        require(key.parametersObject == null || key.parametersObject == parameters.toASN1Primitive()) {
            "EC private key parameters do not match"
        }
        return Asn1EcPrivateKey(key.privateKey, parameters, key.publicKey).encoded
    }

    private fun encryptedPkcs8(privateKey: PrivateKey, encryption: KeyEncryption): PemObject {
        val builder = JceOpenSSLPKCS8EncryptorBuilder(PKCS8Generator.AES_256_CBC)
            .setProvider(provider)
            .setRandom(secureRandom)
            .setPassword(encryption.password)
        if (encryption.profile == KeyEncryptionProfile.PBKDF2_SHA256) {
            builder.setPRF(PKCS8Generator.PRF_HMACSHA256).setIterationCount(600_000)
        }
        return JcaPKCS8Generator(privateKey, builder.build()).generate()
    }

    private fun jwkJson(material: KeyMaterial, request: KeyExportRequest): String {
        val jwk = buildJwk(material, request)
        return jwk.toJSONString()
    }

    private fun jwkSetJson(material: KeyMaterial, request: KeyExportRequest): String {
        val jwk = buildJwk(material, request)
        return JWKSet(listOf(jwk)).toString(false)
    }

    private fun buildJwk(material: KeyMaterial, request: KeyExportRequest): JWK {
        val base = when (resolveScope(material, request.scope)) {
            KeyScope.SYMMETRIC -> OctetSequenceKey.Builder(requireSymmetric(material)).build()
            KeyScope.PUBLIC -> asymmetricJwk(requirePublic(material), null)
            KeyScope.PRIVATE, KeyScope.CERTIFICATE ->
                asymmetricJwk(publicForMaterial(material), privateSecret(material))
            KeyScope.AUTO -> throw IllegalStateException("Scope must be resolved")
        }
        val decorated = applyJwkParameters(base, request.jwk)
        if (!request.jwk.publicOnly) {
            return decorated
        }
        return decorated.toPublicJWK()
            ?: throw IllegalArgumentException("Public-only JWK is not available for this key type")
    }

    private fun publicForMaterial(material: KeyMaterial): PublicKeyData {
        publicData(material)?.let { return it }
        val secret = requirePrivate(material)
        val params = PrivateKeyFactory.createKey(secret.bytes)
        val info = org.bouncycastle.crypto.util.SubjectPublicKeyInfoFactory
            .createSubjectPublicKeyInfo(publicParamsFor(params))
        val publicKey = converter.getPublicKey(info)
        return PublicKeyData(publicKey.encoded, KeyFormat.DER, "")
    }

    private fun publicParamsFor(
        params: org.bouncycastle.crypto.params.AsymmetricKeyParameter
    ): org.bouncycastle.crypto.params.AsymmetricKeyParameter = when (params) {
        is Ed25519PrivateKeyParameters -> params.generatePublicKey()
        is Ed448PrivateKeyParameters -> params.generatePublicKey()
        is X25519PrivateKeyParameters -> params.generatePublicKey()
        is X448PrivateKeyParameters -> params.generatePublicKey()
        is org.bouncycastle.crypto.params.RSAPrivateCrtKeyParameters ->
            org.bouncycastle.crypto.params.RSAKeyParameters(false, params.modulus, params.publicExponent)
        is org.bouncycastle.crypto.params.ECPrivateKeyParameters -> {
            val domain = params.parameters
            val point = domain.g.multiply(params.d).normalize()
            org.bouncycastle.crypto.params.ECPublicKeyParameters(point, domain)
        }
        else -> throw IllegalArgumentException("Cannot derive public key for JWK export")
    }

    private fun asymmetricJwk(publicData: PublicKeyData, privateSecret: SecretMaterial?): JWK {
        val info = SubjectPublicKeyInfo.getInstance(publicData.encoded)
        val oid = info.algorithm.algorithm
        val publicKey = converter.getPublicKey(info)
        val privateKey = privateSecret?.let { toPrivateKey(it) }
        return when (oid) {
            PKCSObjectIdentifiers.rsaEncryption -> rsaJwk(publicKey, privateKey)
            X9ObjectIdentifiers.id_ecPublicKey -> ecJwk(publicKey, privateKey)
            EdECObjectIdentifiers.id_Ed25519 -> okpJwk(Curve.Ed25519, info, privateSecret)
            EdECObjectIdentifiers.id_Ed448 -> okpJwk(Curve.Ed448, info, privateSecret)
            EdECObjectIdentifiers.id_X25519 -> okpJwk(Curve.X25519, info, privateSecret)
            EdECObjectIdentifiers.id_X448 -> okpJwk(Curve.X448, info, privateSecret)
            else -> throw IllegalArgumentException("Unsupported key type for JWK export")
        }
    }

    private fun rsaJwk(publicKey: PublicKey, privateKey: PrivateKey?): JWK {
        val builder = RSAKey.Builder(publicKey as RSAPublicKey)
        if (privateKey != null) {
            builder.privateKey(privateKey)
        }
        return builder.build()
    }

    private fun ecJwk(publicKey: PublicKey, privateKey: PrivateKey?): JWK {
        val ecPublic = publicKey as ECPublicKey
        val curve = Curve.forECParameterSpec(ecPublic.params)
            ?: throw IllegalArgumentException("Unsupported EC curve for JWK export")
        val builder = ECKey.Builder(curve, ecPublic)
        if (privateKey != null) {
            builder.privateKey(privateKey)
        }
        return builder.build()
    }

    private fun okpJwk(curve: Curve, info: SubjectPublicKeyInfo, privateSecret: SecretMaterial?): JWK {
        val publicParams = PublicKeyFactory.createKey(info)
        val x = rawPublic(publicParams)
        val builder = OctetKeyPair.Builder(curve, Base64URL.encode(x))
        if (privateSecret != null) {
            val privateParams = PrivateKeyFactory.createKey(privateSecret.bytes)
            builder.d(Base64URL.encode(rawPrivate(privateParams)))
        }
        return builder.build()
    }

    private fun rawPublic(params: org.bouncycastle.crypto.params.AsymmetricKeyParameter): ByteArray = when (params) {
        is Ed25519PublicKeyParameters -> params.encoded
        is Ed448PublicKeyParameters -> params.encoded
        is X25519PublicKeyParameters -> params.encoded
        is X448PublicKeyParameters -> params.encoded
        else -> throw IllegalArgumentException("Unsupported OKP public key for JWK export")
    }

    private fun rawPrivate(params: org.bouncycastle.crypto.params.AsymmetricKeyParameter): ByteArray = when (params) {
        is Ed25519PrivateKeyParameters -> params.encoded
        is Ed448PrivateKeyParameters -> params.encoded
        is X25519PrivateKeyParameters -> params.encoded
        is X448PrivateKeyParameters -> params.encoded
        else -> throw IllegalArgumentException("Unsupported OKP private key for JWK export")
    }

    private fun applyJwkParameters(jwk: JWK, params: JwkParameters): JWK {
        if (params.kid == null && params.use == null && params.alg == null && params.keyOps.isEmpty()) {
            return jwk
        }
        val json = LinkedHashMap<String, Any?>(jwk.toJSONObject())
        params.kid?.let { json["kid"] = it }
        params.use?.let { json["use"] = it }
        params.alg?.let { json["alg"] = it }
        if (params.keyOps.isNotEmpty()) {
            json["key_ops"] = params.keyOps
        }
        return JWK.parse(json)
    }

    private fun keystoreBytes(material: KeyMaterial, type: String, request: KeyExportRequest): ByteArray {
        val options = request.keystore
            ?: throw IllegalArgumentException("Keystore export requires keystore options")
        val keyStore = if (type == "PKCS12") KeyStore.getInstance(type, provider) else KeyStore.getInstance(type)
        keyStore.load(null, null)
        populateKeystore(keyStore, material, type, options)
        val out = ByteArrayOutputStream()
        keyStore.store(out, options.storePassword)
        return out.toByteArray()
    }

    private fun populateKeystore(
        keyStore: KeyStore,
        material: KeyMaterial,
        type: String,
        options: KeystoreOptions
    ) {
        val keyPassword = options.keyPassword ?: options.storePassword
        when (material) {
            is KeyMaterial.Symmetric, is KeyMaterial.Password -> {
                if (type != "PKCS12") {
                    throw IllegalArgumentException("JKS export is not supported for symmetric keys")
                }
                val bytes = requireSymmetric(material)
                keyStore.setKeyEntry(options.alias, SecretKeySpec(bytes, "RAW"), keyPassword, null)
            }
            is KeyMaterial.Certificate -> {
                val chain = certificateChainOf(material.chain)
                val privateSecret = material.privateKey
                if (privateSecret != null) {
                    keyStore.setKeyEntry(options.alias, toPrivateKey(privateSecret), keyPassword, chain)
                } else {
                    keyStore.setCertificateEntry(options.alias, chain.first())
                }
            }
            is KeyMaterial.PublicOnly ->
                throw IllegalArgumentException("Keystore export requires a private key or certificate")
            is KeyMaterial.Pair -> {
                val privateKey = toPrivateKey(material.privateKey)
                val publicKey = converter.getPublicKey(SubjectPublicKeyInfo.getInstance(material.publicKey.encoded))
                val certificate = selfSigned(publicKey, privateKey, options.certificateSubject)
                keyStore.setKeyEntry(options.alias, privateKey, keyPassword, arrayOf(certificate))
            }
            is KeyMaterial.PrivateOnly -> {
                val privateKey = toPrivateKey(material.privateKey)
                val publicKey = converter.getPublicKey(
                    SubjectPublicKeyInfo.getInstance(publicForMaterial(material).encoded)
                )
                val certificate = selfSigned(publicKey, privateKey, options.certificateSubject)
                keyStore.setKeyEntry(options.alias, privateKey, keyPassword, arrayOf(certificate))
            }
        }
    }

    private fun certificateChainOf(chain: List<ByteArray>): Array<X509Certificate> =
        chain.map { toCertificate(it) }.toTypedArray()

    private fun toCertificate(encoded: ByteArray): X509Certificate =
        certFactory.generateCertificate(ByteArrayInputStream(encoded)) as X509Certificate

    private fun selfSigned(publicKey: PublicKey, privateKey: PrivateKey, subject: String): X509Certificate {
        val name = X500Name(subject)
        val serial = BigInteger(64, secureRandom).max(BigInteger.ONE)
        val from = Date()
        val to = Date(from.time + 365L * 24 * 60 * 60 * 1000)
        val builder = JcaX509v3CertificateBuilder(name, serial, from, to, name, publicKey)
        val signer = JcaContentSignerBuilder(signatureAlgorithm(privateKey))
            .setProvider(provider)
            .build(privateKey)
        val holder = builder.build(signer)
        return JcaX509CertificateConverter().setProvider(provider).getCertificate(holder)
    }

    private fun signatureAlgorithm(privateKey: PrivateKey): String = when (privateKey.algorithm.uppercase()) {
        "RSA" -> "SHA256withRSA"
        "EC", "ECDSA" -> "SHA256withECDSA"
        "ED25519" -> "Ed25519"
        "ED448" -> "Ed448"
        else -> throw IllegalArgumentException("Keystore export is not supported for ${privateKey.algorithm} keys")
    }

    private fun toPrivateKey(secret: SecretMaterial): PrivateKey =
        converter.getPrivateKey(PrivateKeyInfo.getInstance(secret.bytes))

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { String.format("%02x", it.toInt() and 0xFF) }
}
