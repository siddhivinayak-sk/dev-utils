package com.sk.devutils.ui.shell

import com.formdev.flatlaf.FlatLightLaf
import com.formdev.flatlaf.ui.FlatTabbedPaneUI
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import javax.swing.JFrame
import javax.swing.JTabbedPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.WindowConstants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.BeforeEach

class TabBarInteractionTest {

    private class NamedUtility(name: String) : Utility {
        override val descriptor = UtilityDescriptor(
            id = name.lowercase(),
            displayName = name,
            category = UtilityCategory.ENCODING,
            summary = name,
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )
        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()
        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        override fun supportsStreaming(): Boolean = false
    }

    private class Fixture(val frame: JFrame, val manager: TabManager, val bar: TabBar) {
        val pane: JTabbedPane get() = bar.tabbedPane
    }

    @BeforeEach
    fun requireDisplay() {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "TabBarInteractionTest needs a display")
    }

    @Test
    fun `clicking a tab selects it`() = withTabBar { fixture ->
        assertEquals(2, fixture.manager.activeIndex)

        click(fixture, center(fixture.pane.getBoundsAt(0)))

        assertEquals(0, fixture.manager.activeIndex)
        assertEquals(0, fixture.pane.selectedIndex)
    }

    @Test
    fun `clicking the close button of a tab closes it`() = withTabBar { fixture ->
        val target = fixture.manager.openTabs()[1]
        val area = closeHitArea(fixture.pane, 1)

        if (area != null && !area.isEmpty) click(fixture, center(area)) else closeByScanning(fixture, 1)

        assertEquals(2, fixture.manager.size)
        assertFalse(fixture.manager.openTabs().any { it.id == target.id })
        assertEquals(listOf("Alpha", "Gamma"), titles(fixture.bar))
    }

    @Test
    fun `dragging a tab onto the last tab reorders the tabs`() = withTabBar { fixture ->
        val start = center(fixture.pane.getBoundsAt(0))
        val end = center(fixture.pane.getBoundsAt(fixture.pane.tabCount - 1))

        send(fixture, MouseEvent.MOUSE_MOVED, start, 0, MouseEvent.NOBUTTON, 0)
        send(fixture, MouseEvent.MOUSE_PRESSED, start, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.BUTTON1, 1)
        for (step in 1..DRAG_STEPS) {
            val point = Point(start.x + (end.x - start.x) * step / DRAG_STEPS, start.y)
            send(fixture, MouseEvent.MOUSE_DRAGGED, point, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.NOBUTTON, 0)
        }
        send(fixture, MouseEvent.MOUSE_RELEASED, end, 0, MouseEvent.BUTTON1, 1)

        assertEquals(listOf("Beta", "Gamma", "Alpha"), titles(fixture.bar))
        assertEquals(listOf("Beta", "Gamma", "Alpha"), fixture.manager.openTabs().map { it.title })
    }

    private fun withTabBar(block: (Fixture) -> Unit) {
        StoreTestDatabase.withSession(StoreTestDatabase.newLocation()) { service ->
            UtilityExecutor(workerCount = 1).use { executor ->
                onEdt {
                    val previous = UIManager.getLookAndFeel()
                    FlatLightLaf.setup()
                    val manager = TabManager(service, autoPersist = false)
                    listOf("Alpha", "Beta", "Gamma").forEach { manager.open(NamedUtility(it)) }
                    val bar = TabBar(manager, { tab -> UtilityTabView(tab, executor) }, {}, { manager.close(it) })
                    val frame = JFrame("TabBarInteractionTest")
                    try {
                        frame.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
                        frame.contentPane.add(bar)
                        frame.setSize(FRAME_WIDTH, FRAME_HEIGHT)
                        frame.isVisible = true
                        frame.validate()
                        assertIs<FlatTabbedPaneUI>(bar.tabbedPane.ui)
                        block(Fixture(frame, manager, bar))
                    } finally {
                        bar.close()
                        frame.dispose()
                        UIManager.setLookAndFeel(previous)
                    }
                }
            }
        }
    }

    private fun closeHitArea(pane: JTabbedPane, index: Int): Rectangle? =
        try {
            val method = FlatTabbedPaneUI::class.java.getDeclaredMethod("getTabCloseHitArea", Int::class.javaPrimitiveType)
            method.isAccessible = true
            method.invoke(pane.ui, index) as? Rectangle
        } catch (failure: ReflectiveOperationException) {
            null
        } catch (failure: RuntimeException) {
            null
        }

    private fun closeByScanning(fixture: Fixture, index: Int) {
        val bounds = fixture.pane.getBoundsAt(index)
        val before = fixture.manager.size
        val y = bounds.y + bounds.height / 2
        val right = bounds.x + bounds.width - 1
        val left = maxOf(bounds.x, bounds.x + bounds.width - CLOSE_SCAN_WIDTH)
        for (x in right downTo left) {
            click(fixture, Point(x, y))
            if (fixture.manager.size < before) return
        }
    }

    private fun click(fixture: Fixture, point: Point) {
        send(fixture, MouseEvent.MOUSE_MOVED, point, 0, MouseEvent.NOBUTTON, 0)
        send(fixture, MouseEvent.MOUSE_PRESSED, point, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.BUTTON1, 1)
        send(fixture, MouseEvent.MOUSE_RELEASED, point, 0, MouseEvent.BUTTON1, 1)
        send(fixture, MouseEvent.MOUSE_CLICKED, point, 0, MouseEvent.BUTTON1, 1)
    }

    private fun send(fixture: Fixture, id: Int, point: Point, modifiers: Int, button: Int, clicks: Int) {
        val at = SwingUtilities.convertPoint(fixture.pane, point, fixture.frame)
        fixture.frame.dispatchEvent(
            MouseEvent(fixture.frame, id, System.currentTimeMillis(), modifiers, at.x, at.y, clicks, false, button)
        )
    }

    private fun center(bounds: Rectangle): Point = Point(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2)

    private fun titles(bar: TabBar): List<String> = (0 until bar.tabCount).map(bar::titleAt)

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

    private companion object {
        const val FRAME_WIDTH = 900
        const val FRAME_HEIGHT = 320
        const val DRAG_STEPS = 10
        const val CLOSE_SCAN_WIDTH = 24
    }
}
