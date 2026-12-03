package com.sk.devutils.util.jwks

import com.nimbusds.jose.jwk.JWK
import com.sk.cryptoutils.crypto.jose.JwkThumbprint
import com.sk.cryptoutils.crypto.key.KeyExportRequest
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeyScope
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.key.KeyWriter
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.devutils.i18n.Messages
import java.io.StringWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.Locale
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

class JwksPemWriter(
    private val keyLoader: KeyLoader = KeyLoader(),
    private val keyWriter: KeyWriter = KeyWriter()
) {
    private val mapper: JsonMapper = JsonMapper.builder().build()

    fun convert(json: String, includePrivate: Boolean, now: Instant = Instant.now()): JwksConversion {
        val root = try {
            mapper.readTree(json)
        } catch (e: JacksonException) {
            throw JwksException(Messages.text("utility.jwks.error.notJwks"), e)
        }
        val keys = root?.takeIf { it.isObject }?.get(KEYS)?.takeIf { it.isArray }
            ?: throw JwksException(Messages.text("utility.jwks.error.notJwks"))
        val entries = (0 until keys.size()).map { convertKey(it, keys.get(it), includePrivate, now) }
        return JwksConversion(entries)
    }

    fun combined(entries: List<JwksKeyEntry>): String =
        entries.filter { !it.skipped }.flatMap { blocksOf(it) }.joinToString("\n")

    fun contentFor(entry: JwksKeyEntry): String = blocksOf(entry).joinToString("\n")

    fun fileNames(entries: List<JwksKeyEntry>): Map<JwksKeyEntry, String> {
        val used = HashSet<String>()
        val names = LinkedHashMap<JwksKeyEntry, String>()
        entries.filter { !it.skipped }.forEach { entry ->
            val base = safeName(entry.kid) ?: "key-${entry.index + 1}"
            var candidate = base
            var counter = 2
            while (!used.add(candidate.lowercase(Locale.ROOT))) {
                candidate = "$base-$counter"
                counter++
            }
            names[entry] = "$candidate.pem"
        }
        return names
    }

    fun save(entries: List<JwksKeyEntry>, layout: JwksSaveLayout, target: Path, overwrite: Boolean): List<Path> {
        val convertible = entries.filter { !it.skipped }
        if (convertible.isEmpty()) throw JwksException(Messages.text("utility.jwks.error.nothingToSave"))
        return when (layout) {
            JwksSaveLayout.COMBINED -> {
                target.toAbsolutePath().parent?.let { Files.createDirectories(it) }
                write(target, combined(convertible), overwrite)
                listOf(target)
            }
            JwksSaveLayout.PER_KID -> {
                Files.createDirectories(target)
                fileNames(convertible).map { (entry, name) ->
                    val file = target.resolve(name)
                    write(file, contentFor(entry), overwrite)
                    file
                }
            }
        }
    }

    private fun write(path: Path, content: String, overwrite: Boolean) {
        val options = if (overwrite) {
            arrayOf(StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)
        } else {
            arrayOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        }
        try {
            Files.write(path, content.toByteArray(StandardCharsets.UTF_8), *options)
        } catch (e: java.nio.file.FileAlreadyExistsException) {
            throw JwksException(Messages.text("utility.jwks.error.fileExists", path.toString()), e)
        }
    }

    private fun blocksOf(entry: JwksKeyEntry): List<String> =
        listOfNotNull(entry.publicPem, entry.certificate?.pem, entry.privatePem)

    private fun safeName(kid: String?): String? {
        val cleaned = kid.orEmpty().replace(UNSAFE_NAME, "_").trim('.', '_').take(MAX_NAME_LENGTH)
        return cleaned.ifEmpty { null }
    }

    private fun convertKey(index: Int, element: JsonNode, includePrivate: Boolean, now: Instant): JwksKeyEntry {
        val kid = textOf(element, "kid")
        val kty = textOf(element, "kty")
        val alg = textOf(element, "alg")
        val use = textOf(element, "use")
        val crv = textOf(element, "crv")
        val isPrivate = element.isObject && element.has("d")

        fun skipped(reason: String, thumbprint: String? = null) = JwksKeyEntry(
            index, kid, kty, alg, use, crv, isPrivate, thumbprint, null, null, null, null, reason, emptyList()
        )

        if (!element.isObject) return skipped(Messages.text("utility.jwks.skip.notObject"))
        if (kty.equals(KTY_OCT, ignoreCase = true)) return skipped(Messages.text("utility.jwks.skip.oct"))
        val jwk = try {
            val stripped = (element as ObjectNode).deepCopy()
            CERTIFICATE_MEMBERS.forEach { stripped.remove(it) }
            JWK.parse(stripped.toString())
        } catch (e: Exception) {
            return skipped(Messages.text("utility.jwks.skip.malformed", e.message.orEmpty()))
        }
        val thumbprint = JwkThumbprint.compute(jwk)
        val loaded = try {
            keyLoader.load(KeySource.Text(jwk.toJSONString())).material
        } catch (e: Exception) {
            return skipped(Messages.text("utility.jwks.skip.unsupported", e.message.orEmpty()), thumbprint)
        }
        val material = loaded
            ?: return skipped(Messages.text("utility.jwks.skip.unsupported", kty.orEmpty()), thumbprint)
        val exported = try {
            exportKey(material, isPrivate && includePrivate)
        } catch (e: Exception) {
            return skipped(Messages.text("utility.jwks.skip.unsupported", e.message.orEmpty()), thumbprint)
        }
        val findings = ArrayList<String>()
        var certificate: JwksCertificate? = null
        var certificateError: String? = null
        val chain = element.get(X5C)
        if (chain != null) {
            try {
                val parsed = parseCertificate(chain, element, exported.publicDer, now)
                certificate = parsed
                findings += certificateFindings(parsed)
            } catch (e: Exception) {
                certificateError = e.message ?: e.javaClass.simpleName
                findings += Messages.text("utility.jwks.finding.certUnreadable", certificateError)
            }
        }
        return JwksKeyEntry(
            index, kid, kty ?: jwk.keyType.value, alg, use, crv, isPrivate, thumbprint,
            exported.publicPem, exported.privatePem, certificate, certificateError, null, findings
        )
    }

    private class Exported(val publicPem: String, val publicDer: ByteArray, val privatePem: String?)

    private fun exportKey(material: KeyMaterial, withPrivate: Boolean): Exported {
        val publicPem = keyWriter.export(material, KeyExportRequest(KeyFormat.PEM, scope = KeyScope.PUBLIC)).asText()
        val publicDer = keyWriter.export(material, KeyExportRequest(KeyFormat.DER, scope = KeyScope.PUBLIC)).bytes
        val privatePem = if (withPrivate) {
            keyWriter.export(material, KeyExportRequest(KeyFormat.PEM, scope = KeyScope.PRIVATE)).asText()
        } else {
            null
        }
        return Exported(publicPem, publicDer, privatePem)
    }

    private fun parseCertificate(chain: JsonNode, element: JsonNode, publicDer: ByteArray, now: Instant): JwksCertificate {
        val leaf = chain.takeIf { it.isArray && it.size() > 0 }?.get(0)?.takeIf { it.isString }?.stringValue()
            ?: throw JwksException(Messages.text("utility.jwks.finding.x5cEmpty"))
        val der = try {
            Base64.getMimeDecoder().decode(leaf.trim())
        } catch (e: IllegalArgumentException) {
            throw JwksException(Messages.text("utility.jwks.finding.x5cEncoding"), e)
        }
        val holder = X509CertificateHolder(der)
        val notBefore = holder.notBefore.toInstant()
        val notAfter = holder.notAfter.toInstant()
        val state = when {
            now.isBefore(notBefore) -> JwksCertificateState.NOT_YET_VALID
            now.isAfter(notAfter) -> JwksCertificateState.EXPIRED
            else -> JwksCertificateState.VALID
        }
        val certInfo = holder.subjectPublicKeyInfo
        val jwkInfo = SubjectPublicKeyInfo.getInstance(publicDer)
        val keyMatches = certInfo.algorithm.algorithm == jwkInfo.algorithm.algorithm &&
            certInfo.publicKeyData.bytes.contentEquals(jwkInfo.publicKeyData.bytes)
        return JwksCertificate(
            pem = pemOf("CERTIFICATE", der),
            subject = holder.subject.toString(),
            issuer = holder.issuer.toString(),
            notBefore = notBefore,
            notAfter = notAfter,
            state = state,
            x5tMatches = textOf(element, X5T)?.let { sameDigest(it, digest("SHA-1", der)) },
            x5tS256Matches = textOf(element, X5T_S256)?.let { sameDigest(it, digest("SHA-256", der)) },
            keyMatches = keyMatches
        )
    }

    private fun certificateFindings(certificate: JwksCertificate): List<String> {
        val findings = ArrayList<String>()
        if (!certificate.keyMatches) findings += Messages.text("utility.jwks.finding.certKeyMismatch")
        if (certificate.x5tMatches == false) findings += Messages.text("utility.jwks.finding.x5tMismatch")
        if (certificate.x5tS256Matches == false) findings += Messages.text("utility.jwks.finding.x5tS256Mismatch")
        when (certificate.state) {
            JwksCertificateState.EXPIRED -> findings += Messages.text("utility.jwks.finding.certExpired")
            JwksCertificateState.NOT_YET_VALID -> findings += Messages.text("utility.jwks.finding.certNotYetValid")
            JwksCertificateState.VALID -> Unit
        }
        return findings
    }

    private fun sameDigest(declared: String, actual: ByteArray): Boolean {
        val expected = Base64.getUrlEncoder().withoutPadding().encodeToString(actual)
        return declared.trim().trimEnd('=').replace('+', '-').replace('/', '_') == expected
    }

    private fun digest(algorithm: String, bytes: ByteArray): ByteArray =
        MessageDigest.getInstance(algorithm).digest(bytes)

    private fun pemOf(type: String, der: ByteArray): String {
        val writer = StringWriter()
        PemWriter(writer).use { it.writeObject(PemObject(type, der)) }
        return writer.toString()
    }

    private fun textOf(element: JsonNode, name: String): String? {
        if (!element.isObject) return null
        val node = element.get(name) ?: return null
        return if (node.isString) node.stringValue().takeIf { it.isNotEmpty() } else null
    }

    companion object {
        private const val KEYS = "keys"
        private const val KTY_OCT = "oct"
        private const val X5C = "x5c"
        private const val X5T = "x5t"
        private const val X5T_S256 = "x5t#S256"
        private const val MAX_NAME_LENGTH = 100
        private val CERTIFICATE_MEMBERS = listOf(X5C, X5T, X5T_S256)
        private val UNSAFE_NAME = Regex("[^A-Za-z0-9._-]")
    }
}
