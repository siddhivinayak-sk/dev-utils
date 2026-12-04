package com.sk.devutils.util.http.capture

import com.sk.devutils.util.http.oauth.OAuthTokenVault
import com.sk.devutils.util.http.oauth.VaultUnavailableException
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

enum class CaExportFormat { PEM, DER }

class InterceptionCaException(message: String) : RuntimeException(message)

class InterceptionCa(
    private val directory: Path,
    private val vault: OAuthTokenVault,
    private val clock: Clock = Clock.systemUTC(),
    private val validityDays: Long = DEFAULT_VALIDITY_DAYS,
    private val hostName: () -> String = ::localHostName
) {
    private val random = SecureRandom()
    private val leafContexts = ConcurrentHashMap<String, SSLContext>()

    @Volatile
    private var cachedKey: PrivateKey? = null

    private val certificateFile: Path get() = directory.resolve(CERTIFICATE_FILE)

    fun exists(): Boolean = Files.isRegularFile(certificateFile) && readKey() != null

    @Synchronized
    fun generate(confirmed: Boolean): X509Certificate {
        if (!confirmed) throw InterceptionCaException("Generating the interception CA requires confirmation")
        if (exists()) throw InterceptionCaException("An interception CA already exists")
        return create()
    }

    @Synchronized
    fun regenerate(confirmed: Boolean): X509Certificate {
        if (!confirmed) throw InterceptionCaException("Regenerating the interception CA requires confirmation")
        return create()
    }

    @Synchronized
    fun delete(confirmed: Boolean) {
        if (!confirmed) throw InterceptionCaException("Deleting the interception CA requires confirmation")
        removeFiles()
    }

    fun certificate(): X509Certificate? {
        if (!Files.isRegularFile(certificateFile)) return null
        return Files.newInputStream(certificateFile).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
    }

    fun exportCertificate(target: Path, format: CaExportFormat = CaExportFormat.PEM) {
        val certificate = certificate() ?: throw InterceptionCaException("No interception CA exists")
        target.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        when (format) {
            CaExportFormat.DER -> Files.write(target, certificate.encoded)
            CaExportFormat.PEM -> Files.writeString(target, pem(certificate), StandardCharsets.US_ASCII)
        }
    }

    fun leafContext(host: String): SSLContext {
        val key = host.lowercase()
        leafContexts[key]?.let { return it }
        if (leafContexts.size >= MAX_CACHED_LEAVES) leafContexts.clear()
        return leafContexts.computeIfAbsent(key) { buildLeafContext(host) }
    }

    private fun buildLeafContext(host: String): SSLContext {
        val caKey = privateKey()
        val ca = certificate() ?: throw InterceptionCaException("No interception CA exists")
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"), random)
        val pair = generator.generateKeyPair()
        val now = clock.instant()
        val notAfter = minOf(now.plus(Duration.ofDays(LEAF_VALIDITY_DAYS)), ca.notAfter.toInstant())
        val builder = JcaX509v3CertificateBuilder(
            ca,
            serial(),
            Date.from(now.minus(Duration.ofDays(1))),
            Date.from(notAfter),
            X500NameBuilder(BCStyle.INSTANCE).addRDN(BCStyle.CN, host).build(),
            pair.public
        )
        val bare = host.removePrefix("[").removeSuffix("]")
        val san = if (isIpLiteral(bare)) GeneralName(GeneralName.iPAddress, bare) else GeneralName(GeneralName.dNSName, bare)
        builder.addExtension(Extension.subjectAlternativeName, false, GeneralNames(san))
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
        builder.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
        val signer = JcaContentSignerBuilder(CA_SIGNATURE).build(caKey)
        val leaf = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        val store = KeyStore.getInstance("PKCS12")
        store.load(null, null)
        val password = "leaf".toCharArray()
        store.setKeyEntry("leaf", pair.private, password, arrayOf(leaf, ca))
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        factory.init(store, password)
        val context = SSLContext.getInstance("TLS")
        context.init(factory.keyManagers, null, random)
        return context
    }

    private fun create(): X509Certificate {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(CA_KEY_BITS, random)
        val pair = generator.generateKeyPair()
        val now = clock.instant()
        val subject = subject(now)
        val builder = JcaX509v3CertificateBuilder(
            subject,
            serial(),
            Date.from(now.minus(Duration.ofDays(1))),
            Date.from(now.plus(Duration.ofDays(validityDays))),
            subject,
            pair.public
        )
        val utils = JcaX509ExtensionUtils()
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign))
        builder.addExtension(Extension.subjectKeyIdentifier, false, utils.createSubjectKeyIdentifier(pair.public))
        val signer = JcaContentSignerBuilder(CA_SIGNATURE).build(pair.private)
        val certificate = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        store(certificate, pair.private)
        cachedKey = pair.private
        leafContexts.clear()
        return certificate
    }

    private fun store(certificate: X509Certificate, key: PrivateKey) {
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, "ca", ".tmp")
        try {
            Files.writeString(temp, pem(certificate), StandardCharsets.US_ASCII)
            vaultCall { vault.write(KEY_NAME, Base64.getEncoder().encodeToString(key.encoded)) }
            Files.move(temp, certificateFile, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun readKey(): String? = vaultCall { vault.read(KEY_NAME) }

    private fun <T> vaultCall(block: () -> T): T =
        try {
            block()
        } catch (failure: VaultUnavailableException) {
            throw InterceptionCaException(failure.message.orEmpty())
        }

    private fun subject(now: java.time.Instant): X500Name {
        val date = LocalDate.ofInstant(now, ZoneOffset.UTC)
        // RFC 5280 limits the common name to 64 characters (enforced by BouncyCastle), so long host names are cut.
        val room = MAX_COMMON_NAME - CA_NAME_PREFIX.length - " - $date".length
        return X500NameBuilder(BCStyle.INSTANCE)
            .addRDN(BCStyle.CN, "$CA_NAME_PREFIX${hostName().take(room)} - $date")
            .addRDN(BCStyle.O, "Dev Utils")
            .build()
    }

    private fun privateKey(): PrivateKey {
        cachedKey?.let { return it }
        val sealed = readKey() ?: throw InterceptionCaException("No interception CA exists")
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(sealed)))
        cachedKey = key
        return key
    }

    private fun removeFiles() {
        vaultCall { vault.delete(KEY_NAME) }
        Files.deleteIfExists(certificateFile)
        cachedKey = null
        leafContexts.clear()
    }

    private fun serial(): BigInteger = BigInteger(SERIAL_BITS, random).abs().add(BigInteger.ONE)

    private fun isIpLiteral(host: String): Boolean =
        host.contains(':') || Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(host)

    companion object {
        const val DEFAULT_VALIDITY_DAYS = 365L
        const val KEY_NAME = "interception-ca-key"
        const val CERTIFICATE_FILE = "dev-utils-interception-ca.pem"
        private const val LEAF_VALIDITY_DAYS = 90L
        private const val CA_KEY_BITS = 2048
        private const val CA_SIGNATURE = "SHA256withRSA"
        private const val SERIAL_BITS = 127
        private const val MAX_CACHED_LEAVES = 512
        private const val PEM_LINE = 64
        private const val MAX_COMMON_NAME = 64
        private const val CA_NAME_PREFIX = "Dev Utils Interception CA - "

        fun pem(certificate: X509Certificate): String {
            val body = Base64.getEncoder().encodeToString(certificate.encoded).chunked(PEM_LINE).joinToString("\n")
            return "-----BEGIN CERTIFICATE-----\n$body\n-----END CERTIFICATE-----\n"
        }

        fun trustInstructions(): String = """
            Dev Utils does not change the trust settings of the operating system. Export the CA certificate and trust it yourself.
            Trusting it lets this machine decrypt the traffic of every application that trusts it. Remove it when you finish.

            Windows: double-click the exported file, choose Install Certificate, select Current User, place it in "Trusted Root Certification Authorities".
            macOS: open the file in Keychain Access, add it to the login keychain, open its Trust section and set "Always Trust".
            Linux (Debian/Ubuntu): copy the .pem file to /usr/local/share/ca-certificates/ with the extension .crt and run update-ca-certificates.
            Linux (Fedora/RHEL): copy it to /etc/pki/ca-trust/source/anchors/ and run update-ca-trust.
            Firefox: Settings, Privacy and Security, Certificates, View Certificates, Authorities, Import, and enable "Trust this CA to identify websites".
            Java: keytool -importcert -alias devutils-interception -file <exported file> -keystore <JAVA_HOME>/lib/security/cacerts -storepass changeit
            curl on Windows (Schannel): certificates from this CA carry no revocation information, so curl may stop with "revocation status is unknown". Add --ssl-revoke-best-effort next to --cacert <exported file>.
        """.trimIndent()

        fun removalInstructions(): String = """
            Remove the Dev Utils interception CA certificate from every trust store where you added it:
            Windows: certmgr.msc, Trusted Root Certification Authorities, delete the "Dev Utils Interception CA" entry.
            macOS: Keychain Access, delete the "Dev Utils Interception CA" certificate.
            Linux: delete the file from the ca-certificates directory and run update-ca-certificates or update-ca-trust.
            Firefox: Certificates, Authorities, delete the Dev Utils entry.
            Java: keytool -delete -alias devutils-interception -keystore <JAVA_HOME>/lib/security/cacerts -storepass changeit
        """.trimIndent()

        private fun localHostName(): String =
            runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("localhost")
    }
}
