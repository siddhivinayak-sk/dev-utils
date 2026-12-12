package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.key.KeyLoadHints
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.Date
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1String
import org.bouncycastle.asn1.ASN1IA5String
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import org.bouncycastle.operator.OperatorCreationException
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

internal class CertificateRequestSigner(private val clock: Clock) {
    fun validate(request: UtilityRequest): List<UtilityFinding> {
        val options = request.options
        if (request.input.isEmpty() || request.input.size > MAX_INPUT_BYTES) return finding(null, "csr")
        if (options[CertificateDecoderTool.CA_CERTIFICATE].isNullOrBlank() ||
            options[CertificateDecoderTool.CA_CERTIFICATE].orEmpty().length > MAX_INPUT_BYTES
        ) return finding(CertificateDecoderTool.CA_CERTIFICATE, "ca")
        if (options[CertificateDecoderTool.CA_PRIVATE_KEY].isNullOrBlank() ||
            options[CertificateDecoderTool.CA_PRIVATE_KEY].orEmpty().length > MAX_KEY_CHARS
        ) return finding(CertificateDecoderTool.CA_PRIVATE_KEY, "key")
        val days = (options[CertificateDecoderTool.SIGN_VALIDITY_DAYS] ?: "365").toIntOrNull()
        if (days == null || days !in 1..MAX_DAYS) return finding(CertificateDecoderTool.SIGN_VALIDITY_DAYS, "days")
        for (toggle in listOf(CertificateDecoderTool.COPY_SAN, CertificateDecoderTool.REQUIRE_COMMON_NAME, CertificateDecoderTool.MATCH_ORGANIZATION)) {
            if (options[toggle] != null && options[toggle] !in listOf("true", "false")) return finding(toggle, "toggle")
        }
        val profile = options[CertificateDecoderTool.SIGN_PROFILE] ?: CertificateDecoderTool.PROFILE_DEFAULT
        if (profile !in PROFILES) return finding(CertificateDecoderTool.SIGN_PROFILE, "profile")
        if (profile == CertificateDecoderTool.PROFILE_TLS_SERVER && options[CertificateDecoderTool.COPY_SAN] != "true") {
            return finding(CertificateDecoderTool.COPY_SAN, "serverSan")
        }
        if (options[CertificateDecoderTool.CONFIRM_SIGN] != "true") return finding(CertificateDecoderTool.CONFIRM_SIGN, "confirm")
        return emptyList()
    }

    fun run(request: UtilityRequest): UtilityResult = sign(request, null)

    fun runWithSerial(request: UtilityRequest, serial: BigInteger): UtilityResult {
        require(serial.signum() > 0 && serial.bitLength() <= 159) { "Invalid certificate serial" }
        return sign(request, serial)
    }

    fun issuer(request: UtilityRequest): X509Certificate =
        readCa(request.options.getValue(CertificateDecoderTool.CA_CERTIFICATE))

    private fun sign(request: UtilityRequest, requestedSerial: BigInteger?): UtilityResult {
        checkCancelled(request)
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val inspected = PkiDocumentInspector.run(request, CertificateDecoderTool.CSR)
        require(inspected.details["signatureValid"] == "true") { text("invalidSignature") }
        val csr = PkiDocumentInspector.csrForSigning(request)
        require(csr.subject.rdNs.isNotEmpty()) { text("subject") }
        val ca = readCa(request.options.getValue(CertificateDecoderTool.CA_CERTIFICATE))
        val issuer = X500Name.getInstance(ca.subjectX500Principal.encoded)
        if (request.options[CertificateDecoderTool.REQUIRE_COMMON_NAME] == "true") {
            subjectValue(csr.subject, BCStyle.CN, "commonName")
        }
        if (request.options[CertificateDecoderTool.MATCH_ORGANIZATION] == "true") {
            require(subjectValue(csr.subject, BCStyle.O, "organization") == subjectValue(issuer, BCStyle.O, "organization")) {
                text("organization")
            }
        }
        val now = clock.instant().truncatedTo(ChronoUnit.SECONDS)
        val end = now.plus((request.options[CertificateDecoderTool.SIGN_VALIDITY_DAYS] ?: "365").toLong(), ChronoUnit.DAYS)
        require(!now.isBefore(ca.notBefore.toInstant()) && !now.isAfter(ca.notAfter.toInstant())) { text("caValidity") }
        require(!end.isAfter(ca.notAfter.toInstant())) { text("issuedValidity") }
        require(ca.basicConstraints >= 0 && (ca.keyUsage == null || ca.keyUsage.size > 5 && ca.keyUsage[5])) { text("caConstraints") }
        checkCancelled(request)
        val key = readKey(request.options.getValue(CertificateDecoderTool.CA_PRIVATE_KEY),
            request.options[CertificateDecoderTool.CA_KEY_PASSWORD].orEmpty())
        val algorithm = signatureAlgorithm(key)
        val converter = JcaPEMKeyConverter().setProvider(CryptoProviderRegistry.providerName)
        val publicKey = converter.getPublicKey(csr.subjectPublicKeyInfo)
        val serial = requestedSerial ?: BigInteger(159, SecureRandomFactory.shared()).max(BigInteger.ONE)
        val builder = JcaX509v3CertificateBuilder(issuer, serial, Date.from(now), Date.from(end), csr.subject, publicKey)
        val extensions = JcaX509ExtensionUtils()
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        builder.addExtension(Extension.subjectKeyIdentifier, false, extensions.createSubjectKeyIdentifier(publicKey))
        builder.addExtension(Extension.authorityKeyIdentifier, false, extensions.createAuthorityKeyIdentifier(ca))
        val profile = request.options[CertificateDecoderTool.SIGN_PROFILE] ?: CertificateDecoderTool.PROFILE_DEFAULT
        if (profile != CertificateDecoderTool.PROFILE_DEFAULT) {
            val usage = KeyUsage.digitalSignature or
                if (profile == CertificateDecoderTool.PROFILE_TLS_SERVER && publicKey.algorithm.equals("RSA", true)) KeyUsage.keyEncipherment else 0
            val purpose = if (profile == CertificateDecoderTool.PROFILE_TLS_SERVER) KeyPurposeId.id_kp_serverAuth else KeyPurposeId.id_kp_clientAuth
            builder.addExtension(Extension.keyUsage, true, KeyUsage(usage))
            builder.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(purpose))
        }
        if (request.options[CertificateDecoderTool.COPY_SAN] == "true") {
            val requested = try {
                csr.requestedExtensions?.getExtension(Extension.subjectAlternativeName)
            } catch (failure: IllegalStateException) {
                throw IllegalArgumentException(text("san"), failure)
            } ?: throw IllegalArgumentException(text("san"))
            require(requested.extnValue.octets.size <= MAX_SAN_BYTES) { text("san") }
            val names = try {
                GeneralNames.getInstance(requested.parsedValue)
            } catch (failure: IllegalArgumentException) {
                throw IllegalArgumentException(text("san"), failure)
            }
            require(names.names.isNotEmpty()) { text("san") }
            if (profile == CertificateDecoderTool.PROFILE_TLS_SERVER) {
                val usable = try {
                    names.names.any { name ->
                        when (name.tagNo) {
                            GeneralName.dNSName -> ASN1IA5String.getInstance(name.name).string.isNotBlank()
                            GeneralName.iPAddress -> ASN1OctetString.getInstance(name.name).octets.size in setOf(4, 16)
                            else -> false
                        }
                    }
                } catch (failure: IllegalArgumentException) {
                    throw IllegalArgumentException(text("san"), failure)
                }
                require(usable) { text("serverSan") }
            }
            builder.addExtension(Extension.subjectAlternativeName, requested.isCritical, names)
        }
        checkCancelled(request)
        val holder = try {
            builder.build(JcaContentSignerBuilder(algorithm).setProvider(CryptoProviderRegistry.providerName).build(key))
        } catch (failure: OperatorCreationException) {
            throw IllegalArgumentException(text("key"), failure)
        }
        val certificate = JcaX509CertificateConverter().setProvider(CryptoProviderRegistry.providerName).getCertificate(holder)
        try {
            certificate.verify(ca.publicKey)
        } catch (failure: GeneralSecurityException) {
            throw IllegalArgumentException(text("mismatch"), failure)
        }
        checkCancelled(request)
        val details = mapOf(
            "subject" to certificate.subjectX500Principal.name,
            "issuer" to certificate.issuerX500Principal.name,
            "serialNumber" to serial.toString(16).uppercase(),
            "notBefore" to now.toString(),
            "notAfter" to end.toString()
        )
        return UtilityResult(
            KeystoreTool.pem(certificate).toByteArray(request.charset), SyntaxStyle.NONE, details,
            listOf(text("warning"), text(
                if (request.options[CertificateDecoderTool.COPY_SAN] == "true") "sanWarning"
                else if (profile == CertificateDecoderTool.PROFILE_DEFAULT) "noSanWarning"
                else "noSanProfileWarning"
            )) +
                if (profile == CertificateDecoderTool.PROFILE_DEFAULT) emptyList() else listOf(text("profileWarning")),
            PreviewModel.KeyValueTable(details.map { (name, value) -> name to value }),
            fileExtension = "pem", mediaType = "application/x-pem-file"
        )
    }

    private fun readCa(pem: String): X509Certificate {
        val der = singlePem(pem, setOf("CERTIFICATE")) ?: throw IllegalArgumentException(text("ca"))
        return try {
            require(ASN1Primitive.fromByteArray(der).getEncoded(ASN1Encoding.DER).contentEquals(der)) { text("ca") }
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as? X509Certificate
                ?: throw IllegalArgumentException(text("ca"))
        } catch (failure: java.io.IOException) {
            throw IllegalArgumentException(text("ca"), failure)
        } catch (failure: CertificateException) {
            throw IllegalArgumentException(text("ca"), failure)
        }
    }

    private fun subjectValue(name: X500Name, type: ASN1ObjectIdentifier, error: String): String {
        val values = name.rdNs.flatMap { it.typesAndValues.toList() }.filter { it.type == type }
        require(values.size == 1 && values.single().value.toASN1Primitive() is ASN1String) { text(error) }
        val value = IETFUtils.canonicalString(values.single().value)
        require(value.isNotBlank()) { text(error) }
        return value
    }

    fun signatureAlgorithm(key: PrivateKey): String = when (key.algorithm.uppercase()) {
        "RSA" -> "SHA256withRSA"
        "EC", "ECDSA" -> "SHA256withECDSA"
        "ED25519" -> "Ed25519"
        "ED448" -> "Ed448"
        else -> throw IllegalArgumentException(text("unsupportedKey"))
    }

    fun readKey(pem: String, password: String): PrivateKey {
        val decoded = singlePem(pem, setOf("PRIVATE KEY", "ENCRYPTED PRIVATE KEY"))
            ?: throw IllegalArgumentException(text("key"))
        decoded.fill(0)
        val chars = password.toCharArray()
        val loaded = try {
            KeyLoader().load(KeySource.Text(pem), KeyLoadHints(password = chars))
        } finally {
            chars.fill('\u0000')
        }
        val bytes = when (val material = loaded.material) {
            is KeyMaterial.Pair -> material.privateKey.bytes
            is KeyMaterial.PrivateOnly -> material.privateKey.bytes
            else -> throw IllegalArgumentException(text("key"))
        }
        return try {
            JcaPEMKeyConverter().setProvider(CryptoProviderRegistry.providerName).getPrivateKey(PrivateKeyInfo.getInstance(bytes))
        } finally {
            bytes.fill(0)
        }
    }

    private fun singlePem(value: String, labels: Set<String>): ByteArray? {
        val text = value.trim()
        val label = labels.firstOrNull { text.startsWith("-----BEGIN $it-----") } ?: return null
        val begin = "-----BEGIN $label-----"
        val end = "-----END $label-----"
        if (!text.endsWith(end)) return null
        val body = text.substring(begin.length, text.length - end.length)
        if (body.any { !it.isWhitespace() && it !in 'A'..'Z' && it !in 'a'..'z' && it !in '0'..'9' && it != '+' && it != '/' && it != '=' }) return null
        return try {
            Base64.getDecoder().decode(body.filterNot { it.isWhitespace() })
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun finding(option: String?, reason: String) = listOf(UtilityFinding(option, text(reason), emptyList(), null))
    private fun text(key: String) = Messages.text("utility.certificate-decoder.sign.$key")
    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
    }

    private companion object {
        const val MAX_INPUT_BYTES = 4 * 1024 * 1024
        const val MAX_KEY_CHARS = 1024 * 1024
        const val MAX_SAN_BYTES = 64 * 1024
        const val MAX_DAYS = 36500
        val PROFILES = setOf(CertificateDecoderTool.PROFILE_DEFAULT, CertificateDecoderTool.PROFILE_TLS_SERVER, CertificateDecoderTool.PROFILE_TLS_CLIENT)
    }
}
