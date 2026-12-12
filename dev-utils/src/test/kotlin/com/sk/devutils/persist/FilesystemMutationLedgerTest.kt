package com.sk.devutils.persist

import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FilesystemMutationLedgerTest {
    private val clock = Clock.fixed(Instant.parse("2025-01-01T00:00:00Z"), ZoneOffset.UTC)

    @Test
    fun `restart marks unfinished writes uncertain and keeps their intents recoverable`() {
        val location = StoreTestDatabase.newLocation()
        val operationId = UUID.randomUUID()
        val root = Path.of("rehash-output")
        val target = root.resolve("abc123.0")

        StoreTestDatabase.open(location).use { connection ->
            val ledger = FilesystemMutationLedger(connection, clock)
            ledger.begin(operationId, "certificate-rehash", root)
            assertEquals(1, ledger.recordIntent(operationId, target, "COPY"))
        }

        StoreTestDatabase.open(location).use { connection ->
            val ledger = FilesystemMutationLedger(connection, clock)
            val recovered = ledger.recoverable().single()
            assertEquals(operationId, recovered.operationId)
            assertEquals(FilesystemMutationState.UNCERTAIN, recovered.state)
            assertEquals(FilesystemTargetState.INTENDED, recovered.targets.single().state)
            assertEquals(target.toAbsolutePath().normalize().toString(), recovered.targets.single().path)
            assertEquals(recovered, assertNotNull(ledger.find(operationId)))
        }
    }

    @Test
    fun `completed writes can finish successfully and operation identifiers cannot be reused`() {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val ledger = FilesystemMutationLedger(connection, clock)
            val operationId = UUID.randomUUID()
            val root = Path.of("rehash-output")
            ledger.begin(operationId, "certificate-rehash", root)
            val sequence = ledger.recordIntent(operationId, root.resolve("abc123.0"), "SYMLINK")
            ledger.completeTarget(operationId, sequence)
            val finished = ledger.finish(operationId, FilesystemMutationState.SUCCEEDED, "created one link")

            assertEquals(FilesystemMutationState.SUCCEEDED, finished.state)
            assertEquals(FilesystemTargetState.COMPLETED, finished.targets.single().state)
            assertNull(ledger.find(UUID.randomUUID()))
            assertFailsWith<IllegalStateException> { ledger.begin(operationId, "certificate-rehash", root) }
            assertFailsWith<IllegalStateException> { ledger.recordIntent(operationId, root.resolve("other"), "COPY") }
            assertNotNull(ledger.find(operationId))
        }
    }

    @Test
    fun `pending targets prevent starting another write and invalid mutation types are rejected`() {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val ledger = FilesystemMutationLedger(connection, clock)
            val operationId = UUID.randomUUID()
            val root = Path.of("rehash-output")
            ledger.begin(operationId, "certificate-rehash", root)
            ledger.recordIntent(operationId, root.resolve("first"), "COPY")
            assertFailsWith<IllegalStateException> { ledger.recordIntent(operationId, root.resolve("second"), "COPY") }
            assertFailsWith<IllegalArgumentException> { ledger.recordIntent(operationId, root.resolve("third"), "DELETE") }
            assertEquals(FilesystemMutationState.UNCERTAIN, ledger.finish(operationId, FilesystemMutationState.FAILED).state)
        }
    }
}
