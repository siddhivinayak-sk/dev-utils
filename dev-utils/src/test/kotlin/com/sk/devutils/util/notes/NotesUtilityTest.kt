package com.sk.devutils.util.notes

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.NoteMode
import com.sk.cryptoutils.persist.store.NotesRepository
import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class NotesUtilityTest {

    @TempDir
    lateinit var root: Path

    private fun repository(): NotesRepository {
        val result = DatabaseBootstrap().open(StorageDirectory.locationIn(root))
        val protection = DbSecretProtectionService(
            result.connection,
            sleeper = BackOffSleeper { },
            tables = listOf(SecretTable.CONFIGURATION, SecretTable.NOTE)
        )
        return NotesRepository(result.connection, protection)
    }

    private fun request(input: String, vararg options: Pair<String, String>) =
        UtilityRequest(input.toByteArray(), null, options.toMap(), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    @Test
    fun descriptorIsInDataCategoryAndUnavailableWithoutStore() {
        val utility = NotesUtility { null }
        assertEquals(UtilityCategory.DATA, utility.descriptor.category)
        assertIs<UtilityReadiness.Unavailable>(utility.readiness())
    }

    @Test
    fun eachRunPerformsOneOperation() {
        repository().use { repo ->
            val utility = NotesUtility { repo.store() }
            val created = utility.run(
                request(
                    "token abc", "operation" to "CREATE", "title" to "Secrets", "mode" to "MARKDOWN", "tags" to "a, b", "folder" to "ops"
                )
            )
            val id = created.details.getValue("id")
            assertEquals(1, repo.store().count())
            assertEquals(NoteMode.MARKDOWN, repo.store().get(java.util.UUID.fromString(id))!!.mode)

            utility.run(request("rotated", "operation" to "UPDATE", "id" to id))
            assertEquals("rotated", repo.store().get(java.util.UUID.fromString(id))!!.body)

            val found = utility.run(request("rotat", "operation" to "SEARCH"))
            assertEquals("1", found.details["count"])

            val exported = utility.run(request("", "operation" to "EXPORT", "format" to "JSON"))
            assertTrue(String(exported.output).contains("Secrets"))

            utility.run(request("", "operation" to "DELETE", "id" to id))
            assertEquals(0, repo.store().count())

            val imported = utility.run(request(String(exported.output), "operation" to "IMPORT"))
            assertEquals("1", imported.details["count"])
            assertEquals(1, repo.store().count())
        }
    }

    @Test
    fun invalidArgumentsAreRejected() {
        repository().use { repo ->
            val utility = NotesUtility { repo.store() }
            assertEquals("id", utility.validate(request("x", "operation" to "UPDATE")).single().optionKey)
            assertEquals("id", utility.validate(request("x", "operation" to "DELETE", "id" to "nope")).single().optionKey)
            assertFailsWith<IllegalArgumentException> { utility.run(request("x", "operation" to "DELETE")) }
        }
    }
}
