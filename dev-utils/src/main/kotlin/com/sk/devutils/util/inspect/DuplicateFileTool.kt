package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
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
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Arrays
import java.util.concurrent.CancellationException
import tools.jackson.databind.json.JsonMapper

class DuplicateFileTool internal constructor(
    private val maxReadBytes: Long = MAX_READ_BYTES,
    private val maxVisitedEntries: Int = MAX_FILES
) : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID, displayName = text("name"), category = UtilityCategory.INSPECTION,
        summary = text("summary"), inputKind = InputKind.TEXT,
        options = listOf(UtilityOption.Toggle(RECURSIVE, text("option.recursive"), false)),
        syntaxStyle = SyntaxStyle.NONE, isSecurityTool = false, autoRunSupported = false,
        keywords = listOf("duplicate files", "file duplicates", "identical files", "duplicate detector", "file comparison"),
        examples = listOf(UtilityExample("paths", "utility.duplicate-files.example.paths.title",
            Path.of(System.getProperty("user.home")).resolve("replace-with-a-folder").toString(), null, emptyMap()))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val recursive = request.options[RECURSIVE] ?: "false"
        if (recursive != "true" && recursive != "false") {
            return listOf(UtilityFinding(RECURSIVE, Messages.text("option.invalid.toggle"), listOf("true", "false"), null))
        }
        return try {
            paths(request)
            emptyList()
        } catch (failure: IllegalArgumentException) {
            listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), null))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val scan = collect(paths(request), request.options[RECURSIVE] == "true", request.cancellation)
        val budget = Budget(maxReadBytes)
        val groups = mutableListOf<Map<String, Any>>()
        scan.files.groupBy { it.size }.values.filter { it.size > 1 }.forEach { sameSize ->
            val hashes = linkedMapOf<String, MutableList<Snapshot>>()
            sameSize.forEach { file ->
                val hash = hash(file, budget, request.cancellation)
                hashes.getOrPut(hash) { mutableListOf() }.add(file)
            }
            hashes.forEach { (hash, candidates) ->
                val partitions = mutableListOf<MutableList<Snapshot>>()
                candidates.forEach { candidate ->
                    val matching = partitions.firstOrNull { sameContent(it.first(), candidate, budget, request.cancellation) }
                    if (matching == null) partitions += mutableListOf(candidate) else matching += candidate
                }
                partitions.filter { it.size > 1 }.forEach { partition ->
                    groups += linkedMapOf(
                        "size" to partition.first().size,
                        "sha256" to hash,
                        "paths" to partition.map { it.path.toString() }
                    )
                }
            }
        }
        checkCancelled(request.cancellation)
        val output = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(mapOf(
            "files" to scan.files.size, "skippedLinks" to scan.skippedLinks, "bytesRead" to budget.read,
            "duplicateGroups" to groups
        ))
        val encoded = request.charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(output))
        require(encoded.remaining() <= MAX_OUTPUT_BYTES) { text("error.outputLimit") }
        val bytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
        val warnings = mutableListOf(text("warning.concurrent"))
        if (scan.skippedLinks > 0) warnings += text("warning.links", scan.skippedLinks.toString())
        val details = mapOf("files" to scan.files.size.toString(), "groups" to groups.size.toString(), "bytesRead" to budget.read.toString())
        return UtilityResult(bytes, SyntaxStyle.JSON, details, warnings, PreviewModel.KeyValueTable(details.toList()))
    }

    override fun supportsStreaming(): Boolean = false

    private fun paths(request: UtilityRequest): List<Path> {
        require(request.input.size <= MAX_INPUT_BYTES) { text("error.inputLimit") }
        val input = try {
            request.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(request.input)).toString()
        } catch (failure: CharacterCodingException) {
            throw IllegalArgumentException(text("error.encoding"), failure)
        }
        val lines = input.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        require(lines.isNotEmpty() && lines.size <= MAX_FILES) { text("error.paths") }
        return lines.map { line ->
            val path = try {
                Path.of(line)
            } catch (failure: InvalidPathException) {
                throw IllegalArgumentException(text("error.paths"), failure)
            }
            require(path.isAbsolute) { text("error.paths") }
            path.normalize()
        }.distinct()
    }

    private data class Snapshot(val path: Path, val size: Long, val modified: java.nio.file.attribute.FileTime, val key: Any?)
    private data class Scan(val files: List<Snapshot>, val skippedLinks: Int)

    private fun collect(paths: List<Path>, recursive: Boolean, cancellation: CancellationToken): Scan {
        val files = linkedMapOf<Path, Snapshot>()
        var skipped = 0
        var directories = 0
        var visitedEntries = 0
        var pathCharacters = 0
        val visitor = object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCancelled(cancellation)
                require(++directories <= MAX_FILES) { text("error.count") }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCancelled(cancellation)
                require(++visitedEntries <= maxVisitedEntries) { text("error.count") }
                if (attrs.isSymbolicLink) {
                    skipped++
                } else if (attrs.isDirectory && recursive) {
                    throw IllegalArgumentException(text("error.depth"))
                } else if (attrs.isRegularFile && file !in files) {
                    pathCharacters += file.toString().length
                    require(files.size < MAX_FILES && pathCharacters <= MAX_PATH_CHARS) { text("error.count") }
                    files[file] = Snapshot(file, attrs.size(), attrs.lastModifiedTime(), attrs.fileKey())
                } else if (!attrs.isDirectory && !attrs.isRegularFile) {
                    throw IllegalArgumentException(text("error.unsupported"))
                }
                return FileVisitResult.CONTINUE
            }
        }
        paths.forEach { path ->
            checkCancelled(cancellation)
            if (containsLink(path, cancellation)) skipped++
            else Files.walkFileTree(path, emptySet(), if (recursive) MAX_DEPTH else 1, visitor)
        }
        return Scan(files.values.sortedBy { it.path.toString() }, skipped)
    }

    private fun containsLink(path: Path, cancellation: CancellationToken): Boolean {
        var current = path.root
        for (part in path) {
            checkCancelled(cancellation)
            current = current.resolve(part)
            val attributes = Files.readAttributes(current, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (attributes.isSymbolicLink) return true
        }
        return false
    }

    private fun hash(file: Snapshot, budget: Budget, cancellation: CancellationToken): String {
        checkSnapshot(file)
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file.path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            var remaining = file.size
            while (remaining > 0) {
                checkCancelled(cancellation)
                val count = minOf(buffer.size.toLong(), remaining).toInt()
                budget.add(count.toLong())
                val read = input.readNBytes(buffer, 0, count)
                if (read != count) throw IOException(text("error.changed", file.path.toString()))
                digest.update(buffer, 0, read)
                remaining -= read
            }
        }
        checkSnapshot(file)
        return HexFormat.of().formatHex(digest.digest())
    }

    private fun sameContent(a: Snapshot, b: Snapshot, budget: Budget, cancellation: CancellationToken): Boolean {
        checkSnapshot(a)
        checkSnapshot(b)
        val equal = Files.newInputStream(a.path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { left ->
            Files.newInputStream(b.path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { right ->
                streamsEqual(left, right, a, b, budget, cancellation)
            }
        }
        checkSnapshot(a)
        checkSnapshot(b)
        return equal
    }

    private fun streamsEqual(
        left: InputStream, right: InputStream, a: Snapshot, b: Snapshot, budget: Budget, cancellation: CancellationToken
    ): Boolean {
        val first = ByteArray(BUFFER_SIZE)
        val second = ByteArray(BUFFER_SIZE)
        var remaining = a.size
        while (remaining > 0) {
            checkCancelled(cancellation)
            val count = minOf(first.size.toLong(), remaining).toInt()
            budget.add(count.toLong() * 2)
            if (left.readNBytes(first, 0, count) != count) throw IOException(text("error.changed", a.path.toString()))
            if (right.readNBytes(second, 0, count) != count) throw IOException(text("error.changed", b.path.toString()))
            if (!Arrays.equals(first, 0, count, second, 0, count)) return false
            remaining -= count
        }
        return true
    }

    private fun checkSnapshot(file: Snapshot) {
        val attrs = Files.readAttributes(file.path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (!attrs.isRegularFile || attrs.size() != file.size || attrs.lastModifiedTime() != file.modified || attrs.fileKey() != file.key) {
            throw IOException(text("error.changed", file.path.toString()))
        }
    }

    private class Budget(private val limit: Long) {
        var read = 0L
            private set
        fun add(bytes: Long) {
            require(bytes <= limit - read) { text("error.readLimit") }
            read += bytes
        }
    }

    companion object {
        const val ID = "duplicate-files"
        private const val RECURSIVE = "recursive"
        private const val MAX_FILES = 10_000
        private const val MAX_DEPTH = 64
        private const val MAX_INPUT_BYTES = 64 * 1024
        private const val MAX_PATH_CHARS = 2 * 1024 * 1024
        private const val MAX_OUTPUT_BYTES = 4 * 1024 * 1024
        private const val MAX_READ_BYTES = 1024L * 1024 * 1024
        private const val BUFFER_SIZE = 64 * 1024
        private val mapper = JsonMapper()
        private fun text(key: String, vararg args: String) = Messages.text("utility.$ID.$key", *args)
        private fun checkCancelled(cancellation: CancellationToken) {
            if (cancellation.cancelled) throw CancellationException(ID)
        }
    }
}
