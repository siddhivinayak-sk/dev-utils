package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.analysis.CertificateDetails
import com.sk.cryptoutils.crypto.analysis.CertificateReport
import com.sk.cryptoutils.crypto.analysis.CertificateSourceFormat
import com.sk.cryptoutils.crypto.analysis.CertificateViewer
import com.sk.cryptoutils.crypto.analysis.ValidityState
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayOutputStream
import java.security.interfaces.DSAPublicKey
import java.security.interfaces.ECPublicKey
import java.security.interfaces.EdECPublicKey
import java.security.interfaces.RSAPublicKey
import java.security.interfaces.XECPublicKey
import java.security.spec.NamedParameterSpec
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.concurrent.CancellationException

class CertificateDecoderTool(clock: Clock = Clock.systemUTC()) : Utility {

    private val viewer = CertificateViewer(clock)

    private class Entry(
        val number: Int,
        val details: CertificateDetails,
        val keyAlgorithm: String,
        val keySize: String,
        val extensions: List<CertificateDecoderExtension>
    )

    private class Link(val from: Int, val to: Int, val state: String, val issuer: String, val nextSubject: String)

    private sealed interface Decoded {
        class Success(val input: CertificateDecoderInput.Blocks, val report: CertificateReport) : Decoded
        class Failure(val reason: String, val offset: Int, val position: TextPosition?, val cause: Throwable?) : Decoded
    }

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = text("name"),
        category = UtilityCategory.INSPECTION,
        summary = text("summary"),
        inputKind = InputKind.TEXT_OR_FILE,
        options = emptyList(),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> = when (val decoded = decode(request)) {
        is Decoded.Success -> emptyList()
        is Decoded.Failure -> listOf(UtilityFinding(null, decoded.reason, emptyList(), decoded.position))
    }

    override fun run(request: UtilityRequest): UtilityResult {
        checkCancelled(request.cancellation)
        val success = when (val decoded = decode(request)) {
            is Decoded.Failure ->
                throw CertificateDecoderParseException(decoded.position, decoded.offset, decoded.reason, decoded.cause)
            is Decoded.Success -> decoded
        }
        val entries = success.report.certificates.mapIndexed { index, details ->
            checkCancelled(request.cancellation)
            entryOf(index + 1, details)
        }
        val links = linksOf(success.report)
        checkCancelled(request.cancellation)
        val output = reportText(success.input.format, entries, links)
        return UtilityResult(
            output = output.toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = detailsOf(success.input, entries, links),
            warnings = warningsOf(entries, links, success.input.skippedLabels),
            preview = PreviewModel.GroupedLists(groupsOf(entries, links))
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun decode(request: UtilityRequest): Decoded {
        val input = when (val read = CertificateDecoderInputReader.read(request.input, request.charset)) {
            is CertificateDecoderInput.Invalid -> return Decoded.Failure(read.reason, read.offset, read.position, null)
            is CertificateDecoderInput.Blocks -> read
        }
        val joined = ByteArrayOutputStream()
        input.blocks.forEach { joined.write(it.der) }
        val report = try {
            viewer.parse(joined.toByteArray(), null, CertificateSourceFormat.DER)
        } catch (failure: Exception) {
            return locateFailure(input, failure)
        }
        return Decoded.Success(input, report)
    }

    private fun locateFailure(input: CertificateDecoderInput.Blocks, failure: Exception): Decoded.Failure {
        if (input.blocks.size > 1) {
            input.blocks.forEachIndexed { index, block ->
                val problem = try {
                    viewer.parse(block.der, null, CertificateSourceFormat.DER)
                    null
                } catch (blockFailure: Exception) {
                    blockFailure
                }
                if (problem != null) {
                    val reason = text("invalid.certificate", (index + 1).toString(), messageOf(problem))
                    return Decoded.Failure(reason, block.offset, block.position, problem)
                }
            }
        }
        val block = input.blocks.first()
        return Decoded.Failure(text("invalid.der", messageOf(failure)), block.offset, block.position, failure)
    }

    private fun messageOf(failure: Exception): String = failure.message?.ifBlank { null } ?: failure.javaClass.simpleName

    private fun entryOf(number: Int, details: CertificateDetails): Entry {
        val key = keyOf(details)
        val extensions = CertificateDecoderExtensions.describe(details.certificate, details.extensions)
        return Entry(number, details, key.first, key.second, extensions)
    }

    private fun keyOf(details: CertificateDetails): Pair<String, String> = when (val key = details.certificate.publicKey) {
        is RSAPublicKey -> details.publicKeyAlgorithm to bits(key.modulus.bitLength())
        is ECPublicKey -> {
            val size = key.params.curve.field.fieldSize
            val curve = details.publicKeySize
            val named = curve.isNotBlank() && !curve.endsWith(BITS_SUFFIX)
            details.publicKeyAlgorithm to if (named) text("value.curve", curve, size.toString()) else bits(size)
        }
        is EdECPublicKey -> key.params.name to bits(edwardsBits(key.params.name))
        is XECPublicKey -> {
            val name = (key.params as? NamedParameterSpec)?.name ?: key.algorithm
            name to bits(edwardsBits(name))
        }
        is DSAPublicKey -> details.publicKeyAlgorithm to (key.params?.p?.bitLength()?.let(::bits) ?: text("value.unknown"))
        else -> details.publicKeyAlgorithm to details.publicKeySize.ifBlank { text("value.unknown") }
    }

    private fun edwardsBits(name: String): Int = if (name.contains(ED448_MARKER)) ED448_BITS else ED25519_BITS

    private fun bits(count: Int): String = text("value.bits", count.toString())

    private fun linksOf(report: CertificateReport): List<Link> = report.chainLinks.map { link ->
        val subject = report.certificates[link.subjectIndex].certificate
        val issuer = report.certificates[link.issuerIndex].certificate
        val state = when {
            link.verified -> LINK_SIGNED
            subject.issuerX500Principal == issuer.subjectX500Principal -> LINK_NAME_MATCH
            else -> LINK_UNRELATED
        }
        Link(
            link.subjectIndex + 1,
            link.issuerIndex + 1,
            state,
            subject.issuerX500Principal.name,
            issuer.subjectX500Principal.name
        )
    }

    private fun linkText(link: Link): String =
        text("chain.${link.state}", link.from.toString(), link.to.toString(), link.issuer, link.nextSubject)

    private fun chainLines(entries: List<Entry>, links: List<Link>): List<String> {
        if (entries.size < 2) return emptyList()
        val last = entries.last()
        val terminal = if (last.details.selfSigned) {
            text("chain.root", last.number.toString())
        } else {
            text("chain.open", last.number.toString(), last.details.issuer)
        }
        return links.map(::linkText) + terminal
    }

    private fun rowsOf(entry: Entry): List<Pair<String, String>> {
        val details = entry.details
        return listOf(
            label(FIELD_STATUS) to statusText(details),
            label(FIELD_SUBJECT) to details.subject,
            label(FIELD_ISSUER) to details.issuer,
            label(FIELD_SERIAL_NUMBER) to details.serialNumber,
            label(FIELD_NOT_BEFORE) to instantText(details.notBefore),
            label(FIELD_NOT_AFTER) to instantText(details.notAfter),
            label(FIELD_PUBLIC_KEY) to text("value.publicKey", entry.keyAlgorithm, entry.keySize),
            label(FIELD_SIGNATURE_ALGORITHM) to
                text("value.signature", details.signatureAlgorithm, details.certificate.sigAlgOID),
            label(FIELD_SELF_SIGNED) to text(if (details.selfSigned) "value.yes" else "value.no"),
            label(FIELD_SHA1_FINGERPRINT) to details.fingerprintSha1,
            label(FIELD_SHA256_FINGERPRINT) to details.fingerprintSha256
        )
    }

    private fun statusText(details: CertificateDetails): String {
        val validity = details.validity
        return when (validity.state) {
            ValidityState.VALID ->
                text("status.VALID", days(validity.remainingDays), instantText(details.notAfter))
            ValidityState.EXPIRED ->
                text("status.EXPIRED", days(validity.elapsedDays), instantText(details.notAfter))
            ValidityState.NOT_YET_VALID ->
                text("status.NOT_YET_VALID", days(validity.remainingDays), instantText(details.notBefore))
        }
    }

    private fun days(value: Long?): String = (value ?: 0L).toString()

    private fun extensionHeading(extension: CertificateDecoderExtension): String =
        text(if (extension.critical) "extension.headingCritical" else "extension.heading", extension.name, extension.oid)

    private fun reportText(format: CertificateDecoderFormat, entries: List<Entry>, links: List<Link>): String {
        val lines = ArrayList<String>()
        lines += row(label(DETAIL_CERTIFICATE_COUNT), entries.size.toString())
        lines += row(label(DETAIL_INPUT_FORMAT), text("format.${format.name}"))
        entries.forEach { entry ->
            lines += ""
            lines += text("heading", entry.number.toString(), entries.size.toString())
            rowsOf(entry).forEach { (name, value) -> lines += INDENT + row(name, value) }
            lines += INDENT + row(label(FIELD_EXTENSION_COUNT), extensionCountText(entry))
            entry.extensions.forEach { extension ->
                lines += INDENT.repeat(2) + extensionHeading(extension)
                extension.values.forEach { lines += INDENT.repeat(3) + it }
            }
        }
        val chain = chainLines(entries, links)
        if (chain.isNotEmpty()) {
            lines += ""
            lines += text("label.chain")
            chain.forEach { lines += INDENT + it }
        }
        return lines.joinToString(LINE_FEED)
    }

    private fun extensionCountText(entry: Entry): String =
        if (entry.extensions.isEmpty()) text("value.none") else entry.extensions.size.toString()

    private fun groupsOf(entries: List<Entry>, links: List<Link>): Map<String, List<String>> {
        val groups = LinkedHashMap<String, List<String>>()
        entries.forEach { entry ->
            val key = text("group", entry.number.toString(), entries.size.toString(), entry.details.subject)
            val extensionRows = entry.extensions.map { row(extensionHeading(it), it.values.joinToString(VALUE_SEPARATOR)) }
            groups[key] = rowsOf(entry).map { (name, value) -> row(name, value) } + extensionRows
        }
        val chain = chainLines(entries, links)
        if (chain.isNotEmpty()) groups[text("label.chain")] = chain
        return groups
    }

    private fun detailsOf(
        input: CertificateDecoderInput.Blocks,
        entries: List<Entry>,
        links: List<Link>
    ): Map<String, String> {
        val details = linkedMapOf(
            DETAIL_CERTIFICATE_COUNT to entries.size.toString(),
            DETAIL_INPUT_FORMAT to input.format.name,
            DETAIL_VALID_COUNT to entries.count { it.details.validity.state == ValidityState.VALID }.toString(),
            DETAIL_SKIPPED_BLOCKS to input.skippedLabels.size.toString()
        )
        entries.forEach { entry ->
            val certificate = entry.details
            val values = listOf(
                FIELD_STATUS to certificate.validity.state.name,
                FIELD_SUBJECT to certificate.subject,
                FIELD_ISSUER to certificate.issuer,
                FIELD_SERIAL_NUMBER to certificate.serialNumber,
                FIELD_NOT_BEFORE to instantText(certificate.notBefore),
                FIELD_NOT_AFTER to instantText(certificate.notAfter),
                FIELD_PUBLIC_KEY_ALGORITHM to entry.keyAlgorithm,
                FIELD_PUBLIC_KEY_SIZE to entry.keySize,
                FIELD_SIGNATURE_ALGORITHM to certificate.signatureAlgorithm,
                FIELD_SHA1_FINGERPRINT to certificate.fingerprintSha1,
                FIELD_SHA256_FINGERPRINT to certificate.fingerprintSha256,
                FIELD_SELF_SIGNED to certificate.selfSigned.toString(),
                FIELD_EXTENSION_COUNT to entry.extensions.size.toString(),
                FIELD_EXTENSIONS to entry.extensions.joinToString(VALUE_SEPARATOR) { it.oid }
            )
            values.forEach { (field, value) -> details[certificateDetailKey(entry.number, field)] = value }
        }
        links.forEach { details[chainDetailKey(it.from)] = it.state }
        return details
    }

    private fun warningsOf(entries: List<Entry>, links: List<Link>, skipped: List<String>): List<String> {
        val warnings = ArrayList<String>()
        entries.forEach { entry ->
            val certificate = entry.details
            val number = entry.number.toString()
            when (certificate.validity.state) {
                ValidityState.EXPIRED ->
                    warnings += text("warning.EXPIRED", number, certificate.subject, instantText(certificate.notAfter))
                ValidityState.NOT_YET_VALID ->
                    warnings += text("warning.NOT_YET_VALID", number, certificate.subject, instantText(certificate.notBefore))
                ValidityState.VALID -> Unit
            }
        }
        links.filter { it.state != LINK_SIGNED }.forEach { warnings += linkText(it) }
        if (skipped.isNotEmpty()) {
            warnings += text("warning.skipped", skipped.size.toString(), skipped.joinToString(VALUE_SEPARATOR))
        }
        return warnings
    }

    private fun instantText(instant: Instant): String = DateTimeFormatter.ISO_INSTANT.format(instant)

    private fun row(name: String, value: String): String = text("row", name, value)

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException(ID)
    }

    companion object {
        const val ID = "certificate-decoder"
        const val FORMAT_PEM = "PEM"
        const val FORMAT_DER = "DER"
        const val FORMAT_BASE64 = "BASE64"
        const val STATUS_VALID = "VALID"
        const val STATUS_EXPIRED = "EXPIRED"
        const val STATUS_NOT_YET_VALID = "NOT_YET_VALID"
        const val LINK_SIGNED = "SIGNED"
        const val LINK_NAME_MATCH = "NAME_MATCH"
        const val LINK_UNRELATED = "UNRELATED"
        const val DETAIL_CERTIFICATE_COUNT = "certificateCount"
        const val DETAIL_INPUT_FORMAT = "inputFormat"
        const val DETAIL_VALID_COUNT = "validCount"
        const val DETAIL_SKIPPED_BLOCKS = "skippedBlocks"
        const val DETAIL_CERTIFICATE_PREFIX = "certificate."
        const val DETAIL_CHAIN_PREFIX = "chain."
        const val FIELD_STATUS = "status"
        const val FIELD_SUBJECT = "subject"
        const val FIELD_ISSUER = "issuer"
        const val FIELD_SERIAL_NUMBER = "serialNumber"
        const val FIELD_NOT_BEFORE = "notBefore"
        const val FIELD_NOT_AFTER = "notAfter"
        const val FIELD_PUBLIC_KEY = "publicKey"
        const val FIELD_PUBLIC_KEY_ALGORITHM = "publicKeyAlgorithm"
        const val FIELD_PUBLIC_KEY_SIZE = "publicKeySize"
        const val FIELD_SIGNATURE_ALGORITHM = "signatureAlgorithm"
        const val FIELD_SHA1_FINGERPRINT = "sha1Fingerprint"
        const val FIELD_SHA256_FINGERPRINT = "sha256Fingerprint"
        const val FIELD_SELF_SIGNED = "selfSigned"
        const val FIELD_EXTENSION_COUNT = "extensionCount"
        const val FIELD_EXTENSIONS = "extensions"
        private const val KEY_PREFIX = "utility.certificate-decoder."
        private const val BITS_SUFFIX = "bits"
        private const val ED448_MARKER = "448"
        private const val ED448_BITS = 448
        private const val ED25519_BITS = 256
        private const val INDENT = "  "
        private const val LINE_FEED = "\n"
        private const val VALUE_SEPARATOR = ", "

        fun certificateDetailKey(number: Int, field: String): String = "$DETAIL_CERTIFICATE_PREFIX$number.$field"

        fun chainDetailKey(number: Int): String = DETAIL_CHAIN_PREFIX + number

        private fun text(key: String, vararg args: String): String = Messages.text(KEY_PREFIX + key, *args)

        private fun label(field: String): String = text("label.$field")
    }
}
