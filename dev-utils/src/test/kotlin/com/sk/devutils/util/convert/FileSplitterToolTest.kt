package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.UtilityRequest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FileSplitterToolTest {
    private val tool = FileSplitterTool()

    private fun request(
        input: ByteArray,
        action: String = FileSplitterTool.SPLIT,
        size: Int = 3,
        token: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(input, null, mapOf("action" to action, "partSize" to size.toString()),
        Charsets.UTF_8, token, ProgressSink.IGNORED)

    private fun split(input: ByteArray, size: Int = 3) = tool.run(request(input, size = size)).output
    private fun join(input: ByteArray) = tool.run(request(input, action = FileSplitterTool.JOIN))

    private fun entries(zip: ByteArray): List<Pair<String, ByteArray>> {
        val result = mutableListOf<Pair<String, ByteArray>>()
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                result += entry.name to input.readAllBytes()
            }
        }
        return result
    }

    private fun archive(entries: List<Pair<String, ByteArray>>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    @Test
    fun `splits into ordered exact chunks and reassembles binary input`() {
        val original = byteArrayOf(0, -1, 2, 3, 4, 5, 6)
        val result = tool.run(request(original))
        assertEquals(OutputKind.BINARY, result.outputKind)
        assertEquals("zip", result.fileExtension)
        assertEquals("3", result.details["parts"])
        val contents = entries(result.output)
        assertEquals(listOf("manifest.txt", "part-000001.bin", "part-000002.bin", "part-000003.bin"),
            contents.map { it.first })
        assertEquals(listOf(3, 3, 1), contents.drop(1).map { it.second.size })
        val restored = join(result.output)
        assertContentEquals(original, restored.output)
        assertEquals("bin", restored.fileExtension)
        assertTrue(restored.warnings.any { it.contains("authenticate") })
    }

    @Test
    fun `empty and exact size inputs round trip`() {
        for (input in listOf(byteArrayOf(), byteArrayOf(1, 2, 3), byteArrayOf(1, 2, 3, 4, 5, 6))) {
            assertContentEquals(input, join(split(input)).output)
        }
    }

    @Test
    fun `rejects invalid sizes and too many chunks`() {
        assertTrue(tool.validate(request(ByteArray(1001), size = 1)).isNotEmpty())
        assertTrue(tool.validate(request(ByteArray(1000), size = 1)).isEmpty())
        assertTrue(tool.validate(request(byteArrayOf(1), size = 0)).isNotEmpty())
        assertTrue(tool.validate(request(byteArrayOf(1), action = "UNKNOWN")).isNotEmpty())
    }

    @Test
    fun `rejects missing extra reordered oversized and modified parts`() {
        val parts = entries(split(byteArrayOf(1, 2, 3, 4, 5)))
        val damaged = listOf(
            parts.dropLast(1),
            parts + ("extra" to byteArrayOf(1)),
            listOf(parts[0], parts[2], parts[1]),
            listOf(parts[0], parts[1].first to ByteArray(10000), parts[2]),
            listOf(parts[0], parts[1].first to byteArrayOf(9, 2, 3), parts[2])
        )
        for (files in damaged) assertFailsWith<IllegalArgumentException> { join(archive(files)) }
        assertFailsWith<IllegalArgumentException> { join("not a zip".toByteArray()) }
        assertFailsWith<IllegalArgumentException> { join(archive(listOf("manifest.txt" to "version=2\n".toByteArray()))) }
    }

    @Test
    fun `respects cancellation`() {
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(byteArrayOf(1), token = cancelled)) }
    }
}
