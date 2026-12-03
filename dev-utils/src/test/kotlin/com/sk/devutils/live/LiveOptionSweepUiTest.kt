package com.sk.devutils.live

import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.app.DevUtilsBootstrap
import com.sk.devutils.app.StartupProperties
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ShellWindow
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.UtilityOption
import java.awt.Component
import java.awt.Container
import java.awt.Window
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.swing.CellRendererPane
import javax.swing.JDialog
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.jupiter.api.condition.EnabledIfSystemProperty

/**
 * Exhaustive one-option-at-a-time sweep through the real shell. For each utility, starting from its first
 * example (or the defaults), sets every value of every visible option, presses Run, and also runs a set of
 * edge-case inputs. Crashes, hangs, stderr, unexpected exception classes in the app log and notices that hide
 * the real reason are problems; ordinary validation messages are only reported.
 * Opt-in: `-PuiTests=true`; restrict with `-PuiOnly=id1,id2`.
 */
@EnabledIfSystemProperty(named = "devutils.uiTests", matches = "true")
class LiveOptionSweepUiTest {

    private val problems = CopyOnWriteArrayList<String>()
    private val report = CopyOnWriteArrayList<String>()
    private val uncaught = CopyOnWriteArrayList<String>()
    private val stderr = ByteArrayOutputStream()
    private val output: Path = Path.of(System.getProperty("devutils.uiOutput") ?: "build/verification/ui").resolve("sweep")
    private var currentUtility = ""

    @Test
    fun `every option value and edge input of every utility from the screen`() {
        Files.createDirectories(output)
        val home = Files.createTempDirectory("devutils-ui-sweep-home")
        System.setProperty("user.home", home.toString())
        val originalErr = System.err
        System.setErr(PrintStream(Tee(originalErr, stderr), true))
        Thread.setDefaultUncaughtExceptionHandler { t, failure -> uncaught += "[$currentUtility] ${t.name}: $failure" }
        val location = StorageDirectory.defaultLocation()
        StartupProperties.apply()
        val stop = AtomicBoolean(false)
        val answerer = dialogAnswerer(stop)
        try {
            val shell = DevUtilsBootstrap(location, exit = { }).start()
            waitFor(WAIT_MS) { shell.isShowing }
            settle()
            val only = System.getProperty("devutils.uiOnly")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            val ids = edt { registryOf(shell).all().map { it.descriptor.id } }.filter { (only == null || it in only) && it !in SKIP }
            note("utilities=${ids.size}")
            ids.forEach { id ->
                currentUtility = id
                val errBefore = stderr.size()
                runCatching { sweep(shell, id) }.onFailure { problems += "$id: harness failure $it"; it.printStackTrace() }
                val errText = stderr.toString(Charsets.UTF_8).substring(errBefore.coerceAtMost(stderr.size()))
                if (errText.isNotBlank()) problems += "$id: stderr output: ${errText.take(PREVIEW)}"
                closeTabs(shell)
            }
            edt { shell.requestExit() }
            waitFor(WAIT_MS) { !shell.isDisplayable }
        } finally {
            stop.set(true)
            answerer.join(JOIN_MS)
            System.setErr(originalErr)
            uncaught.forEach { problems += "uncaught exception $it" }
            scanLog(location.directory)
            Files.write(output.resolve("sweep-report.txt"), report + problems.map { "PROBLEM $it" })
            runCatching { home.toFile().deleteRecursively() }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    private fun sweep(shell: ShellWindow, id: String) {
        val tab = edt { shell.openUtilityById(id) } ?: run { problems += "$id: cannot be opened"; return }
        settle()
        val view = edt { shell.tabBar.viewFor(tab) } ?: run { problems += "$id: no view"; return }
        val descriptor = edt { view.tab.utility.descriptor }
        val exampleId = descriptor.examples.firstOrNull()?.id
        note("== $id baseline=${exampleId ?: "defaults"}")
        val baseline = reset(view, exampleId)
        val stats = HashMap<String, Int>()
        val tally = { k: String -> stats[k] = (stats[k] ?: 0) + 1 }
        for (option in descriptor.options) {
            for (value in valuesOf(option)) {
                if (value == baseline[option.key]) continue
                reset(view, exampleId)
                edt { view.optionForm.setValues(view.optionForm.state.values + (option.key to value)) }
                if (!edt { view.optionForm.state.isVisible(option.key) }) continue
                tally(attempt(view, id, "${option.key}=$value"))
            }
        }
        if (edt { view.acceptsInput } && descriptor.inputKind != InputKind.IMAGE && descriptor.inputKind != InputKind.NONE) {
            INPUTS.forEach { (name, text) ->
                reset(view, exampleId)
                edt { view.inputEditor.text = text }
                tally(attempt(view, id, "input:$name"))
            }
        }
        note("   summary $stats")
    }

    private fun reset(view: UtilityTabView, exampleId: String?): Map<String, String> {
        waitFor(RUN_TIMEOUT_MS) { edt { !view.running } }
        edt {
            view.optionForm.setValues(emptyMap())
            if (exampleId != null) view.loadExample(exampleId)
        }
        flush()
        return edt { view.optionForm.state.values }
    }

    /** Returns a classification: ok, blocked, invalid, failed, generic, timeout. */
    private fun attempt(view: UtilityTabView, id: String, label: String): String {
        val previous = edt { view.lastRun }
        val started = edt { view.run() }
        if (!started) {
            val findings = edt { view.optionForm.state.blockingFindings().map { "${it.optionKey}: ${it.reason}" } }
            note("   $label: blocked $findings")
            return "blocked"
        }
        val finished = waitFor(RUN_TIMEOUT_MS) { edt { !view.running && view.lastRun !== previous } }
        if (!finished) {
            edt { view.cancelAction.actionPerformed(null) }
            waitFor(WAIT_MS) { edt { !view.running } }
            if ("$id $label" !in EXPECTED_SLOW) problems += "$id [$label]: run did not finish within ${RUN_TIMEOUT_MS / 1000}s"
            note("   $label: TIMEOUT")
            return "timeout"
        }
        flush()
        val notice = edt { view.noticePanel.notice }
        val result = edt { view.currentResult }
        val succeeded = edt { view.lastRun?.succeeded } == true
        if (notice != null) {
            val generic = notice.message in GENERIC_MESSAGES
            note("   $label: ${if (generic) "GENERIC" else "notice"} [${notice.kind}] ${notice.message.take(PREVIEW)}")
            if (generic) problems += "$id [$label]: error notice hides the reason: '${notice.message}'"
            return if (generic) "generic" else "invalid"
        }
        if (!succeeded) {
            note("   $label: failed without a notice")
            problems += "$id [$label]: run failed without any notice"
            return "failed"
        }
        val text = result?.takeIf { it.outputKind == OutputKind.TEXT }?.let { String(it.output, Charsets.UTF_8) }
        val preview = text?.replace("\r", "")?.replace('\n', '⏎')?.take(OUTPUT_PREVIEW) ?: result?.let { "<binary ${it.output.size} bytes>" }
        note("   $label: ok warnings=${result?.warnings?.size ?: 0} verdict=${result?.verdict?.valid} out=$preview")
        return "ok"
    }

    private fun valuesOf(option: UtilityOption): List<String> = when (option) {
        is UtilityOption.Choice -> option.values
        is UtilityOption.MultiChoice -> option.values.take(MAX_MULTI)
        is UtilityOption.Toggle -> listOf("true", "false")
        is UtilityOption.IntRange -> listOf(option.min.toString(), option.max.toString()).distinct()
        else -> emptyList()
    }

    private fun closeTabs(shell: ShellWindow) {
        edt {
            val manager = ShellWindow::class.java.getDeclaredField("tabManager").apply { isAccessible = true }.get(shell)
                as com.sk.devutils.ui.shell.TabManager
            manager.openTabs().forEach { manager.close(it) }
        }
        settle()
    }

    private fun scanLog(storage: Path) {
        if (!Files.isDirectory(storage)) return
        val lines = Files.walk(storage).use { s -> s.filter { it.fileName.toString().endsWith(".log") }.toList() }.flatMap { Files.readAllLines(it) }
        val pattern = Regex("utility=(\\S+) error=(\\S+)")
        val counts = LinkedHashMap<String, Int>()
        lines.mapNotNull { pattern.find(it) }.forEach { m ->
            val key = "${m.groupValues[1]} ${m.groupValues[2]}"
            counts[key] = (counts[key] ?: 0) + 1
        }
        note("log failure classes:")
        counts.forEach { (key, count) ->
            note("   $key x$count")
            val type = key.substringAfter(' ')
            if (UNEXPECTED.any { type.endsWith(it) }) problems += "log shows an unexpected exception: $key x$count"
        }
        lines.filter { it.contains("SEVERE") || it.contains("Exception in") }.take(LOG_PREVIEW).forEach { note("   log: $it") }
    }

    private fun registryOf(shell: ShellWindow): UtilityRegistry =
        ShellWindow::class.java.getDeclaredField("registry").apply { isAccessible = true }.get(shell) as UtilityRegistry

    private fun dialogAnswerer(stop: AtomicBoolean) = thread(isDaemon = true, name = "ui-sweep-dialog-answerer") {
        while (!stop.get()) {
            val dialog = Window.getWindows().filterIsInstance<JDialog>().firstOrNull { d ->
                d.isShowing && d.isModal && d.walk().any { it is JOptionPane }
            }
            if (dialog == null) {
                Thread.sleep(POLL_MS)
                continue
            }
            val pane = dialog.walk().filterIsInstance<JOptionPane>().first()
            note("   [$currentUtility] dialog '${dialog.title}': ${pane.message.toString().take(PREVIEW).replace('\n', ' ')}")
            SwingUtilities.invokeLater { pane.value = JOptionPane.OK_OPTION }
            Thread.sleep(DIALOG_GRACE_MS)
        }
    }

    private fun Component.walk(): Sequence<Component> = sequence {
        yield(this@walk)
        if (this@walk is Container && this@walk !is CellRendererPane) for (child in components) yieldAll(child.walk())
    }

    private fun note(line: String) {
        report += line
        println("[ui-sweep] $line")
    }

    private fun <T> edt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        val result = AtomicReference<Result<T>>()
        SwingUtilities.invokeAndWait { result.set(runCatching(block)) }
        return result.get().getOrThrow()
    }

    private fun flush() {
        repeat(2) { edt { } }
    }

    private fun settle() {
        repeat(3) { edt { } }
        Thread.sleep(SETTLE_MS)
        edt { }
    }

    private fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return false
    }

    private class Tee(private val first: OutputStream, private val second: OutputStream) : OutputStream() {
        override fun write(byte: Int) {
            first.write(byte)
            second.write(byte)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            first.write(bytes, offset, length)
            second.write(bytes, offset, length)
        }
    }

    private companion object {
        /** Dedicated panels, external installs, or live network calls. */
        val SKIP = setOf("text-suite", "http-client", "notes", "pdf.ocr")
        /** bcrypt cost 31 is 2^31 rounds (days of work); the app's 30 s limit cancels it, which is the intended outcome. */
        val EXPECTED_SLOW = setOf("crypto.password-hash param.cost=31")
        val INPUTS = listOf(
            "empty" to "",
            "spaces" to "   \n\t ",
            "unicode" to "héllo wörld ✓ 日本語 🎉 \u0000 \u202E",
            "garbage" to "%%% {[<'\"\\ not-valid ]}>",
            "large" to "lorem ipsum dolor sit amet 0123456789\n".repeat(8_000)
        )
        val GENERIC_MESSAGES = setOf(
            Messages.text("error.format.unrecognized.message"),
            Messages.text("error.validation.argument.message")
        )
        val UNEXPECTED = listOf(
            "NullPointerException", "IllegalStateException", "IndexOutOfBoundsException", "ClassCastException",
            "NoSuchElementException", "UnsupportedOperationException", "NoClassDefFoundError", "ArithmeticException",
            "ConcurrentModificationException", "StackOverflowError", "KotlinNullPointerException", "UninitializedPropertyAccessException",
            "NegativeArraySizeException", "ExceptionInInitializerError", "AbstractMethodError", "NoSuchMethodError"
        )
        const val RUN_TIMEOUT_MS = 30_000L
        const val WAIT_MS = 20_000L
        const val POLL_MS = 20L
        const val SETTLE_MS = 100L
        const val DIALOG_GRACE_MS = 200L
        const val JOIN_MS = 2_000L
        const val MAX_MULTI = 12
        const val PREVIEW = 300
        const val OUTPUT_PREVIEW = 160
        const val LOG_PREVIEW = 40
    }
}
