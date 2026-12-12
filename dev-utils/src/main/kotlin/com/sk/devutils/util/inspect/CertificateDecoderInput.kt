package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.TextPosition
import java.io.IOException
import java.nio.charset.Charset
import java.util.Base64
import java.util.Locale
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.SignedData

internal enum class CertificateDecoderFormat { PEM, DER, BASE64 }

internal class CertificateDecoderBlock(val der: ByteArray, val offset: Int, val position: TextPosition?)

internal sealed interface CertificateDecoderInput {
    class Blocks(
        val format: CertificateDecoderFormat,
        val blocks: List<CertificateDecoderBlock>,
        val skippedLabels: List<String>
    ) : CertificateDecoderInput

    class Invalid(val reason: String, val offset: Int, val position: TextPosition?) : CertificateDecoderInput
}

internal object CertificateDecoderInputReader {
    private const val KEY_PREFIX = "utility.certificate-decoder."
    private const val BEGIN_MARKER = "-----BEGIN"
    private const val ARMOR_DASHES = "-----"
    private const val BYTE_ORDER_MARK = "\uFEFF"
    private const val REPLACEMENT_CHARACTER = '\uFFFD'
    private const val DER_SEQUENCE = 0x30
    private const val DER_LONG_LENGTH_MIN = 0x80
    private const val DER_LONG_LENGTH_MAX = 0x84
    private const val DER_MIN_SIZE = 4
    private const val BYTE_MASK = 0xFF
    private const val BASE64_QUANTUM = 4
    private const val PADDING = '='
    private const val MIN_BARE_LENGTH = 64
    private val BEGIN_LINE = Regex("-----BEGIN ([A-Z0-9 ]+)-----")
    private val CERTIFICATE_LABELS = setOf("CERTIFICATE", "X509 CERTIFICATE")
    private const val PKCS7_LABEL = "PKCS7"
    private const val MAX_PKCS7_PEM_CHARS = 8 * 1024 * 1024
    private val SIGNED_DATA_OID = byteArrayOf(0x06, 0x09, 0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x07, 0x02)

    private sealed interface Body {
        class Decoded(val der: ByteArray) : Body
        class Failed(val invalid: CertificateDecoderInput.Invalid) : Body
    }

    fun read(bytes: ByteArray, charset: Charset): CertificateDecoderInput {
        if (looksLikeDer(bytes) || hasPkcs7Header(bytes)) {
            val block = CertificateDecoderBlock(bytes, 0, null)
            return CertificateDecoderInput.Blocks(CertificateDecoderFormat.DER, listOf(block), emptyList())
        }
        val text = String(bytes, charset).removePrefix(BYTE_ORDER_MARK)
        if (text.isBlank()) return CertificateDecoderInput.Invalid(Messages.text(KEY_PREFIX + "invalid.empty"), 0, null)
        return if (text.contains(BEGIN_MARKER)) readPem(text) else readBase64(text)
    }

    fun positionAt(text: String, offset: Int): TextPosition {
        val end = offset.coerceIn(0, text.length)
        val line = 1 + text.take(end).count { it == '\n' }
        val lineStart = text.lastIndexOf('\n', end - 1) + 1
        return TextPosition(line, end - lineStart + 1)
    }

    private fun looksLikeDer(bytes: ByteArray): Boolean =
        bytes.size >= DER_MIN_SIZE &&
            bytes[0].toInt() and BYTE_MASK == DER_SEQUENCE &&
            bytes[1].toInt() and BYTE_MASK in DER_LONG_LENGTH_MIN..DER_LONG_LENGTH_MAX

    private fun readPem(text: String): CertificateDecoderInput {
        val blocks = ArrayList<CertificateDecoderBlock>()
        val skipped = ArrayList<String>()
        var firstSkipped = -1
        var cursor = 0
        while (true) {
            val begin = text.indexOf(BEGIN_MARKER, cursor)
            blocks += bareBlocks(text, cursor, if (begin < 0) text.length else begin)
            if (begin < 0) break
            val match = BEGIN_LINE.matchAt(text, begin) ?: return invalid(text, begin, "invalid.armor")
            val label = match.groupValues[1]
            val bodyStart = match.range.last + 1
            val endLine = ARMOR_DASHES + "END " + label + ARMOR_DASHES
            val end = text.indexOf(endLine, bodyStart)
            val nested = text.indexOf(BEGIN_MARKER, bodyStart)
            if (end < 0 || nested in bodyStart until end) return invalid(text, begin, "invalid.unterminated", label)
            if (label in CERTIFICATE_LABELS || label == PKCS7_LABEL) {
                if (label == PKCS7_LABEL && text.length > MAX_PKCS7_PEM_CHARS) {
                    return invalid(text, begin, "invalid.pkcs7PemLimit")
                }
                when (val body = decodePemBody(text, label, begin, bodyStart, end)) {
                    is Body.Failed -> return body.invalid
                    is Body.Decoded -> {
                        if (label == PKCS7_LABEL && !hasPkcs7Header(body.der)) {
                            return invalid(text, begin, "invalid.pkcs7Label")
                        }
                        if (label in CERTIFICATE_LABELS && hasPkcs7Header(body.der)) {
                            return invalid(text, begin, "invalid.certificateLabel")
                        }
                        blocks += CertificateDecoderBlock(body.der, begin, positionAt(text, begin))
                    }
                }
            } else {
                if (firstSkipped < 0) firstSkipped = begin
                skipped += label
            }
            cursor = end + endLine.length
        }
        if (blocks.isEmpty()) return invalid(text, firstSkipped, "invalid.noCertificate", skipped.joinToString(", "))
        return CertificateDecoderInput.Blocks(CertificateDecoderFormat.PEM, blocks, skipped)
    }

    private fun decodePemBody(text: String, label: String, begin: Int, start: Int, end: Int): Body {
        val compact = StringBuilder(end - start)
        for (index in start until end) {
            val character = text[index]
            if (character.isWhitespace()) continue
            if (!isStandardBase64(character)) {
                return Body.Failed(invalid(text, index, "invalid.pemCharacter", label, characterText(character)))
            }
            compact.append(character)
        }
        if (compact.isEmpty()) return Body.Failed(invalid(text, begin, "invalid.pemEmpty", label))
        return try {
            Body.Decoded(Base64.getDecoder().decode(compact.toString()))
        } catch (malformed: IllegalArgumentException) {
            val first = firstContentOffset(text, start)
            Body.Failed(invalid(text, first, "invalid.pemBase64", label, malformed.message.orEmpty()))
        }
    }

    private fun bareBlocks(text: String, start: Int, end: Int): List<CertificateDecoderBlock> =
        segments(text, start, end).mapNotNull { range ->
            val compact = text.substring(range.first, range.last + 1).filterNot { it.isWhitespace() }
            if (compact.length < MIN_BARE_LENGTH || !compact.all(::isStandardBase64)) return@mapNotNull null
            val der = try {
                Base64.getDecoder().decode(compact)
            } catch (malformed: IllegalArgumentException) {
                return@mapNotNull null
            }
            if (!looksLikeDer(der) && !hasPkcs7Header(der)) return@mapNotNull null
            CertificateDecoderBlock(der, range.first, positionAt(text, range.first))
        }

    private fun segments(text: String, start: Int, end: Int): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        var segmentStart = -1
        var lastContent = -1
        var index = start
        while (index < end) {
            val lineEnd = text.indexOf('\n', index).let { if (it < 0 || it >= end) end else it }
            val line = text.substring(index, lineEnd)
            if (line.isBlank()) {
                if (segmentStart >= 0) ranges += segmentStart..lastContent
                segmentStart = -1
            } else {
                if (segmentStart < 0) segmentStart = index + line.indexOfFirst { !it.isWhitespace() }
                lastContent = index + line.indexOfLast { !it.isWhitespace() }
            }
            index = lineEnd + 1
        }
        if (segmentStart >= 0) ranges += segmentStart..lastContent
        return ranges
    }

    private fun readBase64(text: String): CertificateDecoderInput {
        val parts = segments(text, 0, text.length)
        if (parts.size > 1) {
            val blocks = bareBlocks(text, 0, text.length)
            if (blocks.size == parts.size) return CertificateDecoderInput.Blocks(CertificateDecoderFormat.BASE64, blocks, emptyList())
        }
        val compact = StringBuilder(text.length)
        for ((index, character) in text.withIndex()) {
            if (character.isWhitespace()) continue
            when {
                isStandardBase64(character) -> compact.append(character)
                character == '-' -> compact.append('+')
                character == '_' -> compact.append('/')
                character == REPLACEMENT_CHARACTER || character.isISOControl() ->
                    return CertificateDecoderInput.Invalid(Messages.text(KEY_PREFIX + "invalid.binary"), 0, null)
                else -> return invalid(text, index, "invalid.character", characterText(character))
            }
        }
        val first = firstContentOffset(text, 0)
        val unpadded = compact.trimEnd(PADDING)
        val padding = (BASE64_QUANTUM - unpadded.length % BASE64_QUANTUM) % BASE64_QUANTUM
        val der = try {
            Base64.getDecoder().decode(unpadded.toString() + PADDING.toString().repeat(padding))
        } catch (malformed: IllegalArgumentException) {
            return invalid(text, first, "invalid.base64", malformed.message.orEmpty())
        }
        val block = CertificateDecoderBlock(der, first, positionAt(text, first))
        return CertificateDecoderInput.Blocks(CertificateDecoderFormat.BASE64, listOf(block), emptyList())
    }

    private fun isStandardBase64(character: Char): Boolean =
        character in 'A'..'Z' || character in 'a'..'z' || character in '0'..'9' ||
            character == '+' || character == '/' || character == PADDING

    fun hasPkcs7Header(bytes: ByteArray): Boolean {
        if (bytes.size < 2 || bytes[0].toInt() and BYTE_MASK != DER_SEQUENCE) return false
        val length = bytes[1].toInt() and BYTE_MASK
        val offset = if (length <= 0x80) 2 else 2 + (length and 0x7f)
        if (offset > bytes.size - SIGNED_DATA_OID.size) return false
        return SIGNED_DATA_OID.indices.all { bytes[offset + it] == SIGNED_DATA_OID[it] }
    }

    fun pkcs7CertificateCount(bytes: ByteArray): Int? = try {
        val content = ContentInfo.getInstance(ASN1Primitive.fromByteArray(bytes))
        if (content.contentType != CMSObjectIdentifiers.signedData) null
        else content.content?.let { SignedData.getInstance(it).certificates?.size() ?: 0 }
    } catch (failure: IOException) {
        null
    } catch (failure: IllegalArgumentException) {
        null
    } catch (failure: ClassCastException) {
        null
    } catch (failure: IndexOutOfBoundsException) {
        null
    } catch (failure: NoSuchElementException) {
        null
    }

    private fun firstContentOffset(text: String, start: Int): Int {
        var index = start
        while (index < text.length && text[index].isWhitespace()) index++
        return index
    }

    private fun characterText(character: Char): String {
        val code = String.format(Locale.ROOT, "U+%04X", character.code)
        return if (character.isLetterOrDigit() || character.code in PRINTABLE_ASCII) "\"$character\" ($code)" else code
    }

    private fun invalid(text: String, offset: Int, key: String, vararg args: String): CertificateDecoderInput.Invalid {
        val reason = Messages.text(KEY_PREFIX + key, *args)
        val safeOffset = offset.coerceAtLeast(0)
        return CertificateDecoderInput.Invalid(reason, safeOffset, positionAt(text, safeOffset))
    }

    private val PRINTABLE_ASCII = 0x21..0x7E
}
