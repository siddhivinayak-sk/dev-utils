package com.sk.devutils.live

import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.app.DevUtilsBootstrap
import com.sk.devutils.app.StartupProperties
import com.sk.devutils.ui.shell.ShellWindow
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.OutputKind
import java.awt.Component
import java.awt.Container
import java.awt.Window
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.CellRendererPane
import javax.swing.JDialog
import javax.swing.JOptionPane
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.jupiter.api.condition.EnabledIfSystemProperty

/**
 * Drives every registered utility through the real shell: opens its tab, loads each example the
 * way the "Load example" button does, presses Run and records the outcome. Opt-in with `-PuiTests=true`.
 * Restrict to some utilities with `-Ddevutils.uiOnly=id1,id2` (passed through `uiOnly` Gradle property).
 */
@EnabledIfSystemProperty(named = "devutils.uiTests", matches = "true")
class LiveAllUtilitiesUiTest {

    private val problems = CopyOnWriteArrayList<String>()
    private val report = CopyOnWriteArrayList<String>()
    private val uncaught = CopyOnWriteArrayList<String>()
    private val stderr = ByteArrayOutputStream()
    private val output: Path = Path.of(System.getProperty("devutils.uiOutput") ?: "build/verification/ui").resolve("all")

    @Test
    fun `every utility runs every example from the screen`() {
        Files.createDirectories(output)
        val home = Files.createTempDirectory("devutils-ui-all-home")
        System.setProperty("user.home", home.toString())
        val originalErr = System.err
        System.setErr(PrintStream(Tee(originalErr, stderr), true))
        Thread.setDefaultUncaughtExceptionHandler { t, failure -> uncaught += "${t.name}: $failure" }
        val location = StorageDirectory.defaultLocation()
        StartupProperties.apply()
        val stopAnswering = AtomicBoolean(false)
        val answerer = dialogAnswerer(stopAnswering)
        try {
            val shell = DevUtilsBootstrap(location, exit = { }).start()
            waitFor { shell.isShowing }
            edt {
                shell.isAlwaysOnTop = true
                shell.toFront()
            }
            settle()
            val only = System.getProperty("devutils.uiOnly")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            val ids = edt { registryOf(shell).all().map { it.descriptor.id } }.filter { only == null || it in only }
            note("utilities=${ids.size}")
            ids.forEach { id -> runCatching { utility(shell, id) }.onFailure { problems += "$id: harness failure $it"; it.printStackTrace() } }
            edt { shell.requestExit() }
            waitFor { !shell.isDisplayable }
        } finally {
            stopAnswering.set(true)
            answerer.join(JOIN_MS)
            System.setErr(originalErr)
            if (uncaught.isNotEmpty()) problems += "uncaught exceptions: $uncaught"
            val err = stderr.toString(Charsets.UTF_8)
            if (err.isNotBlank()) note("stderr:\n${err.take(STDERR_PREVIEW)}")
            Files.write(output.resolve("all-utilities-report.txt"), report + problems.map { "PROBLEM $it" })
            runCatching { home.toFile().deleteRecursively() }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    private fun utility(shell: ShellWindow, id: String) {
        val tab = edt { shell.openUtilityById(id) } ?: run { problems += "$id: cannot be opened"; return }
        settle()
        val view = edt { shell.tabBar.viewFor(tab) } ?: run { problems += "$id: no view"; return }
        val examples = edt { view.tab.utility.descriptor.examples.map { it.id } }
        note("== $id (${edt { view.tab.utility.descriptor.displayName }}) examples=$examples")
        if (examples.isEmpty()) note("   no examples")
        if (id in SKIP_RUN) {
            note("   run skipped (dedicated panel or external dependency)")
            shot(id, shell)
            return
        }
        examples.forEach { exampleId ->
            if (example(view, id, exampleId)) roundTrip(view, id, exampleId)
        }
        shot(id, shell)
    }

    /** Forward result -> "Use as Input" -> Direction=REVERSE -> Run; the output should give back the original input. */
    private fun roundTrip(view: UtilityTabView, id: String, exampleId: String) {
        if (id !in ROUND_TRIP) return
        val hasDirection = edt { view.tab.utility.descriptor.options.any { it.key == DIRECTION } }
        val values = edt { view.optionForm.state.values }
        if (!hasDirection || values[DIRECTION] != FORWARD) return
        if (!edt { view.optionForm.state.isVisible(DIRECTION) }) return
        val result = edt { view.currentResult } ?: return
        if (result.outputKind != OutputKind.TEXT) return
        val original = edt { view.inputEditor.text }
        edt { view.useOutputAction.actionPerformed(null) }
        settle()
        edt { view.optionForm.setValues(view.optionForm.state.values + (DIRECTION to REVERSE)) }
        settle()
        example(view, id, "$exampleId<-reverse", load = false)
        val back = edt { view.currentResult }?.takeIf { it.outputKind == OutputKind.TEXT }?.let { String(it.output, Charsets.UTF_8) }
        val same = back != null && (back.trim() == original.trim() || containsAllFields(original, back))
        note("   $exampleId round trip matches original=$same")
        if (back != null && !same && edt { view.noticePanel.notice } == null && edt { view.currentResult?.verdict } == null) {
            problems += "$id/$exampleId: reverse of the forward output does not give back the input (got '${back.take(OUTPUT_PREVIEW)}')"
        }
    }

    /** A token round trip may add claims (iss, exp) from the options; every field of the original body must survive. */
    private fun containsAllFields(original: String, back: String): Boolean {
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val source = runCatching { mapper.readTree(original) }.getOrNull()?.takeIf { it.isObject } ?: return false
        val target = runCatching { mapper.readTree(back) }.getOrNull()?.takeIf { it.isObject } ?: return false
        return source.fields().asSequence().all { (name, value) -> target.get(name) == value }
    }

    private fun example(view: UtilityTabView, id: String, exampleId: String, load: Boolean = true): Boolean {
        val loaded = if (load) edt { view.loadExample(exampleId) } else true
        settle()
        waitFor(RUN_TIMEOUT_MS) { edt { !view.running } }
        val before = edt { view.history.entries().size to view.lastRun }
        val started = edt { view.run() }
        if (!started) {
            val tip = edt { view.runAction.getValue(javax.swing.Action.SHORT_DESCRIPTION) }
            val findings = edt { view.optionForm.state.blockingFindings().map { "${it.optionKey}: ${it.reason}" } }
            val notice = edt { view.noticePanel.notice?.message }
            problems += "$id/$exampleId: Run did not start (loaded=$loaded tooltip=$tip findings=$findings notice=$notice)"
            note("   $exampleId: NOT STARTED tooltip=$tip findings=$findings notice=$notice")
            return false
        }
        val finished = waitFor(RUN_TIMEOUT_MS) { edt { !view.running && view.lastRun !== before.second } }
        settle()
        val result = edt { view.currentResult }
        val notice = edt { view.noticePanel.notice }
        val last = edt { view.lastRun }
        val fresh = edt { view.history.entries().size } != before.first
        val text = result?.takeIf { it.outputKind == OutputKind.TEXT }?.let { String(it.output, Charsets.UTF_8) }
        val preview = text?.replace("\r", "")?.replace('\n', '⏎')?.take(OUTPUT_PREVIEW) ?: result?.let { "<binary ${it.output.size} bytes ${it.mediaType}>" }
        val findings = edt { view.optionForm.state.blockingFindings().map { "${it.optionKey}: ${it.reason}" } }
        note(
            "   $exampleId: finished=$finished success=${last?.succeeded} fresh=$fresh warnings=${result?.warnings} " +
                "verdict=${result?.verdict} notice=${notice?.message}${if (findings.isNotEmpty()) " findings=$findings" else ""}\n      out=$preview"
        )
        when {
            !finished -> problems += "$id/$exampleId: run did not finish within ${RUN_TIMEOUT_MS / 1000}s"
            notice != null -> problems += "$id/$exampleId: error notice '${notice.message}'"
            last?.succeeded == false -> problems += "$id/$exampleId: run failed"
            result == null || (result.output.isEmpty() && result.verdict == null) -> problems += "$id/$exampleId: empty output"
            else -> return true
        }
        return false
    }

    private fun registryOf(shell: ShellWindow): UtilityRegistry {
        val field = ShellWindow::class.java.getDeclaredField("registry")
        field.isAccessible = true
        return field.get(shell) as UtilityRegistry
    }

    private fun shot(name: String, window: Window) {
        runCatching {
            edt { window.toFront() }
            Thread.sleep(FRONT_DELAY_MS)
            val bounds = edt { java.awt.Rectangle(window.locationOnScreen, window.size) }
            ImageIO.write(java.awt.Robot().createScreenCapture(bounds), "png", output.resolve("$name.png").toFile())
        }.onFailure {
            val image = edt {
                val root = (window as RootPaneContainer).rootPane
                BufferedImage(root.width.coerceAtLeast(1), root.height.coerceAtLeast(1), BufferedImage.TYPE_INT_RGB).also {
                    val g = it.createGraphics()
                    root.paint(g)
                    g.dispose()
                }
            }
            ImageIO.write(image, "png", output.resolve("$name.png").toFile())
        }
    }

    private fun dialogAnswerer(stop: AtomicBoolean) = thread(isDaemon = true, name = "ui-all-dialog-answerer") {
        while (!stop.get()) {
            val dialog = Window.getWindows().filterIsInstance<JDialog>().firstOrNull { d ->
                d.isShowing && d.isModal && d.walk().any { it is JOptionPane }
            }
            if (dialog == null) {
                Thread.sleep(POLL_MS)
                continue
            }
            val pane = dialog.walk().filterIsInstance<JOptionPane>().first()
            note("   dialog '${dialog.title}': ${pane.message.toString().take(DIALOG_PREVIEW).replace('\n', ' ')}")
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
        println("[ui-all] $line")
    }

    private fun <T> edt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        val result = AtomicReference<Result<T>>()
        SwingUtilities.invokeAndWait { result.set(runCatching(block)) }
        return result.get().getOrThrow()
    }

    private fun settle() {
        repeat(SETTLE_ROUNDS) { edt { } }
        Thread.sleep(SETTLE_MS)
        edt { }
    }

    private fun waitFor(timeoutMs: Long = WAIT_MS, condition: () -> Boolean): Boolean {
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
        /** Utilities with dedicated controls or inputs that depend on external files/services. */
        val SKIP_RUN = setOf("text-suite", "http-client", "notes", "pdf.ocr", "color", "chronometer", "duplicate-files")
        /** Tools whose reverse direction needs only the same key and the forward output. */
        val ROUND_TRIP = setOf("crypto.symmetric", "crypto.jwe", "crypto.jws", "crypto.jwt", "crypto.encoding")
        const val DIRECTION = "direction"
        const val FORWARD = "FORWARD"
        const val REVERSE = "REVERSE"
        const val RUN_TIMEOUT_MS = 90_000L
        const val WAIT_MS = 20_000L
        const val POLL_MS = 50L
        const val FRONT_DELAY_MS = 200L
        const val SETTLE_ROUNDS = 3
        const val SETTLE_MS = 150L
        const val DIALOG_GRACE_MS = 300L
        const val JOIN_MS = 2_000L
        const val OUTPUT_PREVIEW = 300
        const val DIALOG_PREVIEW = 200
        const val STDERR_PREVIEW = 4_000
    }
}
