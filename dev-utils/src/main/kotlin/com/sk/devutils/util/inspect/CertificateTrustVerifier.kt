package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.GeneralSecurityException
import java.security.cert.CertPathValidator
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateFactory
import java.security.cert.PKIXParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Date
import java.util.concurrent.CancellationException

internal object CertificateTrustVerifier {
    private const val MAX_BUNDLE_BYTES = 2 * 1024 * 1024
    private const val MAX_CERTIFICATES = 64
    private const val MAX_PATH_DEPTH = 16
    private const val MAX_SEARCH_STEPS = 2000
    private const val MAX_DIRECTORY_ENTRIES = 10000
    private val hashName = Regex("[0-9a-f]{8}\\.[0-9]+", RegexOption.IGNORE_CASE)

    data class Result(val trusted: Boolean, val anchor: String?, val pathLength: Int, val directAnchor: Boolean)

    fun directoryPath(text: String): Path {
        require(text.isNotBlank()) { message("error.directoryPath") }
        val path = Path.of(text)
        require(path.isAbsolute) { message("error.directoryPath") }
        return path.normalize()
    }

    fun directoryAnchors(text: String, cancellation: CancellationToken): List<X509Certificate> {
        val path = directoryPath(text)
        try {
            checkCancelled(cancellation)
            val root = path.toRealPath()
            require(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) { message("error.directory") }
            val candidates = mutableListOf<Path>()
            var entries = 0
            Files.newDirectoryStream(root).use { stream ->
                for (entry in stream) {
                    checkCancelled(cancellation)
                    require(++entries <= MAX_DIRECTORY_ENTRIES) { message("error.directoryLimit") }
                    val name = entry.fileName.toString()
                    if (hashName.matches(name) || listOf(".pem", ".crt", ".cer").any { name.endsWith(it, true) }) {
                        require(candidates.size < MAX_CERTIFICATES) { message("error.directoryLimit") }
                        candidates.add(entry)
                    }
                }
            }
            val resolved = mutableSetOf<Path>()
            val result = mutableListOf<X509Certificate>()
            var total = 0
            for (candidate in candidates.sortedBy { it.fileName.toString() }) {
                checkCancelled(cancellation)
                val file = candidate.toRealPath()
                require(file.parent == root && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    message("error.directoryLink")
                }
                if (!resolved.add(file)) continue
                val bytes = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS).use {
                    it.readNBytes(MAX_BUNDLE_BYTES - total + 1)
                }
                total += bytes.size
                require(total <= MAX_BUNDLE_BYTES) { message("error.bundleSize") }
                val certificates = parseAnchors(bytes.toString(Charsets.UTF_8))
                require(certificates.size == 1) { message("error.directoryFile") }
                result.add(certificates.single())
            }
            require(result.isNotEmpty()) { message("error.directoryEmpty") }
            return result.distinct()
        } catch (failure: IOException) {
            throw IllegalArgumentException(message("error.directory"), failure)
        } catch (failure: DirectoryIteratorException) {
            throw IllegalArgumentException(message("error.directory"), failure)
        } catch (failure: SecurityException) {
            throw IllegalArgumentException(message("error.directory"), failure)
        }
    }

    fun anchors(text: String): List<X509Certificate> = parseAnchors(text).distinct()

    private fun parseAnchors(text: String): List<X509Certificate> {
        require(text.length <= MAX_BUNDLE_BYTES) { message("error.bundleSize") }
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BUNDLE_BYTES) { message("error.bundleSize") }
        val factory = CertificateFactory.getInstance("X.509")
        val result = mutableListOf<X509Certificate>()
        var index = 0
        while (index < text.length) {
            while (index < text.length && text[index].isWhitespace()) index++
            if (index == text.length) break
            val label = listOf("CERTIFICATE", "X509 CERTIFICATE")
                .firstOrNull { text.startsWith("-----BEGIN $it-----", index) }
                ?: throw IllegalArgumentException(message("error.bundle"))
            val endMarker = "-----END $label-----"
            val end = text.indexOf(endMarker, index)
            require(end >= 0 && result.size < MAX_CERTIFICATES) { message("error.bundle") }
            val next = end + endMarker.length
            val input = CertificateDecoderInputReader.read(text.substring(index, next).toByteArray(Charsets.UTF_8), Charsets.UTF_8)
            require(input is CertificateDecoderInput.Blocks && input.format == CertificateDecoderFormat.PEM &&
                input.skippedLabels.isEmpty() && input.blocks.size == 1) { message("error.bundle") }
            try {
                val stream = ByteArrayInputStream(input.blocks.single().der)
                val certificate = factory.generateCertificate(stream) as X509Certificate
                require(stream.available() == 0) { message("error.bundle") }
                result.add(certificate)
            } catch (failure: GeneralSecurityException) {
                throw IllegalArgumentException(message("error.bundle"), failure)
            }
            index = next
        }
        require(result.isNotEmpty()) { message("error.bundle") }
        return result
    }

    fun verify(
        certificates: List<X509Certificate>,
        anchors: List<X509Certificate>,
        instant: Instant,
        cancellation: CancellationToken
    ): Result {
        require(certificates.size in 1..MAX_CERTIFICATES) { message("error.count") }
        checkCancelled(cancellation)
        val target = certificates.first()
        val date = Date.from(instant)
        try {
            target.checkValidity(date)
        } catch (_: GeneralSecurityException) {
            return Result(false, null, 0, false)
        }
        if (target in anchors) return Result(true, target.subjectX500Principal.name, 0, true)
        val candidates = certificates.drop(1).distinct()
        val path = mutableListOf(target)
        var steps = 0
        var incomplete = false
        fun step() {
            checkCancelled(cancellation)
            steps++
            require(steps <= MAX_SEARCH_STEPS) { message("error.searchLimit") }
        }
        fun visit(): Result? {
            checkCancelled(cancellation)
            val current = path.last()
            for (anchor in anchors) {
                if (current.issuerX500Principal != anchor.subjectX500Principal) continue
                step()
                if (validPath(path, anchor, date)) {
                    return Result(true, anchor.subjectX500Principal.name, path.size, false)
                }
            }
            for (issuer in candidates) {
                if (issuer in path || current.issuerX500Principal != issuer.subjectX500Principal) continue
                if (path.size >= MAX_PATH_DEPTH) {
                    incomplete = true
                    continue
                }
                step()
                path.add(issuer)
                val result = visit()
                path.removeAt(path.lastIndex)
                if (result != null) return result
            }
            return null
        }
        val result = visit()
        require(!incomplete || result != null) { message("error.searchLimit") }
        return result ?: Result(false, null, 0, false)
    }

    private fun validPath(path: List<X509Certificate>, anchor: X509Certificate, date: Date): Boolean {
        val parameters = PKIXParameters(setOf(TrustAnchor(anchor, null)))
        parameters.date = date
        parameters.isRevocationEnabled = false
        val certificatePath = CertificateFactory.getInstance("X.509").generateCertPath(path)
        val validator = CertPathValidator.getInstance("PKIX")
        return try {
            validator.validate(certificatePath, parameters)
            true
        } catch (_: CertPathValidatorException) {
            false
        }
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException("Certificate trust verification cancelled")
    }

    private fun message(key: String) = Messages.text("utility.certificate-decoder.trust.$key")
}
