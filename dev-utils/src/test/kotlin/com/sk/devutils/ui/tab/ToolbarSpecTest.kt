package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.ShortcutPlatform
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.validate.YamlValidatorTool
import javax.swing.AbstractButton
import javax.swing.JToolBar
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ToolbarSpecTest {

    private val scheme = KeyboardShortcutScheme(ShortcutPlatform.STANDARD)

    @Test
    fun everyActionIconResourceExistsAndLoads() {
        ActionIcons.NAMES.forEach { name ->
            assertNotNull(ActionIcons::class.java.classLoader.getResource(ActionIcons.resource(name)), name)
            val icon = ActionIcons.icon(name)
            assertTrue(icon.hasFound(), name)
            assertEquals(ActionIcons.TOOLBAR_SIZE, icon.iconWidth, name)
            assertEquals(ActionIcons.TOOLBAR_SIZE, icon.iconHeight, name)
        }
    }

    @Test
    fun specEntriesReferenceExistingIconsLabelsAndShortcuts() {
        val ids = ToolbarSpec.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        ToolbarSpec.entries.forEach { entry ->
            entry.icon?.let { assertTrue(it in ActionIcons.NAMES, entry.id) }
            entry.labelKey?.let { assertNotNull(Messages.textOrNull(it), entry.id) }
            entry.shortcutId?.let { assertNotNull(scheme.entry(it), entry.id) }
            if (entry.kind == ToolbarKind.BUTTON || entry.kind == ToolbarKind.TOGGLE) {
                assertNotNull(entry.icon, entry.id)
                assertNotNull(entry.labelKey, entry.id)
            }
        }
    }

    @Test
    fun specFollowsTheDesignOrder() {
        assertEquals(
            listOf("run", "cancel", "openInput", "saveOutput", "copyOutput", "useAsInput", "help"),
            ToolbarSpec.buttonIds
        )
        val autoRun = ToolbarSpec.entries.first { it.kind == ToolbarKind.TOGGLE }
        assertEquals("autoRun", autoRun.id)
        assertFalse(autoRun.reserved)
        assertEquals("auto-run", autoRun.icon)
        assertEquals("help", ToolbarSpec.entries.last().id)
        assertFalse(ToolbarSpec.entries.last().reserved)
    }

    @Test
    fun tooltipsCarryTheShortcutWhenOneExists() {
        val open = ToolbarSpec.entries.first { it.id == ToolbarSpec.OPEN_INPUT }
        val cancel = ToolbarSpec.entries.first { it.id == ToolbarSpec.CANCEL }
        assertEquals("Open Input (Ctrl+O)", ToolbarSpec.tooltip(open, scheme))
        assertEquals("Cancel", ToolbarSpec.tooltip(cancel, scheme))
        val mac = KeyboardShortcutScheme(ShortcutPlatform.MAC)
        assertEquals("Open Input (Cmd+O)", ToolbarSpec.tooltip(open, mac))
    }

    @Test
    fun differentUtilitiesGetTheSameToolbarWithAccessibleControls() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val first = UtilityTabView(UtilityTab(1, JsonFormatterTool(), "J", "", emptyMap(), "UTF-8", LineEnding.LF), executor)
                val second = UtilityTabView(UtilityTab(2, YamlValidatorTool(), "Y", "", emptyMap(), "UTF-8", LineEnding.LF), executor)
                val expected = ToolbarSpec.entries
                    .filter { (it.kind == ToolbarKind.BUTTON || it.kind == ToolbarKind.TOGGLE) && !it.reserved }
                    .map { it.id }
                assertEquals(listOf("run", "cancel", "autoRun", "openInput", "saveOutput", "copyOutput", "useAsInput", "help"), expected)
                assertEquals(expected, buttonIds(first.toolBar))
                assertEquals(expected, buttonIds(second.toolBar))
                val buttons = buttons(first.toolBar)
                buttons.forEach { button ->
                    assertTrue(button.accessibleContext.accessibleName.orEmpty().isNotBlank(), button.name)
                    assertTrue(button.toolTipText.orEmpty().isNotBlank(), button.name)
                    assertNotNull(button.icon, button.name)
                }
                val tooltips = buttons.associate { it.name to it.toolTipText }
                assertTrue(tooltips.getValue("openInput").endsWith("(Ctrl+O)") || tooltips.getValue("openInput").endsWith("(Cmd+O)"))
                assertTrue(tooltips.getValue("run").contains("("))
                assertNull(buttons.firstOrNull { it.text.contains("File") })
                first.close()
                second.close()
            }
        }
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

    private fun buttonIds(toolBar: JToolBar): List<String> = buttons(toolBar).map { it.name }

    private fun buttons(toolBar: JToolBar): List<AbstractButton> =
        toolBar.components.filterIsInstance<AbstractButton>()
}
