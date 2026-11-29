package com.sk.devutils.ui.tab

import com.formdev.flatlaf.extras.FlatSVGIcon
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.i18n.Humanize
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityOption
import java.util.Locale
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JScrollPane
import javax.swing.JTextArea
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.DisplayName

class OptionLabelsTest {
    private val testLocale: Locale = Locale.of("zz")
    private val view = UtilityOption.Choice("view", "View", listOf("SIDE_BY_SIDE", "INLINE_DIFF"), "SIDE_BY_SIDE")
    private val algorithm = UtilityOption.Choice(
        "algorithm",
        "Algorithm",
        listOf("SHA-256", "AES_GCM", "HS256"),
        "SHA-256",
        rawLabels = true
    )
    private val note = UtilityOption.TextField("note", "Note", "", false)
    private val manyViews = UtilityOption.Choice(
        "view",
        "View",
        listOf("SIDE_BY_SIDE", "INLINE_DIFF") + (1..OptionFormBuilder.FILTER_THRESHOLD).map { "Zone/$it" },
        "SIDE_BY_SIDE"
    )

    @Test
    fun humanizeTurnsWordValuesIntoSentenceCase() {
        assertEquals("Side by side", Humanize.enumValue("SIDE_BY_SIDE"))
        assertEquals("Timestamp to date time", Humanize.enumValue("timestampToDateTime"))
        assertEquals("Hex lower", Humanize.enumValue("HEX_LOWER"))
        assertEquals("Json to yaml", Humanize.enumValue("json-to-yaml"))
        assertEquals("Encode", Humanize.enumValue("encode"))
        assertEquals("Pretty", Humanize.enumValue("PRETTY"))
    }

    @Test
    fun humanizeKeepsIdentifiersUnchanged() {
        val identifiers = listOf(
            "SHA-256", "AES-256-GCM", "HS256", "RS256", "UTF-8", "US-ASCII", "ISO-8859-1",
            "Europe/Berlin", "America/Argentina/Buenos_Aires", "3", "64", "BASE64", "PKCS5Padding", "Zulu", ""
        )
        identifiers.forEach { assertEquals(it, Humanize.enumValue(it), it) }
    }

    @Test
    fun humanizeOnlyRewritesWellFormedWordValues() {
        assertEquals("Single", Humanize.enumValue("SINGLE"))
        assertEquals("Word", Humanize.enumValue("word"))
        assertEquals("To yaml", Humanize.enumValue("toYaml"))
        assertEquals("Json to yaml", Humanize.enumValue("json_to-yaml"))
        val unchanged = listOf(
            "Side by side", "Two columns", "SIDE__BY", "json--yaml", "SIDE-BY", "_SIDE", "SIDE_", "-json", "json-",
            "jsonToYAML", "UTF_8", "MD5", "SHA3_256", "base64Url", "v2", "X25519"
        )
        unchanged.forEach { assertEquals(it, Humanize.enumValue(it), it) }
    }

    @Test
    fun missingKeysFallBackToTheParentLocaleAndThenToTheDerivedLabel() {
        val regional = Locale.of("zz", "ZZ")
        assertEquals("Two columns", OptionLabels.choice("test-labels", view, "SIDE_BY_SIDE", regional))
        assertEquals("Inline diff", OptionLabels.choice("test-labels", view, "INLINE_DIFF", regional))
        assertEquals("Choose how the two texts are laid out.", OptionLabels.help("test-labels", view, regional))
        assertEquals("Side by side", OptionLabels.choice("test-labels", view, "SIDE_BY_SIDE", Locale.FRENCH))
        assertNull(OptionLabels.help("test-labels", view, Locale.FRENCH))
    }

    @Test
    fun multiChoiceItemsUseTheSameLabelsAndStoreRawValues() {
        val formats = UtilityOption.MultiChoice("formats", "Formats", listOf("HEX_LOWER", "BASE_URL", "SHA-256"), listOf("BASE_URL"))
        val form = withLocale { OptionFormBuilder.build(OptionFormState(listOf(formats)), "test-labels") }
        val field = assertIs<CheckListField>(form.componentFor("formats"))
        val expected = formats.values.map { withLocale { OptionLabels.choice("test-labels", formats, it) } }
        assertEquals(listOf("Lowercase hex", "Base url", "SHA-256"), expected)
        assertEquals(expected, formats.values.map { assertNotNull(field.box(it)).text })
        assertEquals(expected, formats.values.map { assertNotNull(field.box(it)).accessibleContext.accessibleName })
        assertNotNull(field.box("HEX_LOWER")).isSelected = true
        assertEquals("HEX_LOWER,BASE_URL", form.state.value("formats"))
    }

    @Test
    fun filterComboShowsLabelsAndMatchesTypedLabels() {
        val form = withLocale { OptionFormBuilder.build(OptionFormState(listOf(manyViews)), "test-labels") }
        val combo = assertIs<FilterComboBox>(form.componentFor("view"))
        assertEquals("Two columns", combo.editorField.text)
        assertEquals(listOf("Two columns", "Inline diff", "Zone/1"), renderedLabels(combo).take(3))
        combo.editorField.text = "two col"
        assertEquals(listOf("SIDE_BY_SIDE"), combo.shownValues)
        combo.editorField.text = "inline DIFF"
        combo.commitText()
        assertEquals("INLINE_DIFF", form.state.value("view"))
        assertEquals("Inline diff", combo.editorField.text)
    }

    @Test
    @DisplayName("Feature: dev-utils-polish, Property 13: Labels never change stored values (Validates: Requirements 11.1)")
    fun selectingALabeledItemStoresTheRawValue() {
        val zone = manyViews.copy(key = "zone")
        val form = withLocale { OptionFormBuilder.build(OptionFormState(listOf(view, algorithm, zone)), "test-labels") }
        @Suppress("UNCHECKED_CAST")
        val combo = form.componentFor("view") as JComboBox<String>
        view.values.reversed().forEach { value ->
            combo.selectedItem = value
            assertEquals(value, form.state.value("view"))
        }
        val filter = assertIs<FilterComboBox>(form.componentFor("zone"))
        zone.values.reversed().forEach { value ->
            filter.editorField.text = withLocale { OptionLabels.choice("test-labels", zone, value) }
            filter.commitText()
            assertEquals(value, form.state.value("zone"))
        }
    }

    @Test
    fun messageKeyOverridesTheDerivedLabel() {
        assertEquals("Two columns", OptionLabels.choice("test-labels", view, "SIDE_BY_SIDE", testLocale))
        assertEquals("Inline diff", OptionLabels.choice("test-labels", view, "INLINE_DIFF", testLocale))
        assertEquals("Side by side", OptionLabels.choice("test-labels", view, "SIDE_BY_SIDE", Locale.ROOT))
        assertEquals("Side by side", OptionLabels.choice(null, view, "SIDE_BY_SIDE", testLocale))
        assertEquals(
            "utility.test-labels.option.view.value.SIDE_BY_SIDE",
            OptionLabels.valueKey("test-labels", "view", "SIDE_BY_SIDE")
        )
    }

    @Test
    fun sharedValueKeyIsUsedAfterTheUtilityKey() {
        val shared = view.copy(valueLabelPrefix = "crypto.encoding.value", values = listOf("SIDE_BY_SIDE", "BASE64"))
        assertEquals("crypto.encoding.value.BASE64", OptionLabels.sharedValueKey(shared, "BASE64"))
        assertNull(OptionLabels.sharedValueKey(view, "BASE64"))
        assertEquals("Base64", OptionLabels.choice("test-labels", shared, "BASE64", testLocale))
        assertEquals("Two columns", OptionLabels.choice("test-labels", shared, "SIDE_BY_SIDE", testLocale))
        assertEquals("Side by side", OptionLabels.choice(null, shared, "SIDE_BY_SIDE", testLocale))
    }

    @Test
    fun rawLabelsShowValuesUnchanged() {
        algorithm.values.forEach { assertEquals(it, OptionLabels.choice("test-labels", algorithm, it, testLocale)) }
        val plain = algorithm.copy(rawLabels = false)
        assertEquals("Aes gcm", OptionLabels.choice("test-labels", plain, "AES_GCM", testLocale))
    }

    @Test
    fun helpTextComesFromTheHelpKey() {
        assertEquals("Choose how the two texts are laid out.", OptionLabels.help("test-labels", view, testLocale))
        assertNull(OptionLabels.help("test-labels", note, testLocale))
        assertNull(OptionLabels.help("test-labels", view, Locale.ROOT))
        assertNull(OptionLabels.help(null, view, testLocale))
    }

    @Test
    fun comboKeepsRawValuesAndRendersLabels() {
        val form = withLocale { OptionFormBuilder.build(OptionFormState(listOf(view, algorithm)), "test-labels") }
        @Suppress("UNCHECKED_CAST")
        val combo = form.componentFor("view") as JComboBox<String>
        assertEquals(listOf("SIDE_BY_SIDE", "INLINE_DIFF"), (0 until combo.itemCount).map { combo.getItemAt(it) })
        assertEquals(listOf("Two columns", "Inline diff"), renderedLabels(combo))
        combo.selectedItem = "INLINE_DIFF"
        assertEquals("INLINE_DIFF", form.state.value("view"))
        @Suppress("UNCHECKED_CAST")
        val algorithms = form.componentFor("algorithm") as JComboBox<String>
        assertEquals(algorithm.values, renderedLabels(algorithms))
    }

    @Test
    fun helpAddsTooltipsAndAnInfoIcon() {
        val form = withLocale { OptionFormBuilder.build(OptionFormState(listOf(view, note)), "test-labels") }
        val help = "Choose how the two texts are laid out."
        val icon = assertNotNull(form.helpIconFor("view"))
        assertEquals(help, icon.toolTipText)
        assertEquals("Help for View", icon.accessibleContext.accessibleName)
        assertEquals(help, icon.accessibleContext.accessibleDescription)
        val svg = icon.icon as FlatSVGIcon
        assertTrue(svg.hasFound())
        assertEquals(ActionIcons.INLINE_SIZE, svg.iconWidth)
        assertEquals(help, assertNotNull(form.labelFor("view")).toolTipText)
        val combo = assertNotNull(form.componentFor("view"))
        assertEquals(help, combo.toolTipText)
        assertEquals(help, combo.accessibleContext.accessibleDescription)
        assertTrue(icon.isVisible)
        assertNull(form.helpIconFor("note"))
        assertNull(assertNotNull(form.labelFor("note")).toolTipText)
        val area = (form.componentFor("note") as JScrollPane).viewport.view as JTextArea
        assertNull(area.toolTipText)
    }

    @Test
    fun formWithoutUtilityIdHasNoHelp() {
        val form = withLocale { OptionFormBuilder.build(OptionFormState(listOf(view))) }
        assertNull(form.helpIconFor("view"))
        @Suppress("UNCHECKED_CAST")
        assertEquals(listOf("Side by side", "Inline diff"), renderedLabels(form.componentFor("view") as JComboBox<String>))
    }

    @Test
    fun noRegisteredUtilityShowsARawUpperSnakeChoiceValue() {
        val operations = OperationRegistry.createDefault()
        val offenders = ExecutionEngine(operations, 1).use { engine ->
            val utilities = UtilityCatalogAssembly(operations, engine).assemble().all()
            assertTrue(utilities.any { it.descriptor.id.startsWith(CryptoUtilityCatalog.ID_PREFIX) })
            utilities.flatMap(::rawChoiceLabels)
        }
        assertEquals(emptyList(), offenders)
    }

    private fun rawChoiceLabels(utility: Utility): List<String> {
        val id = utility.descriptor.id
        val choices = utility.descriptor.options.mapNotNull { option ->
            when (option) {
                is UtilityOption.Choice -> ChoiceValues(option, option.values, option.rawLabels)
                is UtilityOption.MultiChoice -> ChoiceValues(option, option.values, option.rawLabels)
                else -> null
            }
        }
        val algorithmIds = choices.filter { it.raw }.flatMapTo(HashSet()) { it.values }
        return choices.filterNot { it.raw }.flatMap { choice ->
            choice.values
                .filter { value -> value !in algorithmIds && showsRawValue(id, choice.option, value) }
                .map { value -> "$id.${choice.option.key}.$value -> ${OptionLabels.choice(id, choice.option, value, Locale.ROOT)}" }
        }
    }

    private fun showsRawValue(id: String, option: UtilityOption, value: String): Boolean {
        val label = OptionLabels.choice(id, option, value, Locale.ROOT)
        if ('_' in label) return true
        if (label != value || !UPPER_VALUE.matches(value)) return false
        return !Messages.contains(Locale.ROOT, OptionLabels.valueKey(id, option.key, value))
    }

    private class ChoiceValues(val option: UtilityOption, val values: List<String>, val raw: Boolean)

    private fun renderedLabels(combo: JComboBox<String>): List<String> {
        val list = JList(Array(combo.itemCount) { combo.getItemAt(it) })
        return (0 until combo.itemCount).map { index ->
            val cell = combo.renderer.getListCellRendererComponent(list, combo.getItemAt(index), index, false, false)
            (cell as JLabel).text
        }
    }

    private fun <T> withLocale(block: () -> T): T {
        val previous = Messages.activeLocale
        Messages.activeLocale = testLocale
        try {
            return block()
        } finally {
            Messages.activeLocale = previous
        }
    }

    companion object {
        private val UPPER_VALUE = Regex("[A-Z][A-Z0-9_]*")

        @JvmStatic
        @BeforeAll
        fun useHeadlessToolkit() {
            if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        }
    }
}
