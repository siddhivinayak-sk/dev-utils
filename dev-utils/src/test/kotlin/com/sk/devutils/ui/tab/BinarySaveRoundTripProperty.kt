package com.sk.devutils.ui.tab

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.nio.file.Files
import java.nio.file.Path
import java.util.Random
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

@DisplayName("Feature: dev-utils-polish, Property 1: Binary save round-trip (Validates: Requirements 6.5, 6.9)")
class BinarySaveRoundTripProperty {

    @TempDir
    lateinit var directory: Path

    @Test
    @OptIn(ExperimentalKotest::class)
    fun savingBytesAndReadingTheFileBackReturnsTheSameBytes(): Unit = runBlocking {
        var index = 0
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), payloads) { bytes ->
            val path = directory.resolve("output-${index++}.bin")
            Files.write(path, ByteArray(bytes.size + STALE_TAIL) { 0x5A })
            val saved = TabFileIo.saveBytes("binary-round-trip", path, bytes)
            assertEquals(FileSaveResult.Saved(path, bytes.size), saved)
            assertContentEquals(bytes, Files.readAllBytes(path))
            Files.delete(path)
        }
    }

    @Test
    fun emptyAndEveryByteValueRoundTrip() {
        for (bytes in listOf(ByteArray(0), ByteArray(256) { it.toByte() })) {
            val path = directory.resolve("fixed-${bytes.size}.bin")
            assertEquals(FileSaveResult.Saved(path, bytes.size), TabFileIo.saveBytes("binary-round-trip", path, bytes))
            assertContentEquals(bytes, Files.readAllBytes(path))
        }
    }

    private companion object {
        const val SEED = 0x62696EL
        const val ITERATIONS = 200
        const val STALE_TAIL = 17
        const val MAX_SIZE = 384 * 1024
        val sizes: Arb<Int> = Arb.choice(Arb.int(0..16), Arb.int(0..4096), Arb.int(0..MAX_SIZE))
        val payloads: Arb<ByteArray> = Arb.bind(sizes, Arb.long()) { size, seed ->
            ByteArray(size).also { Random(seed).nextBytes(it) }
        }
    }
}
