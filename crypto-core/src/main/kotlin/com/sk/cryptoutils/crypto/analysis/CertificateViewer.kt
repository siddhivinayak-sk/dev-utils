package com.sk.cryptoutils.crypto.analysis

import com.sk.cryptoutils.crypto.jose.JwkConverter
import com.sk.cryptoutils.crypto.key.KeyExportRequest
import com.sk.cryptoutils.crypto.key.KeyScope
import com.sk.cryptoutils.crypto.key.KeyWriter
import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.PublicKeyData
import com.nimbusds.jose.jwk.Curve
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.PublicKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.time.Clock
import java.time.Duration
import java.time.Instant
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.x509.AuthorityKeyIdentifier
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.SubjectKeyIdentifier

enum class CertificateSourceFormat { AUTO, PEM, DER, PKCS12 }

enum class ValidityState { VALID, NOT_YET_VALID, EXPIRED }

data class ValidityStatus(
    val state: ValidityState,
    val remainingDays: Long?,
    val elapsedDays: Long?
)

data class CertificateExtensions(
    val subjectAlternativeNames: List<String>,
    val keyUsage: List<String>,
    val extendedKeyUsage: List<String>,
    val basicConstraints: String?,
    val authorityKeyIdentifier: String?,
    val subjectKeyIdentifier: String?
)

data class CertificateDetails(
    val index: Int,
    val subject: String,
    val issuer: String,
    val serialNumber: String,
    val notBefore: Instant,
    val notAfter: Instant,
    val publicKeyAlgorithm: String,
    val publicKeySize: String,
    val signatureAlgorithm: String,
    val fingerprintSha1: String,
    val fingerprintSha256: String,
    val validity: ValidityStatus,
    val extensions: CertificateExtensions,
    val selfSigned: Boolean,
    val certificate: X509Certificate
)

data class ChainLink(
    val subjectIndex: Int,
    val issuerIndex: Int,
    val subject: String,
    val issuer: String,
    val verified: Boolean,
    val detail: String
)

data class CertificateReport(
    val sourceFormat: CertificateSourceFormat,
    val certificates: List<CertificateDetails>,
    val chainLinks: List<ChainLink>
)

class CertificateViewer(
    private val clock: Clock = Clock.systemUTC(),
    private val keyWriter: KeyWriter = KeyWriter(),
    private val jwkConverter: JwkConverter = JwkConverter()
) {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    private val provider = CryptoProviderRegistry.providerName
    private val certificateFactory = CertificateFactory.getInstance("X.509")

    fun parse(
        input: ByteArray,
        password: CharArray? = null,
        format: CertificateSourceFormat = CertificateSourceFormat.AUTO
    ): CertificateReport {
        val resolvedFormat = resolveFormat(input, format)
        val certificates = loadCertificates(input, password, resolvedFormat)
        if (certificates.isEmpty()) {
            throw IllegalArgumentException("No X.509 certificate found in the supplied input")
        }
        val now = clock.instant()
        val details = certificates.mapIndexed { index, certificate -> describe(index, certificate, now) }
        val links = buildChainLinks(certificates)
        return CertificateReport(resolvedFormat, details, links)
    }

    fun publicKeyMaterial(certificate: X509Certificate): KeyMaterial.PublicOnly {
        val encoded = certificate.publicKey.encoded
        val fingerprint = colonHex(digest("SHA-256", encoded))
        return KeyMaterial.PublicOnly(PublicKeyData(encoded, KeyFormat.DER, fingerprint))
    }

    fun exportPublicKeyPem(certificate: X509Certificate): String =
        keyWriter.export(
            publicKeyMaterial(certificate),
            KeyExportRequest(KeyFormat.PEM, scope = KeyScope.PUBLIC)
        ).asText()

    fun exportPublicKeyJwk(certificate: X509Certificate): String =
        jwkConverter.export(publicKeyMaterial(certificate), KeyFormat.JWK, publicOnly = true).asText()

    private fun resolveFormat(input: ByteArray, format: CertificateSourceFormat): CertificateSourceFormat {
        if (format != CertificateSourceFormat.AUTO) {
            return format
        }
        val text = runCatching { String(input, Charsets.UTF_8) }.getOrNull()
        if (text != null && text.contains("-----BEGIN CERTIFICATE-----")) {
            return CertificateSourceFormat.PEM
        }
        if (looksLikePkcs12(input)) {
            return CertificateSourceFormat.PKCS12
        }
        return CertificateSourceFormat.DER
    }

    private fun looksLikePkcs12(input: ByteArray): Boolean {
        if (input.size < 2 || input[0].toInt() and 0xFF != 0x30) {
            return false
        }
        return runCatching { certificatesFromStream(input) }.getOrNull().isNullOrEmpty()
    }

    private fun loadCertificates(
        input: ByteArray,
        password: CharArray?,
        format: CertificateSourceFormat
    ): List<X509Certificate> = when (format) {
        CertificateSourceFormat.PKCS12 -> loadFromKeystore(input, password)
        else -> certificatesFromStream(input)
    }

    private fun certificatesFromStream(input: ByteArray): List<X509Certificate> =
        certificateFactory.generateCertificates(ByteArrayInputStream(input))
            .filterIsInstance<X509Certificate>()

    private fun loadFromKeystore(input: ByteArray, password: CharArray?): List<X509Certificate> {
        val keyStore = java.security.KeyStore.getInstance("PKCS12", provider)
        keyStore.load(ByteArrayInputStream(input), password)
        val collected = LinkedHashMap<String, X509Certificate>()
        for (alias in keyStore.aliases()) {
            val chain = keyStore.getCertificateChain(alias)
            if (chain != null) {
                chain.filterIsInstance<X509Certificate>().forEach { collected[fingerprintKey(it)] = it }
            } else {
                (keyStore.getCertificate(alias) as? X509Certificate)
                    ?.let { collected[fingerprintKey(it)] = it }
            }
        }
        return collected.values.toList()
    }

    private fun fingerprintKey(certificate: X509Certificate): String =
        colonHex(digest("SHA-256", certificate.encoded))

    private fun describe(index: Int, certificate: X509Certificate, now: Instant): CertificateDetails {
        val publicKey = certificate.publicKey
        val keyInfo = publicKeyInfo(publicKey)
        return CertificateDetails(
            index = index,
            subject = certificate.subjectX500Principal.name,
            issuer = certificate.issuerX500Principal.name,
            serialNumber = certificate.serialNumber.toString(16).uppercase(),
            notBefore = certificate.notBefore.toInstant(),
            notAfter = certificate.notAfter.toInstant(),
            publicKeyAlgorithm = keyInfo.first,
            publicKeySize = keyInfo.second,
            signatureAlgorithm = certificate.sigAlgName,
            fingerprintSha1 = colonHex(digest("SHA-1", certificate.encoded)),
            fingerprintSha256 = colonHex(digest("SHA-256", certificate.encoded)),
            validity = validityStatus(certificate, now),
            extensions = extensions(certificate),
            selfSigned = isSelfSigned(certificate),
            certificate = certificate
        )
    }

    private fun validityStatus(certificate: X509Certificate, now: Instant): ValidityStatus {
        val notBefore = certificate.notBefore.toInstant()
        val notAfter = certificate.notAfter.toInstant()
        return when {
            now.isBefore(notBefore) ->
                ValidityStatus(ValidityState.NOT_YET_VALID, daysBetween(now, notBefore), null)
            now.isAfter(notAfter) ->
                ValidityStatus(ValidityState.EXPIRED, null, daysBetween(notAfter, now))
            else ->
                ValidityStatus(ValidityState.VALID, daysBetween(now, notAfter), null)
        }
    }

    private fun daysBetween(from: Instant, to: Instant): Long =
        Duration.between(from, to).toDays()

    private fun extensions(certificate: X509Certificate): CertificateExtensions =
        CertificateExtensions(
            subjectAlternativeNames = subjectAltNames(certificate),
            keyUsage = keyUsage(certificate),
            extendedKeyUsage = extendedKeyUsage(certificate),
            basicConstraints = basicConstraints(certificate),
            authorityKeyIdentifier = authorityKeyId(certificate),
            subjectKeyIdentifier = subjectKeyId(certificate)
        )

    private fun subjectAltNames(certificate: X509Certificate): List<String> {
        val names = runCatching { certificate.subjectAlternativeNames }.getOrNull() ?: return emptyList()
        return names.mapNotNull { entry ->
            val type = entry.elementAtOrNull(0) as? Int ?: return@mapNotNull null
            val value = entry.elementAtOrNull(1)
            val rendered = value as? String ?: "<binary>"
            "${sanLabel(type)}:$rendered"
        }
    }

    private fun sanLabel(type: Int): String = when (type) {
        0 -> "otherName"
        1 -> "email"
        2 -> "DNS"
        3 -> "x400"
        4 -> "dirName"
        5 -> "ediParty"
        6 -> "URI"
        7 -> "IP"
        8 -> "registeredID"
        else -> "type$type"
    }

    private fun keyUsage(certificate: X509Certificate): List<String> {
        val usage = certificate.keyUsage ?: return emptyList()
        return KEY_USAGE_NAMES.filterIndexed { index, _ -> index < usage.size && usage[index] }
    }

    private fun extendedKeyUsage(certificate: X509Certificate): List<String> {
        val usage = runCatching { certificate.extendedKeyUsage }.getOrNull() ?: return emptyList()
        return usage.map { EXTENDED_KEY_USAGE_NAMES[it] ?: it }
    }

    private fun basicConstraints(certificate: X509Certificate): String? {
        val extension = extensionObject(certificate, Extension.basicConstraints.id) ?: return null
        val constraints = BasicConstraints.getInstance(extension)
        if (!constraints.isCA) {
            return "CA:false"
        }
        val pathLength = constraints.pathLenConstraint
        return if (pathLength != null) "CA:true, pathLen:$pathLength" else "CA:true"
    }

    private fun authorityKeyId(certificate: X509Certificate): String? {
        val extension = extensionObject(certificate, Extension.authorityKeyIdentifier.id) ?: return null
        val keyIdentifier = AuthorityKeyIdentifier.getInstance(extension).keyIdentifier ?: return null
        return colonHex(keyIdentifier)
    }

    private fun subjectKeyId(certificate: X509Certificate): String? {
        val extension = extensionObject(certificate, Extension.subjectKeyIdentifier.id) ?: return null
        return colonHex(SubjectKeyIdentifier.getInstance(extension).keyIdentifier)
    }

    private fun extensionObject(certificate: X509Certificate, oid: String): ASN1Primitive? {
        val raw = certificate.getExtensionValue(oid) ?: return null
        val octets = ASN1OctetString.getInstance(raw).octets
        return ASN1Primitive.fromByteArray(octets)
    }

    private fun publicKeyInfo(key: PublicKey): Pair<String, String> = when (key) {
        is RSAPublicKey -> "RSA" to "${key.modulus.bitLength()} bits"
        is ECPublicKey -> "EC" to ecDescription(key)
        else -> key.algorithm to edwardsSize(key.algorithm)
    }

    private fun ecDescription(key: ECPublicKey): String {
        val curve = Curve.forECParameterSpec(key.params)?.name
        if (curve != null) {
            return curve
        }
        return "${key.params.curve.field.fieldSize} bits"
    }

    private fun edwardsSize(algorithm: String): String = when {
        algorithm.contains("448") -> "448 bits"
        algorithm.contains("25519") -> "256 bits"
        else -> ""
    }

    private fun isSelfSigned(certificate: X509Certificate): Boolean {
        if (certificate.subjectX500Principal != certificate.issuerX500Principal) {
            return false
        }
        return verifies(certificate, certificate.publicKey)
    }

    private fun buildChainLinks(certificates: List<X509Certificate>): List<ChainLink> {
        if (certificates.size < 2) {
            return emptyList()
        }
        return (0 until certificates.size - 1).map { index ->
            val subject = certificates[index]
            val issuer = certificates[index + 1]
            val verified = verifies(subject, issuer.publicKey)
            ChainLink(
                subjectIndex = index,
                issuerIndex = index + 1,
                subject = subject.subjectX500Principal.name,
                issuer = issuer.subjectX500Principal.name,
                verified = verified,
                detail = if (verified) {
                    "Signed by the next certificate"
                } else {
                    "Not signed by the next certificate"
                }
            )
        }
    }

    private fun verifies(certificate: X509Certificate, key: PublicKey): Boolean =
        runCatching { certificate.verify(key, provider) }.isSuccess ||
            runCatching { certificate.verify(key) }.isSuccess

    private fun digest(algorithm: String, bytes: ByteArray): ByteArray =
        MessageDigest.getInstance(algorithm).digest(bytes)

    private fun colonHex(bytes: ByteArray): String =
        bytes.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }
}

private val KEY_USAGE_NAMES = listOf(
    "digitalSignature",
    "nonRepudiation",
    "keyEncipherment",
    "dataEncipherment",
    "keyAgreement",
    "keyCertSign",
    "cRLSign",
    "encipherOnly",
    "decipherOnly"
)

private val EXTENDED_KEY_USAGE_NAMES = mapOf(
    "1.3.6.1.5.5.7.3.1" to "serverAuth",
    "1.3.6.1.5.5.7.3.2" to "clientAuth",
    "1.3.6.1.5.5.7.3.3" to "codeSigning",
    "1.3.6.1.5.5.7.3.4" to "emailProtection",
    "1.3.6.1.5.5.7.3.8" to "timeStamping",
    "1.3.6.1.5.5.7.3.9" to "ocspSigning",
    "2.5.29.37.0" to "anyExtendedKeyUsage"
)
