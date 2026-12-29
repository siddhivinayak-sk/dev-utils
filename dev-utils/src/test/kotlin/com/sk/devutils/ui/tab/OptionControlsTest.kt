package com.sk.devutils.ui.tab

import com.formdev.flatlaf.FlatClientProperties
import com.sk.devutils.util.spi.FileLoad
import com.sk.devutils.util.spi.UtilityOption
import java.awt.Component
import java.awt.Container
import java.awt.datatransfer.StringSelection
import java.awt.event.FocusEvent
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.time.ZoneId
import java.util.Base64
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPasswordField
import javax.swing.JScrollPane
import javax.swing.JTextArea
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.io.TempDir

class OptionControlsTest {
    private val zones = ZoneId.getAvailableZoneIds().sorted()
    private val zoneLabel = { value: String -> value.replace('_', ' ') }

    @Test
    fun filterComboFiltersByLabelOrValueIgnoringCase() {
        val combo = FilterComboBox(zones, zoneLabel)
        combo.select("UTC")
        combo.editorField.text = "BERLIN"
        assertEquals(listOf("Europe/Berlin"), combo.shownValues)
        assertEquals(1, combo.itemCount)
        combo.editorField.text = "buenos aires"
        assertEquals(zones.filter { it.endsWith("Buenos_Aires") }, combo.shownValues)
        assertTrue("America/Argentina/Buenos_Aires" in combo.shownValues)
        combo.editorField.text = "eur"
        assertTrue(combo.shownValues.size > 1)
        assertTrue(combo.shownValues.all { it.contains("eur", ignoreCase = true) })
        assertEquals(combo.shownValues.size, combo.itemCount)
        assertEquals("UTC", combo.committedValue)
    }

    @Test
    fun filterComboCommitsOnlyListedValues() {
        val combo = FilterComboBox(zones, zoneLabel)
        val events = ArrayList<String?>()
        combo.select("UTC")
        combo.addActionListener { events += combo.committedValue }
        combo.editorField.text = "eur"
        combo.editorField.postActionEvent()
        assertEquals("UTC", combo.committedValue)
        assertEquals("UTC", combo.editorField.text)
        assertEquals(zones, combo.shownValues)
        assertTrue(events.all { it == "UTC" })

        combo.editorField.text = "no such zone"
        loseFocus(combo)
        assertEquals("UTC", combo.committedValue)
        assertEquals("UTC", combo.editorField.text)

        combo.editorField.text = "argentina/buenos aires"
        loseFocus(combo)
        assertEquals("America/Argentina/Buenos_Aires", combo.committedValue)
        assertEquals("America/Argentina/Buenos Aires", combo.editorField.text)
        assertEquals("America/Argentina/Buenos_Aires", events.last())
        assertTrue(events.all { it == "UTC" || it == "America/Argentina/Buenos_Aires" })

        combo.editorField.text = "europe/berlin"
        combo.editorField.postActionEvent()
        assertEquals("Europe/Berlin", combo.committedValue)
        assertEquals(zones, combo.shownValues)

        combo.select("Mars/Olympus")
        assertNull(combo.committedValue)
        assertEquals("", combo.editorField.text)
    }

    @Test
    fun longChoiceListsUseTheFilterComboAndUpdateTheForm() {
        val zone = UtilityOption.Choice("zone", "Time zone", zones, "UTC", rawLabels = true)
        val mode = UtilityOption.Choice("mode", "Mode", listOf("a", "b"), "a")
        val form = OptionFormBuilder.build(OptionFormState(listOf(zone, mode)))
        val combo = assertIs<FilterComboBox>(form.componentFor("zone"))
        assertFalse(form.componentFor("mode") is FilterComboBox)
        assertIs<JComboBox<*>>(form.componentFor("mode"))
        assertEquals("UTC", combo.committedValue)
        assertEquals("Time zone", combo.editorField.accessibleContext.accessibleName)
        combo.editorField.text = "tokyo"
        assertEquals("UTC", form.state.value("zone"))
        combo.editorField.postActionEvent()
        assertEquals("Asia/Tokyo", form.state.value("zone"))
        val atThreshold = mode.copy(values = (1..OptionFormBuilder.FILTER_THRESHOLD).map { "v$it" }, default = "v1")
        assertFalse(OptionFormBuilder.build(OptionFormState(listOf(atThreshold))).componentFor("mode") is FilterComboBox)
    }

    @Test
    fun checkListRendersMultiChoiceAndSerializesInValueOrder() {
        val option = UtilityOption.MultiChoice("algorithms", "Algorithms", listOf("MD5", "SHA-1", "SHA-256", "SHA-512"), listOf("SHA-256", "MD5"))
        val form = OptionFormBuilder.build(OptionFormState(listOf(option)))
        val field = assertIs<CheckListField>(form.componentFor("algorithms"))
        assertEquals("MD5,SHA-256", form.state.value("algorithms"))
        assertTrue(assertNotNull(field.box("MD5")).isSelected)
        assertFalse(assertNotNull(field.box("SHA-1")).isSelected)
        assertEquals("SHA-512", assertNotNull(field.box("SHA-512")).text)
        assertEquals("SHA-512", assertNotNull(field.box("SHA-512")).accessibleContext.accessibleName)
        assertNotNull(field.box("SHA-512")).isSelected = true
        assertNotNull(field.box("MD5")).isSelected = false
        assertEquals("SHA-256,SHA-512", form.state.value("algorithms"))
        assertEquals("SHA-256,SHA-512", field.value)
        form.setValues(mapOf("algorithms" to "sha-1, md5"))
        assertEquals("MD5,SHA-1", field.value)
        assertNotNull(field.box("SHA-1")).isSelected = false
        assertNotNull(field.box("MD5")).isSelected = false
        assertEquals("", form.state.value("algorithms"))
    }

    @Test
    fun largeCheckListFiltersWithoutLosingHiddenSelections() {
        val option = UtilityOption.MultiChoice("zones", "Time zones", zones, listOf("UTC"), rawLabels = true)
        val form = OptionFormBuilder.build(OptionFormState(listOf(option)))
        val field = assertIs<CheckListField>(form.componentFor("zones"))
        val filter = assertNotNull(field.filterField)
        assertEquals(filter, form.labelFor("zones")?.labelFor)
        assertEquals("Filter Time zones", filter.accessibleContext.accessibleName)
        filter.text = "tokyo"
        assertTrue(assertNotNull(field.box("Asia/Tokyo")).isVisible)
        assertFalse(assertNotNull(field.box("UTC")).isVisible)
        assertNotNull(field.box("Asia/Tokyo")).isSelected = true
        assertEquals("Asia/Tokyo,UTC", form.state.value("zones"))
        filter.text = "no matching zone"
        assertEquals("Asia/Tokyo,UTC", field.value)
        filter.text = ""
        assertTrue(assertNotNull(field.box("UTC")).isVisible)
        assertTrue(assertNotNull(field.box("UTC")).isSelected)
        assertTrue(assertNotNull(field.box("Asia/Tokyo")).isSelected)
    }

    @Test
    fun singleLineSecretIsAPasswordFieldWithReveal() {
        val option = UtilityOption.TextField("key", "Key", "", required = false, secret = true)
        val form = OptionFormBuilder.build(OptionFormState(listOf(option)))
        val field = assertIs<JPasswordField>(form.componentFor("key"))
        assertEquals(OptionFormBuilder.REVEAL_STYLE, field.getClientProperty(FlatClientProperties.STYLE))
        assertEquals("showRevealButton: true", OptionFormBuilder.REVEAL_STYLE)
        field.text = "hunter22"
        assertEquals("hunter22", form.state.value("key"))
        form.setValues(mapOf("key" to "s3cret-value"))
        assertEquals("s3cret-value", String(field.password))
        assertNoSecretShown(form, "s3cret-value")
    }

    @Test
    fun secretBlockShowsOnlyASummary() {
        val pem = pem(1250)
        val form = OptionFormBuilder.build(OptionFormState(listOf(secretBlock())), null, OptionFieldSupport(clipboard = { null }))
        val field = assertIs<SecretBlockField>(form.componentFor("privateKey"))
        assertEquals("Not set", field.summaryLabel.text)
        assertFalse(field.clearButton.isEnabled)
        form.setValues(mapOf("privateKey" to pem))
        assertEquals("PEM private key, 1.7 KB", field.summaryLabel.text)
        assertEquals("Private key: PEM private key, 1.7 KB", field.summaryLabel.accessibleContext.accessibleName)
        assertTrue(field.clearButton.isEnabled)
        listOf(field.editButton, field.loadButton, field.pasteButton, field.clearButton).forEach {
            assertEquals("", it.text)
            assertNotNull(it.icon)
            assertFalse(it.toolTipText.isNullOrBlank())
        }
        assertEquals("Edit Private key", field.editButton.accessibleContext.accessibleName)
        pem.lines().filter { it.length > 16 && !it.startsWith("-----") }.forEach { assertNoSecretShown(form, it) }
        val hexKey = "a1".repeat(32)
        form.setValues(mapOf("privateKey" to hexKey))
        assertEquals("Hex, 32 bytes", field.summaryLabel.text)
        assertNoSecretShown(form, hexKey)
    }

    @Test
    fun secretBlockPasteEditAndClear() {
        val jwk = """{"kty":"RSA","n":"0vx7agoebGcQSuuPiLJXZptN9nndrQmbXEps2aiAFbWhM78LhWx4cbbfAAtVT86zwu1RK7aPFFxuhDR1L6tSoc","e":"AQAB"}"""
        var clipboard: String? = jwk
        val edits = ArrayList<String>()
        val support = OptionFieldSupport(
            clipboard = { clipboard?.let(::StringSelection) },
            secretEditor = { _, title, text ->
                edits += title
                text + "00"
            }
        )
        val form = OptionFormBuilder.build(OptionFormState(listOf(secretBlock())), null, support)
        val changes = ArrayList<String>()
        form.addChangeListener { changes += it }
        val field = assertIs<SecretBlockField>(form.componentFor("privateKey"))
        field.pasteButton.doClick(0)
        assertEquals(jwk, form.state.value("privateKey"))
        assertEquals("JWK, RSA", field.summaryLabel.text)
        assertEquals(listOf("privateKey"), changes)
        clipboard = null
        field.paste()
        assertEquals(jwk, form.state.value("privateKey"))
        assertTrue(field.notice.isVisible)
        assertTrue(field.notice.text.contains("The clipboard has no text to paste."))
        form.setValues(mapOf("privateKey" to "ab"))
        field.editButton.doClick(0)
        assertEquals(listOf("Edit Private key"), edits)
        assertEquals("ab00", form.state.value("privateKey"))
        assertFalse(field.notice.isVisible)
        field.clearButton.doClick(0)
        assertEquals("", form.state.value("privateKey"))
        assertEquals("Not set", field.summaryLabel.text)
        assertFalse(field.clearButton.isEnabled)
    }

    @Test
    fun secretBlockLoadsTextFilesWithinTheLimit(@TempDir directory: Path) {
        val hexKey = "0f".repeat(32)
        val file = Files.writeString(directory.resolve("key.hex"), hexKey)
        val dialogs = ChoosingDialogs(file)
        val small = TextOptionFileReader(limitBytes = 16)
        val support = OptionFieldSupport(fileDialogs = dialogs, fileReaders = mapOf(FileLoad.TEXT to small), background = OptionBackground.Immediate)
        val form = OptionFormBuilder.build(OptionFormState(listOf(secretBlock())), null, support)
        val field = assertIs<SecretBlockField>(form.componentFor("privateKey"))
        field.loadButton.doClick(0)
        assertEquals("", form.state.value("privateKey"))
        assertTrue(field.notice.text.contains("The file \"key.hex\" is larger than 16 B."))

        val roomy = OptionFormBuilder.build(OptionFormState(listOf(secretBlock())), null, OptionFieldSupport(fileDialogs = dialogs, background = OptionBackground.Immediate))
        val loaded = assertIs<SecretBlockField>(roomy.componentFor("privateKey"))
        loaded.loadFromFile()
        assertEquals(hexKey, roomy.state.value("privateKey"))
        assertEquals("Hex, 32 bytes", loaded.summaryLabel.text)
        assertFalse(loaded.notice.isVisible)
        dialogs.choice = null
        loaded.loadFromFile()
        assertEquals(hexKey, roomy.state.value("privateKey"))
    }

    @Test
    fun multiLineTextHonoursRowsAndLoadsFromFile(@TempDir directory: Path) {
        val words = "alpha\nbeta\ngamma\n"
        val file = Files.writeString(directory.resolve("words.txt"), "\uFEFF" + words)
        val binary = Files.write(directory.resolve("words.bin"), byteArrayOf(0xC3.toByte(), 0x28, 0x00))
        val dialogs = ChoosingDialogs(file)
        val option = UtilityOption.TextField("words", "Wordlist", "", required = false, rows = 5, fileLoad = FileLoad.TEXT)
        val plain = UtilityOption.TextField("note", "Note", "", required = false, rows = 4)
        val form = OptionFormBuilder.build(OptionFormState(listOf(option, plain)), null, OptionFieldSupport(fileDialogs = dialogs))
        val field = assertIs<TextBlockField>(form.componentFor("words"))
        assertEquals(5, field.area.rows)
        assertEquals("Load Wordlist from a file", field.loadButton.accessibleContext.accessibleName)
        assertEquals(field.area, form.labelFor("words")?.labelFor)
        field.loadButton.doClick(0)
        assertEquals(words, form.state.value("words"))
        assertEquals(words, field.area.text)
        dialogs.choice = FileChoice(binary, Charsets.UTF_8)
        field.loadFromFile()
        assertEquals(words, form.state.value("words"))
        assertTrue(field.notice.text.contains("is not UTF-8 text"))
        val note = assertIs<JScrollPane>(form.componentFor("note"))
        assertEquals(4, (note.viewport.view as JTextArea).rows)
    }

    @Test
    fun resetRestoresDefaultsAndNotifiesListeners() {
        val options = listOf(
            UtilityOption.Toggle("wrap", "Wrap", true),
            UtilityOption.Choice("mode", "Mode", listOf("a", "b"), "b"),
            UtilityOption.IntRange("width", "Width", 1, 99, 76),
            UtilityOption.TextField("key", "Key", "", required = false, secret = true)
        )
        val form = OptionFormBuilder.build(OptionFormState(options, mapOf("wrap" to "false", "mode" to "a", "key" to "x")))
        val changed = ArrayList<String>()
        form.addChangeListener { changed += it }
        val panel = OptionsPanel("Options")
        panel.setContent(JScrollPane(form), form)
        assertTrue(panel.resetButton.isEnabled)
        assertEquals("Reset Options", panel.resetButton.accessibleContext.accessibleName)
        assertEquals("Restore every option to its default value", panel.resetButton.toolTipText)
        panel.resetButton.doClick(0)
        assertEquals(OptionValidator.defaults(options), form.state.values)
        assertEquals(listOf("wrap", "mode", "key"), changed)
        assertEquals("", String((form.componentFor("key") as JPasswordField).password))
        panel.setContent(JScrollPane(), null)
        assertFalse(panel.resetButton.isEnabled)
    }

    private class ChoosingDialogs(path: Path?) : TabFileDialogs {
        var choice: FileChoice? = path?.let { FileChoice(it, Charsets.UTF_8) }

        override fun chooseLoad(parent: Component, defaultCharset: Charset, withCharset: Boolean): FileChoice? = choice
        override fun chooseSave(parent: Component, defaultCharset: Charset): FileChoice? = null
        override fun chooseSaveBinary(parent: Component, suggestedName: String, extension: String): Path? = null
        override fun confirmOverwrite(parent: Component, fileName: String): Boolean = false
    }

    private fun secretBlock() =
        UtilityOption.TextField("privateKey", "Private key", "", required = false, secret = true, rows = 8, fileLoad = FileLoad.KEY)

    private fun loseFocus(combo: FilterComboBox) {
        val event = FocusEvent(combo.editorField, FocusEvent.FOCUS_LOST)
        combo.editorField.focusListeners.forEach { it.focusLost(event) }
    }

    private fun assertNoSecretShown(root: Container, secret: String) {
        visit(root) { component ->
            val context = component.accessibleContext
            listOfNotNull(component.toolTipText, context?.accessibleName, context?.accessibleDescription).forEach { text ->
                assertFalse(text.contains(secret), "${component.javaClass.simpleName} shows the secret")
            }
            if (component is JLabel) assertFalse(component.text.orEmpty().contains(secret))
        }
    }

    private fun visit(component: Component, block: (JComponent) -> Unit) {
        if (component is JComponent) block(component)
        if (component is Container) component.components.forEach { visit(it, block) }
    }

    private fun pem(bytes: Int): String {
        val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(Random(bytes).nextBytes(bytes))
        return "-----BEGIN PRIVATE KEY-----\n$body\n-----END PRIVATE KEY-----\n"
    }

    companion object {
        @JvmStatic
        @BeforeAll
        fun useHeadlessToolkit() {
            if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        }
    }
}
