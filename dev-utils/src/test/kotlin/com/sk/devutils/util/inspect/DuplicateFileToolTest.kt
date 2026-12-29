package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Assumptions.assumeTrue
import tools.jackson.databind.json.JsonMapper

class DuplicateFileToolTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun detectsIdenticalBytesIncludingEmptyFilesAndRecursesOnlyWhenRequested() {
        val first = Files.writeString(root.resolve("a.txt"), "same")
        Files.writeString(root.resolve("b.txt"), "same")
        Files.writeString(root.resolve("c.txt"), "diff")
        Files.write(root.resolve("empty1"), byteArrayOf())
        Files.write(root.resolve("empty2"), byteArrayOf())
        val subdirectory = Files.createDirectory(root.resolve("nested"))
        Files.writeString(subdirectory.resolve("copy"), "same")
        val tool = DuplicateFileTool()
        val input = "$root\n$first"
        val shallow = mapper.readTree(tool.run(request(input)).output)
        assertEquals(5, shallow.get("files").asInt())
        assertEquals(2, shallow.get("duplicateGroups").size())
        assertEquals(20, shallow.get("bytesRead").asInt())
        val deep = mapper.readTree(tool.run(request(input, mapOf("recursive" to "true"))).output)
        assertEquals(6, deep.get("files").asInt())
        val group = deep.get("duplicateGroups").first { it.get("size").asInt() == 4 }
        assertEquals(3, group.get("paths").size())
    }

    @Test
    fun refusesInvalidPathsMissingFilesReadLimitsAndCancellation() {
        val a = Files.writeString(root.resolve("a"), "same")
        val b = Files.writeString(root.resolve("b"), "same")
        val tool = DuplicateFileTool()
        assertTrue(tool.validate(request("relative")).isNotEmpty())
        assertFailsWith<NoSuchFileException> { tool.run(request(root.resolve("missing").toString())) }
        assertFailsWith<IllegalArgumentException> { DuplicateFileTool(7).run(request("$a\n$b")) }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(root.toString(), cancellation = cancelled)) }
    }

    @Test
    fun skipsSymbolicLinksInFoldersAndExplicitPaths() {
        val target = Files.writeString(root.resolve("target"), "same")
        val link = root.resolve("link")
        try {
            Files.createSymbolicLink(link, target)
        } catch (failure: IOException) {
            assumeTrue(false, "Symbolic links are unavailable: ${failure.message}")
        } catch (failure: UnsupportedOperationException) {
            assumeTrue(false, "Symbolic links are unsupported: ${failure.message}")
        } catch (failure: SecurityException) {
            assumeTrue(false, "Symbolic links are disallowed: ${failure.message}")
        }
        val tool = DuplicateFileTool()
        val folder = mapper.readTree(tool.run(request(root.toString())).output)
        assertEquals(1, folder.get("files").asInt())
        assertEquals(1, folder.get("skippedLinks").asInt())
        val explicit = mapper.readTree(tool.run(request(link.toString())).output)
        assertEquals(0, explicit.get("files").asInt())
        assertEquals(1, explicit.get("skippedLinks").asInt())
    }

    @Test
    fun scansPathsThroughSymbolicLinkParents() {
        val directory = Files.createDirectory(root.resolve("directory"))
        Files.writeString(directory.resolve("first"), "same")
        Files.writeString(directory.resolve("second"), "same")
        val link = root.resolve("parent-link")
        try {
            Files.createSymbolicLink(link, root)
        } catch (failure: IOException) {
            assumeTrue(false, "Symbolic links are unavailable: ${failure.message}")
        } catch (failure: UnsupportedOperationException) {
            assumeTrue(false, "Symbolic links are unsupported: ${failure.message}")
        } catch (failure: SecurityException) {
            assumeTrue(false, "Symbolic links are disallowed: ${failure.message}")
        }
        val tool = DuplicateFileTool()
        val folder = mapper.readTree(tool.run(request(link.resolve("directory").toString())).output)
        assertEquals(2, folder.get("files").asInt())
        assertEquals(1, folder.get("duplicateGroups").size())
        assertEquals(0, folder.get("skippedLinks").asInt())
        val explicit = mapper.readTree(tool.run(request(link.resolve("directory").resolve("first").toString())).output)
        assertEquals(1, explicit.get("files").asInt())
        assertEquals(0, explicit.get("skippedLinks").asInt())
    }

    @Test
    fun scansExplicitFilesWithoutChangingTheirContents() {
        val first = Files.writeString(root.resolve("first"), "original")
        val second = Files.writeString(root.resolve("second"), "original")
        val result = DuplicateFileTool().run(request("$first\n$second\n$first"))
        val report = mapper.readTree(result.output)
        assertEquals(2, report.get("files").asInt())
        assertEquals(1, report.get("duplicateGroups").size())
        assertTrue(result.warnings.any { it.contains("No files were modified") })
        assertEquals("original", Files.readString(first))
        assertEquals("original", Files.readString(second))
    }

    @Test
    fun detectsDuplicatesAcrossBufferBoundaries() {
        val sizes = listOf(1, 65_535, 65_536, 65_537)
        sizes.forEach { size ->
            val bytes = ByteArray(size) { (it % 127).toByte() }
            Files.write(root.resolve("$size-a"), bytes)
            Files.write(root.resolve("$size-b"), bytes)
            bytes[bytes.lastIndex] = (bytes.last() + 1).toByte()
            Files.write(root.resolve("$size-c"), bytes)
        }
        val report = mapper.readTree(DuplicateFileTool().run(request(root.toString())).output)
        assertEquals(12, report.get("files").asInt())
        assertEquals(sizes, report.get("duplicateGroups").toList().map { it.get("size").asInt() }.sorted())
        assertEquals(sizes.sum() * 5, report.get("bytesRead").asInt())
        assertTrue(report.get("duplicateGroups").all { it.get("paths").size() == 2 })
    }

    @Test
    fun boundsNonTraversedDirectoriesEvenWhenNoFilesAreFound() {
        Files.createDirectory(root.resolve("one"))
        Files.createDirectory(root.resolve("two"))
        val tool = DuplicateFileTool(maxVisitedEntries = 1)
        assertFailsWith<IllegalArgumentException> { tool.run(request(root.toString())) }
    }

    private fun request(
        input: String, options: Map<String, String> = emptyMap(), cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(input.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    companion object {
        private val mapper = JsonMapper()
    }
}
