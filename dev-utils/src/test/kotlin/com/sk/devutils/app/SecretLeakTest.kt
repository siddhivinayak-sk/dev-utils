package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.PipelineStep
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.shell.StatusBar
import com.sk.devutils.ui.shell.TabBar
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.ui.tab.OperationHistoryPanel
import com.sk.devutils.ui.tab.UtilityTabSettings
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.crypto.CryptoOptionKeys
import com.sk.devutils.util.crypto.KeyGeneratorTool
import com.sk.devutils.util.inspect.HashGeneratorTool
import com.sk.devutils.util.inspect.JwtTool
import com.sk.devutils.util.spi.SecretOptions
import java.awt.Component
import java.awt.Container
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Blob
import java.sql.Connection
import java.util.Base64
import java.util.HexFormat
import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.swing.AbstractButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JTabbedPane
import javax.swing.SwingUtilities
import javax.swing.text.JTextComponent
import kotlin.io.path.createTempDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.readBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeAll

class SecretLeakTest {

    private enum class Expect { SUCCESS, FAILURE, INVALID }

    private data class Scenario(
        val utilityId: String,
        val title: String,
        val input: String,
        val options: Map<String, String>,
        val expect: Expect
    )

    private class Found(val source: String, val text: String)

    private val scenarios = listOf(
        Scenario(
            "crypto.symmetric",
            "Decrypt payload",
            Base64.getEncoder().encodeToString(ByteArray(TAMPERED_BYTES)),
            mapOf(
                CryptoOptionKeys.ALGORITHM to "AES/GCM",
                CryptoOptionKeys.KEY to MARKER,
                CryptoOptionKeys.KEY_ENCODING to "RAW",
                CryptoOptionKeys.DIRECTION to "REVERSE",
                CryptoOptionKeys.INPUT_ENCODING to "BASE64"
            ),
            Expect.FAILURE
        ),
        Scenario(
            "crypto.signature",
            "Sign with text key",
            "message",
            mapOf(
                CryptoOptionKeys.ALGORITHM to "SHA256withRSA",
                CryptoOptionKeys.KEY to MARKER,
                CryptoOptionKeys.KEY_PASSWORD to MARKER
            ),
            Expect.FAILURE
        ),
        Scenario(
            "crypto.signature",
            "Sign with PEM key",
            "message",
            mapOf(
                CryptoOptionKeys.ALGORITHM to "SHA256withRSA",
                CryptoOptionKeys.KEY to "-----BEGIN PRIVATE KEY-----\n${base64(MARKER)}\n-----END PRIVATE KEY-----\n",
                CryptoOptionKeys.KEY_PASSWORD to MARKER
            ),
            Expect.FAILURE
        ),
        Scenario(
            JwtTool.ID,
            "Build token",
            "{\"sub\":\"leak-test\"}",
            mapOf(
                JwtTool.OPTION_MODE to JwtTool.MODE_BUILD,
                JwtTool.OPTION_ALGORITHM to "RS256",
                JwtTool.OPTION_KEY to MARKER,
                JwtTool.OPTION_KEY_PASSWORD to MARKER
            ),
            Expect.FAILURE
        ),
        Scenario(
            JwtTool.ID,
            "Verify token",
            hs256Token(OTHER_SECRET),
            mapOf(JwtTool.OPTION_MODE to JwtTool.MODE_VERIFY, JwtTool.OPTION_KEY to MARKER),
            Expect.INVALID
        ),
        Scenario(
            HashGeneratorTool.ID,
            "Keyed digest",
            "message",
            mapOf(HashGeneratorTool.HMAC to "true", HashGeneratorTool.KEY to MARKER),
            Expect.SUCCESS
        ),
        Scenario("crypto.password-hash", "Hash password", MARKER, emptyMap(), Expect.SUCCESS),
        Scenario(
            "crypto.password-hash",
            "Verify password",
            MARKER,
            mapOf(CryptoOptionKeys.DIRECTION to "REVERSE", CryptoOptionKeys.EXPECTED_VALUE to "not-an-encoded-hash"),
            Expect.FAILURE
        ),
        Scenario(
            KeyGeneratorTool.ID,
            "Protected key pair",
            "",
            mapOf(
                KeyGeneratorTool.OPTION_KEY_TYPE to "EC_P256",
                KeyGeneratorTool.OPTION_FORMAT to "PEM",
                KeyGeneratorTool.OPTION_PRIVATE_KEY_PASSWORD to MARKER
            ),
            Expect.SUCCESS
        )
    )

    @Test
    fun `secret values stay out of logs notices tooltips and the session database`() {
        val location = newLocation()
        val capture = LogCapture()
        capture.start()
        try {
            AppLogger.shutdown()
            val first = DevUtilsBootstrap(location)
            first.prepareStorage()
            first.assemble().use { context -> runAndPersist(context) }
            AppLogger.shutdown()
            val second = DevUtilsBootstrap(location)
            second.prepareStorage()
            second.assemble().use { context -> checkRestore(context) }
        } finally {
            AppLogger.shutdown()
            capture.stop()
        }
        assertTrue(capture.records.any { it.contains("utility=crypto.symmetric") }, capture.records.toString())
        assertNoLeak(capture.records.map { Found("log record", it) })
        assertNoLeak(listOf(Found("System.out", capture.standardOut()), Found("System.err", capture.standardError())))
        val logs = location.directory.resolve(DevUtilsBootstrap.LOGS_DIRECTORY)
        val logText = Files.list(logs).use { files -> files.toList() }.joinToString("\n") { Files.readString(it) }
        assertTrue(logText.contains("utility=crypto.symmetric"), logText)
        assertNoLeak(listOf(Found("log file", logText)))
        assertNoLeak(storedFiles(location.directory))
    }

    private fun runAndPersist(context: DevUtilsContext) {
        context.restoreTabs()
        val manager = context.tabManager
        val tabs = scenarios.map { scenario ->
            val tab = manager.open(context.registry.get(scenario.utilityId), scenario.input)
            tab.options = scenario.options
            manager.rename(tab, scenario.title)
            tab
        }
        val statusBar = StatusBar()
        val settings = UtilityTabSettings(validationDelayMillis = VALIDATION_DELAY_MILLIS)
        lateinit var bar: TabBar
        val views = ArrayList<UtilityTabView>()
        onEdt {
            bar = TabBar(
                manager,
                { tab ->
                    UtilityTabView(
                        tab,
                        context.executor,
                        statusBar,
                        context.recentFiles,
                        settings = settings,
                        dismissedNotices = context.dismissedNotices
                    )
                },
                {},
                {}
            )
            tabs.forEach { tab ->
                manager.activate(tab)
                val view = assertNotNull(bar.viewFor(tab), tab.title)
                assertTrue(view.run(), tab.title)
                views += view
            }
        }
        awaitIdle { views.none { it.running } }
        Thread.sleep(SETTLE_MILLIS)
        val shown = ArrayList<Found>()
        onEdt {
            scenarios.zip(views).forEach { (scenario, view) -> checkOutcome(scenario, view, shown) }
            collectTexts(bar, shown)
            collectTexts(statusBar, shown)
        }
        assertTrue(shown.any { it.text == "Decrypt payload" }, "tab titles were not collected")
        assertTrue(shown.any { it.text.contains(Messages.text("history.entry.hidden")) }, "history entries were not collected")
        assertNoLeak(shown)
        scenarios.zip(tabs).forEach { (scenario, tab) -> assertKeptInMemory(scenario, tab) }
        val steps = listOf(
            PipelineStep(JwtTool.ID, scenarios.first { it.title == "Build token" }.options),
            PipelineStep("crypto.symmetric", scenarios.first().options),
            PipelineStep(HashGeneratorTool.ID, mapOf(HashGeneratorTool.HMAC to "true", HashGeneratorTool.KEY to MARKER))
        )
        assertNotNull(context.recipeStore.save("Leaky recipe", steps))
        assertTrue(manager.persist())
        manager.flushPendingWrites()
        val connection = assertNotNull(context.database).connection
        val stored = databaseValues(connection)
        assertTrue(stored.any { it.source.startsWith("session_tab.") && it.text == "Decrypt payload" }, "session_tab was not read")
        assertTrue(stored.any { it.text.contains(SecretOptions.MARKER_KEY) }, "dropped secret markers were not stored")
        assertNoLeak(stored)
        onEdt { bar.close() }
    }

    private fun checkOutcome(scenario: Scenario, view: UtilityTabView, shown: MutableList<Found>) {
        val notice = view.noticePanel.notice
        when (scenario.expect) {
            Expect.SUCCESS -> {
                assertNull(notice, "${scenario.title}: $notice")
                assertEquals(1, view.history.size, scenario.title)
            }
            Expect.FAILURE -> assertNotNull(notice, scenario.title)
            Expect.INVALID -> {
                assertNull(notice, "${scenario.title}: $notice")
                assertEquals(false, view.verdictBanner.verdict?.valid, scenario.title)
            }
        }
        if (scenario.utilityId == "crypto.symmetric") assertEquals(FailureKind.INTEGRITY, notice?.kind)
        notice?.let {
            shown += Found("${scenario.title} notice message", it.message)
            shown += Found("${scenario.title} notice remediation", it.remediation)
        }
        val sensitive = view.tab.utility.descriptor.sensitiveInput
        view.history.entries().forEach { entry ->
            shown += Found("${scenario.title} history", OperationHistoryPanel.describe(entry, sensitive))
        }
        view.verdictBanner.verdict?.reason?.let { shown += Found("${scenario.title} verdict reason", it) }
        view.currentResult?.let { result ->
            result.verdict?.reason?.let { shown += Found("${scenario.title} result verdict", it) }
            result.details.forEach { (key, value) -> shown += Found("${scenario.title} detail $key", value) }
            result.warnings.forEach { shown += Found("${scenario.title} warning", it) }
            shown += Found("${scenario.title} output", String(result.output, Charsets.ISO_8859_1))
        }
    }

    private fun assertKeptInMemory(scenario: Scenario, tab: UtilityTab) {
        scenario.options.filterKeys { it in SecretOptions.keys(tab.utility.descriptor) }.forEach { (key, value) ->
            assertEquals(value, tab.options[key], "${scenario.title} $key")
        }
        if (tab.utility.descriptor.sensitiveInput) assertEquals(MARKER, tab.inputText, scenario.title)
    }

    private fun checkRestore(context: DevUtilsContext) {
        val restore = context.restoreTabs()
        val titles = scenarios.map { it.title }
        assertEquals(titles, restore.secretTabs.map { it.title })
        val notices = context.startupNotices(restore)
        assertTrue(Messages.text("startup.notice.secrets", titles.joinToString(", ")) in notices, notices.toString())
        assertNoLeak(notices.map { Found("startup notice", it) })
        val restored = restore.tabs.flatMap { tab ->
            tab.options.map { (key, value) -> Found("restored ${tab.title} $key", value) } +
                Found("restored ${tab.title} input", tab.inputText)
        }
        assertNoLeak(restored)
        assertTrue(context.recipeStore.list().isNotEmpty())
        assertNoLeak(context.recipeStore.list().flatMap { recipe ->
            recipe.steps.flatMap { step -> step.options.map { (key, value) -> Found("recipe ${recipe.name} $key", value) } }
        })
    }

    private fun databaseValues(connection: Connection): List<Found> {
        val tables = ArrayList<Triple<String, String, String>>()
        connection.createStatement().use { statement ->
            statement.executeQuery(
                "SELECT table_catalog, table_schema, table_name FROM information_schema.tables WHERE table_type = 'BASE TABLE'"
            ).use { rows ->
                while (rows.next()) tables += Triple(rows.getString(1), rows.getString(2), rows.getString(3))
            }
        }
        assertTrue(tables.any { it.third == "session_tab" }, tables.toString())
        val values = ArrayList<Found>()
        tables.forEach { (catalog, schema, table) ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT * FROM ${quoted(catalog)}.${quoted(schema)}.${quoted(table)}").use { rows ->
                    val meta = rows.metaData
                    while (rows.next()) {
                        for (column in 1..meta.columnCount) {
                            val text = textOf(rows.getObject(column)) ?: continue
                            values += Found("$table.${meta.getColumnName(column)}", text)
                        }
                    }
                }
            }
        }
        return values
    }

    private fun textOf(value: Any?): String? = when (value) {
        null -> null
        is ByteArray -> String(value, Charsets.ISO_8859_1)
        is Blob -> String(value.getBytes(1, value.length().toInt()), Charsets.ISO_8859_1)
        else -> value.toString()
    }

    private fun quoted(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

    private fun storedFiles(directory: Path): List<Found> =
        Files.walk(directory).use { paths ->
            paths.filter { it.isRegularFile() }.toList()
        }.map { Found("file ${directory.relativize(it)}", String(it.readBytes(), Charsets.ISO_8859_1)) }

    private fun collectTexts(component: Component, sink: MutableList<Found>) {
        val name = component.javaClass.name
        if (component is JComponent) component.toolTipText?.let { sink += Found("$name tooltip", it) }
        when (component) {
            is JLabel -> component.text?.let { sink += Found("$name text", it) }
            is AbstractButton -> component.text?.let { sink += Found("$name text", it) }
            is JTextComponent -> if (!component.isEditable) sink += Found("$name text", component.text)
        }
        component.accessibleContext?.let { accessible ->
            accessible.accessibleName?.let { sink += Found("$name accessible name", it) }
            accessible.accessibleDescription?.let { sink += Found("$name accessible description", it) }
        }
        if (component is JTabbedPane) {
            for (index in 0 until component.tabCount) {
                sink += Found("$name tab title", component.getTitleAt(index))
                component.getToolTipTextAt(index)?.let { sink += Found("$name tab tooltip", it) }
            }
        }
        if (component is JList<*>) collectCells(component, sink)
        if (component is Container) component.components.forEach { collectTexts(it, sink) }
    }

    private fun <T> collectCells(list: JList<T>, sink: MutableList<Found>) {
        val model = list.model
        for (index in 0 until model.size) {
            val cell = list.cellRenderer.getListCellRendererComponent(list, model.getElementAt(index), index, false, false)
            (cell as? JLabel)?.let { label ->
                label.text?.let { sink += Found("list cell", it) }
                label.toolTipText?.let { sink += Found("list cell tooltip", it) }
            }
        }
    }

    private fun assertNoLeak(found: List<Found>) {
        val leaks = found.flatMap { item ->
            NEEDLES.filter { item.text.contains(it, ignoreCase = true) }.map { "${item.source} contains $it" }
        }
        assertTrue(leaks.isEmpty(), leaks.joinToString("\n"))
    }

    private class LogCapture {
        val records = CopyOnWriteArrayList<String>()
        private val loggers = LOGGER_NAMES.map { Logger.getLogger(it) }
        private val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                val text = StringBuilder()
                text.append(record.level).append(' ').append(record.loggerName).append(' ').append(record.message)
                record.parameters?.forEach { text.append(' ').append(it) }
                record.thrown?.let { thrown ->
                    val trace = StringWriter()
                    thrown.printStackTrace(PrintWriter(trace))
                    text.append(' ').append(trace)
                }
                records += text.toString()
            }

            override fun flush() = Unit
            override fun close() = Unit
        }
        private val out = ByteArrayOutputStream()
        private val err = ByteArrayOutputStream()
        private val originalOut = System.out
        private val originalErr = System.err

        fun start() {
            handler.level = Level.ALL
            loggers.forEach { it.addHandler(handler) }
            System.setOut(PrintStream(Tee(out, originalOut), true))
            System.setErr(PrintStream(Tee(err, originalErr), true))
        }

        fun stop() {
            System.setOut(originalOut)
            System.setErr(originalErr)
            loggers.forEach { it.removeHandler(handler) }
        }

        fun standardOut(): String = synchronized(out) { out.toString(Charsets.UTF_8) }

        fun standardError(): String = synchronized(err) { err.toString(Charsets.UTF_8) }

        private class Tee(private val copy: ByteArrayOutputStream, private val target: OutputStream) : OutputStream() {
            override fun write(byte: Int) {
                synchronized(copy) { copy.write(byte) }
                target.write(byte)
            }

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                synchronized(copy) { copy.write(bytes, offset, length) }
                target.write(bytes, offset, length)
            }

            override fun flush() = target.flush()
        }
    }

    private fun newLocation(): DatabaseLocation =
        StorageDirectory.locationIn(createTempDirectory("dev-utils-secret-leak").resolve("store"))

    private fun awaitIdle(done: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (System.nanoTime() < deadline) {
            var finished = false
            onEdt { finished = done() }
            if (finished) return
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError("The runs did not finish")
    }

    private fun onEdt(block: () -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            }
        }
        failure?.let { throw it }
    }

    companion object {
        private const val MARKER = "LEAK-MARKER-7f3a9c2e5b1d4a8f6c0e"
        private const val OTHER_SECRET = "other-secret-0123456789abcdefghij"
        private const val TAMPERED_BYTES = 40
        private const val VALIDATION_DELAY_MILLIS = 10
        private const val SETTLE_MILLIS = 300L
        private const val WAIT_NANOS = 60_000_000_000L
        private const val POLL_MILLIS = 20L
        private val LOGGER_NAMES = listOf("", "com.sk.cryptoutils", "com.sk.devutils")
        private val MARKER_BYTES = MARKER.toByteArray(Charsets.UTF_8)
        private val NEEDLES = listOf(
            MARKER,
            HexFormat.of().formatHex(MARKER_BYTES),
            Base64.getEncoder().withoutPadding().encodeToString(MARKER_BYTES),
            Base64.getUrlEncoder().withoutPadding().encodeToString(MARKER_BYTES)
        )

        private fun base64(text: String): String = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

        private fun hs256Token(secret: String): String {
            val encoder = Base64.getUrlEncoder().withoutPadding()
            val header = encoder.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".toByteArray(Charsets.UTF_8))
            val payload = encoder.encodeToString("{\"sub\":\"leak-test\"}".toByteArray(Charsets.UTF_8))
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            val signature = encoder.encodeToString(mac.doFinal("$header.$payload".toByteArray(Charsets.UTF_8)))
            return "$header.$payload.$signature"
        }

        @JvmStatic
        @BeforeAll
        fun useHeadlessToolkit() {
            if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        }
    }
}
