package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.ExampleBinary
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class FileSplitterTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID, displayName = text("name"), category = UtilityCategory.CONVERSION,
        summary = text("summary"), inputKind = InputKind.BINARY,
        options = listOf(
            UtilityOption.Choice(ACTION, text("option.action"), ACTIONS, SPLIT),
            UtilityOption.IntRange(SIZE, text("option.partSize"), 1, MAX_DATA_BYTES, DEFAULT_SIZE,
                OptionCondition.Equals(ACTION, SPLIT))
        ),
        syntaxStyle = SyntaxStyle.NONE, isSecurityTool = false,
        keywords = listOf("split file", "file parts", "reassemble", "join chunks", "binary split"),
        examples = listOf(
            UtilityExample("sample", "utility.file-splitter.example.sample.title", "", null,
                mapOf(SIZE to "5"), ExampleBinary("sample.txt", "Dev Utils example".toByteArray(Charsets.UTF_8)))
        )
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val action = request.options[ACTION] ?: SPLIT
        if (action !in ACTIONS) return listOf(UtilityFinding(ACTION, Messages.text("option.invalid.choice"), ACTIONS, null))
        val sizeText = request.options[SIZE]
        val size = sizeText?.trim()?.toIntOrNull() ?: if (sizeText == null) DEFAULT_SIZE else null
        if (size == null || size !in 1..MAX_DATA_BYTES) {
            return listOf(UtilityFinding(SIZE, Messages.text("option.invalid.integer", "1", MAX_DATA_BYTES.toString()),
                listOf(Messages.text("option.allowed.range", "1", MAX_DATA_BYTES.toString())), null))
        }
        val max = if (action == SPLIT) MAX_DATA_BYTES else MAX_ARCHIVE_BYTES
        if (request.input.size > max) return listOf(finding("error.inputLimit"))
        if (action == SPLIT && partCount(request.input.size, size) > MAX_PARTS) return listOf(finding("error.partCount"))
        if (action == JOIN && request.input.isEmpty()) return listOf(finding("error.archive"))
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        checkCancelled(request.cancellation)
        val action = request.options[ACTION] ?: SPLIT
        val result = if (action == SPLIT) {
            split(request.input, request.options[SIZE]?.trim()?.toInt() ?: DEFAULT_SIZE, request.cancellation)
        } else {
            join(request.input, request.cancellation)
        }
        request.progress.report(100)
        val details = linkedMapOf(
            "action" to action,
            "bytes" to result.originalBytes.toString(),
            "parts" to result.parts.toString(),
            "sha256" to result.sha256
        )
        return UtilityResult(
            result.bytes, SyntaxStyle.NONE, details, listOf(text("warning.checksum")),
            PreviewModel.KeyValueTable(details.toList()), OutputKind.BINARY,
            if (action == SPLIT) "zip" else "bin",
            if (action == SPLIT) "application/zip" else "application/octet-stream"
        )
    }

    override fun supportsStreaming(): Boolean = false

    private data class Result(val bytes: ByteArray, val originalBytes: Int, val parts: Int, val sha256: String)
    private data class Manifest(val size: Int, val partSize: Int, val count: Int, val sha256: String)

    private fun split(input: ByteArray, size: Int, cancellation: CancellationToken): Result {
        val count = partCount(input.size, size)
        val digest = MessageDigest.getInstance("SHA-256")
        var offset = 0
        while (offset < input.size) {
            checkCancelled(cancellation)
            val length = minOf(BUFFER_SIZE, input.size - offset)
            digest.update(input, offset, length)
            offset += length
        }
        val hash = HexFormat.of().formatHex(digest.digest())
        val manifest = "version=1\nsize=${input.size}\npartSize=$size\nparts=$count\nsha256=$hash\n"
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.setLevel(Deflater.NO_COMPRESSION)
            zip.putNextEntry(ZipEntry(MANIFEST_NAME))
            zip.write(manifest.toByteArray(Charsets.US_ASCII))
            zip.closeEntry()
            offset = 0
            for (index in 1..count) {
                checkCancelled(cancellation)
                zip.putNextEntry(ZipEntry(partName(index)))
                val end = minOf(input.size.toLong(), offset.toLong() + size).toInt()
                while (offset < end) {
                    checkCancelled(cancellation)
                    val length = minOf(BUFFER_SIZE, end - offset)
                    zip.write(input, offset, length)
                    offset += length
                }
                zip.closeEntry()
            }
        }
        checkCancelled(cancellation)
        return Result(output.toByteArray(), input.size, count, hash)
    }

    private fun join(input: ByteArray, cancellation: CancellationToken): Result {
        try {
            ZipInputStream(ByteArrayInputStream(input)).use { zip ->
                val first = zip.nextEntry
                require(first != null && !first.isDirectory && first.name == MANIFEST_NAME) { text("error.manifest") }
                val manifestBytes = readEntry(zip, MAX_MANIFEST_BYTES, cancellation)
                val manifest = parseManifest(manifestBytes.toString(Charsets.US_ASCII))
                val output = ByteArrayOutputStream(minOf(manifest.size, BUFFER_SIZE))
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(BUFFER_SIZE)
                var total = 0
                for (index in 1..manifest.count) {
                    checkCancelled(cancellation)
                    val entry = zip.nextEntry
                    require(entry != null && !entry.isDirectory && entry.name == partName(index)) { text("error.parts") }
                    val expected = minOf(manifest.partSize, manifest.size - total)
                    var written = 0
                    while (true) {
                        checkCancelled(cancellation)
                        val read = zip.read(buffer)
                        if (read < 0) break
                        require(read <= expected - written) { text("error.parts") }
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        written += read
                    }
                    require(written == expected) { text("error.parts") }
                    total += written
                }
                checkCancelled(cancellation)
                require(zip.nextEntry == null && total == manifest.size) { text("error.parts") }
                val hash = HexFormat.of().formatHex(digest.digest())
                require(hash == manifest.sha256) { text("error.checksum") }
                return Result(output.toByteArray(), total, manifest.count, hash)
            }
        } catch (failure: IOException) {
            throw IllegalArgumentException(text("error.archive"), failure)
        }
    }

    private fun readEntry(zip: ZipInputStream, max: Int, cancellation: CancellationToken): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(256)
        while (true) {
            checkCancelled(cancellation)
            val read = zip.read(buffer)
            if (read < 0) break
            require(read <= max - result.size()) { text("error.manifest") }
            result.write(buffer, 0, read)
        }
        return result.toByteArray()
    }

    private fun parseManifest(textValue: String): Manifest {
        val values = MANIFEST_PATTERN.matchEntire(textValue) ?: throw IllegalArgumentException(text("error.manifest"))
        val size = values.groupValues[1].toIntOrNull() ?: throw IllegalArgumentException(text("error.manifest"))
        val partSize = values.groupValues[2].toIntOrNull() ?: throw IllegalArgumentException(text("error.manifest"))
        val count = values.groupValues[3].toIntOrNull() ?: throw IllegalArgumentException(text("error.manifest"))
        require(size in 0..MAX_DATA_BYTES && partSize in 1..MAX_DATA_BYTES &&
            count in 0..MAX_PARTS && count == partCount(size, partSize)) { text("error.manifest") }
        return Manifest(size, partSize, count, values.groupValues[4])
    }

    private fun finding(key: String) = UtilityFinding(null, text(key), emptyList(), null)

    companion object {
        const val ID = "file-splitter"
        const val ACTION = "action"
        const val SIZE = "partSize"
        const val SPLIT = "SPLIT"
        const val JOIN = "JOIN"
        const val MAX_DATA_BYTES = 64 * 1024 * 1024
        const val MAX_ARCHIVE_BYTES = MAX_DATA_BYTES + 2 * 1024 * 1024
        const val MAX_PARTS = 1000
        private const val DEFAULT_SIZE = 1024 * 1024
        private const val BUFFER_SIZE = 8192
        private const val MAX_MANIFEST_BYTES = 512
        private const val MANIFEST_NAME = "manifest.txt"
        private val ACTIONS = listOf(SPLIT, JOIN)
        private val MANIFEST_PATTERN = Regex(
            "version=1\nsize=(0|[1-9][0-9]*)\npartSize=([1-9][0-9]*)\nparts=(0|[1-9][0-9]*)\nsha256=([0-9a-f]{64})\n"
        )
        private fun partName(index: Int) = String.format(Locale.ROOT, "part-%06d.bin", index)
        private fun partCount(size: Int, partSize: Int): Int = ((size.toLong() + partSize - 1) / partSize).toInt()
        private fun checkCancelled(cancellation: CancellationToken) {
            if (cancellation.cancelled) throw CancellationException(ID)
        }
        private fun text(key: String) = Messages.text("utility.$ID.$key")
    }
}
