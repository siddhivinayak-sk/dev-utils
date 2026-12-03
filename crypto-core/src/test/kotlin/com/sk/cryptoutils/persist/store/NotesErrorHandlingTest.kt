package com.sk.cryptoutils.persist.store

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class NotesErrorHandlingTest {

    @TempDir
    lateinit var root: Path

    @Test
    fun lockConflictYieldsUnavailableStateWithReason() {
        val location = StorageDirectory.locationIn(root)
        val outcome = OpenOutcome.LockConflict(location.databaseFile, "Another instance is running")
        val availability = NotesAvailability.from(outcome) { error("must not open") }
        val unavailable = availability as NotesAvailability.ReadOnlyUnavailable
        assertEquals("Another instance is running", unavailable.reason)
    }

    @Test
    fun corruptDatabaseRequiresConfirmationBeforeMoveAside() {
        val location = StorageDirectory.locationIn(root)
        Files.write(location.databaseFile, ByteArray(512) { 7 })
        val outcome = ConfigurationStoreFactory().open(location)
        val availability = NotesAvailability.from(outcome) { error("must not open") }
        val corrupt = availability as NotesAvailability.CorruptDatabase
        assertThrows(IllegalArgumentException::class.java) { corrupt.moveAsideAndCreateNew(false) }
        assertTrue(Files.exists(location.databaseFile))
        val reopened = corrupt.moveAsideAndCreateNew(true)
        assertTrue(reopened is OpenOutcome.Opened)
        (reopened as OpenOutcome.Opened).store.close()
    }
}
