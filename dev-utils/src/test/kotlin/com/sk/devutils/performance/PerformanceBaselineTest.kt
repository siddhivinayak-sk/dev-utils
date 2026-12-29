package com.sk.devutils.performance

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.store.NotesStore
import com.sk.cryptoutils.persist.store.SchemaMigrator
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.persist.FavoritesStore
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.PersistedTab
import com.sk.devutils.persist.RestoreOutcome
import com.sk.devutils.persist.SessionPolicy
import com.sk.devutils.persist.SessionService
import com.sk.devutils.persist.TabContent
import com.sk.devutils.ui.catalog.UtilityCatalogPanel
import com.sk.devutils.util.compare.DiffEngine
import com.sk.devutils.util.compare.DiffOptions
import com.sk.devutils.util.examples.ExampleImages
import com.sk.devutils.util.examples.ExamplePdfs
import com.sk.devutils.util.inspect.DuplicateFileTool
import com.sk.devutils.util.pdf.PdfExtractorTool
import com.sk.devutils.util.spi.UtilityRequest
import java.io.ByteArrayOutputStream
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.util.Locale
import java.util.UUID
import javax.swing.SwingUtilities
import kotlin.math.ceil
import kotlin.test.Test
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.junit.jupiter.api.io.TempDir

@EnabledIfSystemProperty(named = "devutils.performanceBaseline", matches = "true")
class PerformanceBaselineTest {

    @TempDir
    lateinit var directory: Path

    @Test
    fun `measure representative workloads`() {
        println(
            "java=${System.getProperty("java.version")} os=${System.getProperty("os.name")} " +
                "arch=${System.getProperty("os.arch")} processors=${Runtime.getRuntime().availableProcessors()}"
        )
        DriverManager.getConnection("jdbc:duckdb:").use { connection ->
            val service = SessionService(connection)
            measureCatalog(service)
            measureSessions("memory", service)
            measureNotes(connection)
        }
        DriverManager.getConnection("jdbc:duckdb:${directory.resolve("session.duckdb")}").use { connection ->
            measureSessions("disk", SessionService(connection))
        }
        measureDiff()
        measurePdf()
        measureExamples()
    }

    private fun measureExamples() {
        measure("copy five PDF examples", 10, 40) {
            repeat(5) { check(ExamplePdfs.sample().bytes.isNotEmpty()) }
        }
        measure("copy four PNG examples", 10, 40) {
            repeat(4) { check(ExampleImages.png().bytes.isNotEmpty()) }
        }
    }

    @Test
    fun `measure duplicate file workloads`() {
        val folder = Files.createDirectory(directory.resolve("duplicates"))
        val content = ByteArray(1024) { (it % 127).toByte() }
        repeat(200) { Files.write(folder.resolve("file-$it"), content) }
        val tool = DuplicateFileTool()
        val request = UtilityRequest(
            folder.toString().toByteArray(Charsets.UTF_8), null, emptyMap(), Charsets.UTF_8,
            CancellationToken.NEVER, ProgressSink.IGNORED
        )
        measure("duplicate scan 200 identical 1 KiB files", 3, 10) {
            val result = tool.run(request)
            check(result.details["files"] == "200" && result.details["groups"] == "1")
        }
        val memory = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        if (memory != null && memory.isThreadAllocatedMemorySupported && memory.isThreadAllocatedMemoryEnabled) {
            val thread = Thread.currentThread().threadId()
            val before = memory.getThreadAllocatedBytes(thread)
            tool.run(request)
            val allocated = memory.getThreadAllocatedBytes(thread) - before
            println("duplicate scan current-thread allocation: $allocated bytes")
        }
    }

    private fun measurePdf() {
        val input = PDDocument().use { document ->
            val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
            repeat(50) { index ->
                val page = PDPage()
                document.addPage(page)
                PDPageContentStream(document, page).use { content ->
                    content.beginText()
                    content.setFont(font, 12f)
                    content.newLineAtOffset(50f, 700f)
                    content.showText("Synthetic page $index")
                    content.endText()
                }
            }
            ByteArrayOutputStream().also(document::save).toByteArray()
        }
        val tool = PdfExtractorTool()
        val info = UtilityRequest(input, null, emptyMap(), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
        val text = info.copy(options = mapOf(PdfExtractorTool.ACTION to PdfExtractorTool.ACTION_TEXT))
        measure("pdf info 50 pages with extra validation", 5, 20) {
            check(tool.validate(info).isEmpty())
            check(tool.run(info).details["pages"] == "50")
        }
        measure("pdf info 50 pages", 5, 20) { check(tool.run(info).details["pages"] == "50") }
        measure("pdf text 50 pages with extra validation", 3, 10) {
            check(tool.validate(text).isEmpty())
            check(tool.run(text).output.isNotEmpty())
        }
        measure("pdf text 50 pages", 3, 10) { check(tool.run(text).output.isNotEmpty()) }
    }

    private fun measureDiff() {
        val text = (0 until 10_000).joinToString("\n") { "Line $it with mixed Case and whitespace" }
        val copy = String(text.toCharArray())
        val offset = text.lastIndexOf("mixed")
        val changed = text.replaceRange(offset, offset + "mixed".length, "changed")
        val normalized = DiffOptions(ignoreWhitespace = true, ignoreCase = true)
        measure("diff identical 10000 lines", 5, 20) { check(DiffEngine.compare(text, copy).identical) }
        measure("diff changed 10000 lines", 5, 20) { check(!DiffEngine.compare(text, changed).identical) }
        measure("diff identical 10000 lines with normalization", 5, 20) {
            check(DiffEngine.compare(text, copy, normalized).identical)
        }
    }

    private fun measureNotes(connection: Connection) {
        SchemaMigrator().applySchema(connection, "performance-baseline")
        connection.createStatement().use { statement ->
            statement.execute(
                "INSERT INTO note SELECT uuid(), 'Note ' || i, 'PLAIN', false, 'body', NULL, NULL, false, NULL, " +
                    "current_timestamp, current_timestamp FROM range(5000) AS items(i)"
            )
            statement.execute(
                "INSERT INTO note_tag SELECT id, 'tag-' || i FROM note CROSS JOIN range(4) AS items(i)"
            )
        }
        val id = connection.createStatement().use { statement ->
            statement.executeQuery("SELECT CAST(id AS VARCHAR) FROM note WHERE title = 'Note 0'").use { rows ->
                check(rows.next())
                UUID.fromString(rows.getString(1))
            }
        }
        val store = NotesStore(connection, DbSecretProtectionService(connection))
        check(store.get(id)?.tags == setOf("tag-0", "tag-1", "tag-2", "tag-3"))
        measure("notes get one of 5000 with 20000 tags", 3, 20) { check(store.get(id) != null) }
        measure("notes search one of 5000 with 20000 tags", 3, 20) {
            check(store.search("Note 0").size == 1)
        }
        measure("notes search all 5000 with 20000 tags", 3, 10) {
            check(store.search("Note").size == 5000)
        }
        measure("notes list 5000 with 20000 tags", 3, 10) {
            check(store.list().size == 5000)
        }
    }

    private fun measureCatalog(service: SessionService) {
        val operations = OperationRegistry.createDefault()
        ExecutionEngine(operations).use { engine ->
            val registry = UtilityCatalogAssembly(operations, engine).assemble()
            lateinit var panel: UtilityCatalogPanel
            SwingUtilities.invokeAndWait {
                panel = UtilityCatalogPanel(registry, FavoritesStore(service)) {}
            }
            println("catalog utilities=${registry.size}")
            measure("catalog grouped multi-token ranking", 12, 40) {
                check(registry.filterGrouped("json format").values.any { it.isNotEmpty() })
            }
            measure("catalog paired filtering on EDT", 12, 40) {
                SwingUtilities.invokeAndWait {
                    panel.filterText = "json"
                    panel.filterText = "jsons"
                }
            }
        }
    }

    private fun measureSessions(storage: String, service: SessionService) {
        val policy = SessionPolicy()
        listOf(1, 50, 200).forEach { size ->
            val tabs = (0 until size).map { index ->
                PersistedTab(
                    utilityId = "base64",
                    title = "Tab $index",
                    options = mapOf("mode" to if (index % 2 == 0) "encode" else "decode"),
                    inputContent = TabContent.Stored("sample $index" + "a".repeat(1024)),
                    charset = "UTF-8",
                    lineEnding = LineEnding.LF,
                    secondaryText = if (index % 2 == 0) null else "secondary",
                    autoRun = if (index % 3 == 0) null else index % 2 == 0
                )
            }
            val state = policy.emptySession().copy(tabs = tabs, activeTabIndex = 0)
            check(service.save(state))
            measure("session $storage load $size tabs", 3, 10) {
                check(service.load().outcome == RestoreOutcome.RESTORED)
            }
            measure("session $storage save $size tabs", 3, 10) { check(service.save(state)) }
            measure("session $storage update $size tabs", 3, 10) { check(service.update { it }) }
        }
    }

    private fun measure(name: String, warmup: Int, samples: Int, action: () -> Unit) {
        repeat(warmup) { action() }
        val durations = LongArray(samples) {
            val start = System.nanoTime()
            action()
            System.nanoTime() - start
        }.sorted()
        val median = durations[(samples - 1) / 2] / 1_000_000.0
        val p95 = durations[ceil(samples * 0.95).toInt() - 1] / 1_000_000.0
        println(String.format(Locale.ROOT, "%s: n=%d p50=%.3f ms p95=%.3f ms", name, samples, median, p95))
    }
}
