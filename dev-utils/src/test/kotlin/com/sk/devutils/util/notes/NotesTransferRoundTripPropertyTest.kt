package com.sk.devutils.util.notes

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.Note
import com.sk.cryptoutils.persist.store.NoteMode
import com.sk.cryptoutils.persist.store.NotesRepository
import com.sk.cryptoutils.persist.store.StorageDirectory
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.string
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.printableAscii
import io.kotest.property.checkAll
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.io.TempDir

class NotesTransferRoundTripPropertyTest {

    @TempDir
    lateinit var root: Path

    private class Fields(
        val title: String,
        val body: String?,
        val mode: NoteMode,
        val tags: Set<String>,
        val folder: String?,
        val color: String?,
        val pinned: Boolean
    )

    private fun repository(directory: Path): NotesRepository {
        val result = DatabaseBootstrap().open(StorageDirectory.locationIn(directory))
        val protection = DbSecretProtectionService(
            result.connection,
            sleeper = BackOffSleeper { },
            tables = listOf(SecretTable.CONFIGURATION, SecretTable.NOTE)
        )
        return NotesRepository(result.connection, protection)
    }

    private val word = Arb.string(1..8, Codepoint.alphanumeric())

    private val bodies = Arb.choice(
        Arb.string(0..60, Codepoint.printableAscii()),
        Arb.string(0..40, Arb.choice(Arb.int(0x20..0x7E), Arb.int(0xA0..0x2FFF), Arb.int(0x1F300..0x1F64F)).map(::Codepoint)),
        Arb.list(Arb.string(0..15, Codepoint.printableAscii()), 0..4).map { it.joinToString("\n") }
    )

    private val titles = Arb.list(word, 1..3).map { it.joinToString(" ") }
    private val tagSets = Arb.list(word, 0..4).map { it.toSet() }
    private val folders = word.orNull(0.3)
    private val colors = Arb.int(0..0xFFFFFF).map { "#%06X".format(it) }.orNull(0.3)
    private val modes = Arb.element(NoteMode.entries)
    private val flags = Arb.boolean()

    private val notes: Arb<Fields> = arbitrary {
        Fields(
            titles.bind(),
            bodies.bind(),
            modes.bind(),
            tagSets.bind(),
            folders.bind(),
            colors.bind(),
            flags.bind()
        )
    }

    private fun signature(note: Note): List<Any?> =
        listOf(note.title, note.body, note.mode, note.tags, note.folder, note.color, note.pinned)

    @OptIn(ExperimentalKotest::class)
    @Test
    @DisplayName("Property 11: notes export/import round trip")
    fun exportedNotesImportBackEquivalent(): Unit {
        val source = repository(Files.createDirectory(root.resolve("source")))
        val target = repository(Files.createDirectory(root.resolve("target")))
        source.use { from ->
            target.use { to ->
                runBlocking {
                    checkAll(PropTestConfig(iterations = 100), Arb.list(notes, 1..3)) { batch ->
                        val ids = batch.map { f ->
                            from.store().save(
                                Note(
                                    id = UUID.randomUUID(),
                                    title = f.title,
                                    mode = f.mode,
                                    body = f.body,
                                    protected = false,
                                    bodyWithheld = false,
                                    tags = f.tags,
                                    color = f.color,
                                    folder = f.folder,
                                    pinned = f.pinned,
                                    deletedAt = null,
                                    createdAt = Instant.now(),
                                    modifiedAt = Instant.now()
                                )
                            ).id
                        }.toSet()
                        val expected = ids.map { signature(from.store().get(it)!!) }
                        val before = to.store().list().map { it.id }.toSet()

                        val exported = NotesTransfer.exportJson(from.store(), ids)
                        NotesTransfer.importAsNew(to.store(), exported.text)

                        val imported = to.store().list().filter { it.id !in before }.map { signature(to.store().get(it.id)!!) }
                        assertEquals(expected.map(Any::toString).sorted(), imported.map(Any::toString).sorted())
                    }
                }
            }
        }
    }
}
