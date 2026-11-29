package com.sk.devutils.ui.shell

import java.nio.file.Files
import java.nio.file.Path
import kotlin.streams.asSequence
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

class DialogSourceGuardTest {

    private val sourceRoot: Path = Path.of("src", "main", "kotlin")

    private fun sources(): List<Pair<String, String>> {
        assumeTrue(Files.isDirectory(sourceRoot), "Main sources are not visible from ${Path.of("").toAbsolutePath()}")
        return Files.walk(sourceRoot).use { stream ->
            stream.asSequence()
                .filter { it.toString().endsWith(".kt") }
                .map { sourceRoot.relativize(it).toString().replace('\\', '/') to Files.readString(it) }
                .toList()
        }
    }

    private fun violations(pattern: Regex, allowed: Set<String>): List<String> =
        sources().filter { (name, text) -> name !in allowed && pattern.containsMatchIn(text) }.map { it.first }

    @Test
    fun `no main source shows a JOptionPane dialog directly`() {
        val found = violations(Regex("""JOptionPane\s*\.\s*show\w*Dialog\s*\("""), emptySet())
        assertTrue(found.isEmpty(), "Use DialogSupport instead of JOptionPane.showXxxDialog in $found")
    }

    @Test
    fun `no main source creates an option pane dialog or a plain file chooser directly`() {
        val creates = violations(Regex("""\.createDialog\s*\("""), setOf(HELPER))
        assertTrue(creates.isEmpty(), "Use DialogSupport.create instead of createDialog in $creates")
        val choosers = violations(Regex("""\bJFileChooser\s*\("""), setOf(HELPER))
        assertTrue(choosers.isEmpty(), "Use AppFileChooser instead of JFileChooser in $choosers")
    }

    @Test
    fun `every source that builds a JDialog prepares it with DialogSupport`() {
        val builders = sources().filter { (name, text) ->
            name !in UNDECORATED_POPUPS && name != HELPER && Regex("""\bJDialog\s*\(""").containsMatchIn(text)
        }
        val unprepared = builders.filterNot { (_, text) -> "DialogSupport.prepare(" in text }.map { it.first }
        assertTrue(unprepared.isEmpty(), "These dialogs never call DialogSupport.prepare: $unprepared")
        assertTrue(builders.size >= MIN_DIALOG_SOURCES, "Expected at least $MIN_DIALOG_SOURCES dialog sources, found ${builders.map { it.first }}")
    }

    private companion object {
        const val HELPER = "com/sk/devutils/ui/shell/DialogSupport.kt"
        const val MIN_DIALOG_SOURCES = 8
        val UNDECORATED_POPUPS = setOf("com/sk/devutils/ui/catalog/CommandPalette.kt")
    }
}
