package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.FilesystemMutationLedger
import com.sk.devutils.persist.FilesystemMutationRecord
import com.sk.devutils.persist.FilesystemMutationState
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.cert.CertificateFactory
import java.security.cert.X509CRL
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.util.io.pem.PemReader

internal data class HashRehashOutcome(
    val record: FilesystemMutationRecord,
    val created: List<String>,
    val existing: List<String>
)

internal object HashDirectoryRehasher {
    const val SYMLINK = "symlink"
    const val COPY = "copy"

    private const val MAX_FILES = 10_000
    private const val MAX_OBJECTS = 64
    private const val MAX_TOTAL_BYTES = 4 * 1024 * 1024
    private const val MAX_SINGLE_FILE_BYTES = 1024 * 1024
    private val sourceExtensions = setOf("pem", "crt", "cer", "crl")

    private data class PemSource(val type: String, val der: ByteArray)

    private sealed interface Entry {
        val source: Path
        val der: ByteArray
        val sourceContent: ByteArray
        val hash: String

        data class Certificate(
            override val source: Path,
            override val der: ByteArray,
            override val sourceContent: ByteArray,
            override val hash: String
        ) : Entry

        data class Crl(
            override val source: Path,
            override val der: ByteArray,
            override val sourceContent: ByteArray,
            override val hash: String
        ) : Entry
    }

    fun directory(value: String): Path {
        val path = try {
            Path.of(value.trim())
        } catch (failure: RuntimeException) {
            throw IllegalArgumentException(Messages.text("utility.certificate-decoder.rehash.invalidDirectory"), failure)
        }
        require(path.isAbsolute) { Messages.text("utility.certificate-decoder.rehash.absoluteDirectory") }
        require(!Files.isSymbolicLink(path) && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            Messages.text("utility.certificate-decoder.rehash.invalidDirectory")
        }
        return try {
            path.toRealPath()
        } catch (failure: IOException) {
            throw IllegalArgumentException(Messages.text("utility.certificate-decoder.rehash.directoryRead"), failure)
        }
    }

    fun run(
        directory: Path,
        mode: String,
        cancellation: CancellationToken,
        ledger: FilesystemMutationLedger
    ): HashRehashOutcome {
        require(mode == SYMLINK || mode == COPY) { Messages.text("option.invalid.choice") }
        val entries = readEntries(directory, cancellation)
        val operationId = UUID.randomUUID()
        ledger.begin(operationId, ACTION, directory)
        val created = ArrayList<String>()
        val existing = ArrayList<String>()
        var terminal = FilesystemMutationState.SUCCEEDED
        var message: String? = null
        try {
            val certificates = entries.filterIsInstance<Entry.Certificate>()
            val crls = entries.filterIsInstance<Entry.Crl>()
            val emitted = HashSet<String>()
            for (entry in certificates + crls) {
                checkCancelled(cancellation)
                val prefix = if (entry is Entry.Certificate) entry.hash else "${entry.hash}.r"
                var sequence = 0
                while (true) {
                    val suffix = if (entry is Entry.Certificate) ".$sequence" else "$sequence"
                    val name = prefix + suffix
                    if (!emitted.add(name)) {
                        sequence++
                        continue
                    }
                    val target = directory.resolve(name)
                    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                        if (isSameTarget(directory, target, entry)) {
                            existing += name
                            break
                        }
                        sequence++
                        continue
                    }
                    writeTarget(directory, target, entry, mode, operationId, ledger, created)
                    break
                }
            }
            checkCancelled(cancellation)
        } catch (failure: CancellationException) {
            terminal = FilesystemMutationState.CANCELLED
            message = failure.message
        } catch (failure: IOException) {
            terminal = FilesystemMutationState.FAILED
            message = failure.javaClass.simpleName
        } catch (failure: UnsupportedOperationException) {
            terminal = FilesystemMutationState.FAILED
            message = failure.javaClass.simpleName
        } catch (failure: SecurityException) {
            terminal = FilesystemMutationState.FAILED
            message = failure.javaClass.simpleName
        }
        val record = ledger.finish(operationId, terminal, message)
        return HashRehashOutcome(record, created.toList(), existing.toList())
    }

    private fun readEntries(directory: Path, cancellation: CancellationToken): List<Entry> {
        val files = ArrayList<Path>()
        var scanned = 0
        Files.newDirectoryStream(directory).use { stream: DirectoryStream<Path> ->
            for (path in stream) {
                checkCancelled(cancellation)
                scanned++
                if (scanned > MAX_FILES) fail("limit")
                val extension = path.fileName.toString().substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (extension !in sourceExtensions) continue
                if (Files.isSymbolicLink(path)) fail("symlinkSource")
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue
                files.add(path)
            }
        }
        files.sortBy { it.fileName.toString() }
        val certificates = LinkedHashMap<String, Entry.Certificate>()
        val crls = LinkedHashMap<String, Entry.Crl>()
        var totalBytes = 0L
        for (path in files) {
            checkCancelled(cancellation)
            val size = Files.size(path)
            if (size <= 0 || size > MAX_SINGLE_FILE_BYTES) fail("limit")
            totalBytes += size
            if (totalBytes > MAX_TOTAL_BYTES) fail("limit")
            val input = readBounded(path) ?: fail("changedSource")
            if (input.isEmpty() || input.size.toLong() != size) fail("changedSource")
            val pem = readSinglePem(input)
            when (pem.type) {
                "X509 CRL" -> {
                    val crl = parseCrl(pem.der)
                    val hash = HashDirectoryExporter.subjectHash(X500Name.getInstance(crl.issuerX500Principal.encoded))
                    crls.putIfAbsent(sha256(crl.encoded), Entry.Crl(path, crl.encoded, input, hash))
                    if (crls.size > MAX_OBJECTS) fail("limit")
                }
                "CERTIFICATE" -> {
                    if (path.fileName.toString().substringAfterLast('.', "").equals("crl", true)) fail("invalidPem")
                    val certificate = parseCertificate(pem.der)
                    val hash = HashDirectoryExporter.subjectHash(X500Name.getInstance(certificate.subjectX500Principal.encoded))
                    certificates.putIfAbsent(sha256(certificate.encoded), Entry.Certificate(path, certificate.encoded, input, hash))
                    if (certificates.size > MAX_OBJECTS) fail("limit")
                }
                else -> fail("invalidPem")
            }
        }
        if (certificates.isEmpty() && crls.isEmpty()) fail("emptyDirectory")
        return certificates.values.toList() + crls.values.toList()
    }

    private fun readSinglePem(input: ByteArray): PemSource {
        val text = try {
            StandardCharsets.US_ASCII.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(input)).toString()
        } catch (failure: java.nio.charset.CharacterCodingException) {
            throw IllegalArgumentException(Messages.text("utility.certificate-decoder.rehash.invalidPem"), failure)
        }
        val normalized = text.trim()
        val blocks = Regex(
            """\A-----BEGIN (CERTIFICATE|X509 CRL)-----\r?\n[A-Za-z0-9+/=\r\n]+\r?\n-----END \1-----\z"""
        ).matchEntire(normalized) ?: fail("invalidPem")
        val expectedType = blocks.groupValues[1]
        return PemReader(StringReader(normalized)).use { reader ->
            val pem = reader.readPemObject() ?: fail("invalidPem")
            if (reader.readPemObject() != null) fail("multipleObjects")
            if (pem.type != expectedType) fail("invalidPem")
            PemSource(expectedType, pem.content)
        }
    }

    private fun parseCertificate(der: ByteArray): X509Certificate {
        canonicalDer(der)
        val input = ByteArrayInputStream(der)
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(input) as? X509Certificate
            ?: fail("invalidPem")
        if (input.available() != 0) fail("invalidPem")
        return certificate
    }

    private fun parseCrl(der: ByteArray): X509CRL {
        canonicalDer(der)
        val input = ByteArrayInputStream(der)
        val crl = CertificateFactory.getInstance("X.509").generateCRL(input) as? X509CRL
            ?: fail("invalidPem")
        if (input.available() != 0) fail("invalidPem")
        return crl
    }

    private fun canonicalDer(der: ByteArray) {
        if (!ASN1Primitive.fromByteArray(der).getEncoded(ASN1Encoding.DER).contentEquals(der)) fail("invalidPem")
    }

    private fun isSameTarget(directory: Path, target: Path, entry: Entry): Boolean {
        if (Files.isSymbolicLink(target)) {
            val link = Files.readSymbolicLink(target)
            if (link.isAbsolute) return false
            val resolved = target.parent.resolve(link).normalize()
            return resolved.parent == directory && isSameFile(resolved, entry)
        }
        return isSameFile(target, entry)
    }

    private fun isSameFile(path: Path, entry: Entry): Boolean {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > MAX_SINGLE_FILE_BYTES) return false
        val encoded = try {
            val content = readBounded(path) ?: return false
            val pem = readSinglePem(content).der
            when (entry) {
                is Entry.Certificate -> parseCertificate(pem).encoded
                is Entry.Crl -> parseCrl(pem).encoded
            }
        } catch (failure: Exception) {
            if (failure is IOException || failure is java.security.cert.CertificateException ||
                failure is java.security.cert.CRLException || failure is IllegalArgumentException
            ) return false
            throw failure
        }
        return encoded.contentEquals(entry.der)
    }

    private fun writeTarget(
        directory: Path,
        target: Path,
        entry: Entry,
        mode: String,
        operationId: UUID,
        ledger: FilesystemMutationLedger,
        created: MutableList<String>
    ) {
        require(target.parent == directory) { "Hashed target escaped the selected directory" }
        if (mode == SYMLINK && readBounded(entry.source)?.contentEquals(entry.sourceContent) != true) fail("changedSource")
        val mutation = if (mode == SYMLINK) "SYMLINK" else "COPY"
        val intent = ledger.recordIntent(operationId, target, mutation)
        if (mode == SYMLINK) {
            Files.createSymbolicLink(target, target.fileSystem.getPath(entry.source.fileName.toString()))
        } else {
            Files.write(target, entry.sourceContent, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        }
        ledger.completeTarget(operationId, intent)
        created += target.fileName.toString()
    }

    private fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun readBounded(path: Path): ByteArray? =
        Files.newInputStream(path).use { stream ->
            stream.readNBytes(MAX_SINGLE_FILE_BYTES + 1).takeIf { it.size <= MAX_SINGLE_FILE_BYTES }
        }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException("Certificate hash rehash cancelled")
    }

    private fun fail(key: String): Nothing =
        throw IllegalArgumentException(Messages.text("utility.certificate-decoder.rehash.$key"))

    private const val ACTION = "certificate-crl-rehash"
}
