package com.sk.devutils.ui.pipeline

import com.sk.devutils.persist.PipelineStep
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.ui.shell.TabManager
import com.sk.devutils.ui.shell.TabManagerListener
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.ui.tab.BinaryInput
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import javax.swing.JComponent
import javax.swing.JMenu
import javax.swing.JMenuItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OutputForwarderTest {

    private class EchoUtility(id: String, inputKind: InputKind = InputKind.TEXT) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = id.uppercase(),
            category = UtilityCategory.ENCODING,
            summary = "echo $id",
            inputKind = inputKind,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )
        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()
        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        override fun supportsStreaming(): Boolean = false
    }

    private val source = EchoUtility("source")
    private val target = EchoUtility("target")

    @Test
    fun `send output opens the target in a new seeded tab`() = withManager { manager ->
        val seenAtOpen = ArrayList<String>()
        manager.addListener(object : TabManagerListener {
            override fun tabOpened(tab: UtilityTab, index: Int) {
                seenAtOpen += tab.inputText
            }
        })
        val origin = manager.open(source)
        val forwarder = OutputForwarder(manager)
        val opened = forwarder.sendBytes("héllo".toByteArray(Charsets.UTF_16LE), Charsets.UTF_16LE, target)
        assertEquals(2, manager.size)
        assertSame(opened, manager.activeTab())
        assertEquals("target", opened.utilityId)
        assertEquals("héllo", opened.inputText)
        assertEquals("UTF-16LE", opened.charset)
        assertEquals(listOf("", "héllo"), seenAtOpen)
        assertNull(forwarder.sendResult(origin, target))
        origin.output = UtilityResult("out".toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        assertEquals("out", forwarder.sendResult(origin, target)?.inputText)
    }

    @Test
    fun `binary output opens file and image targets with the exact bytes and suggested name`() = withManager { manager ->
        val forwarder = OutputForwarder(manager)
        listOf(InputKind.IMAGE, InputKind.BINARY, InputKind.TEXT_OR_FILE).forEach { kind ->
            val opened = forwarder.send(ForwardedOutput.Binary(BYTES.copyOf(), "photo.png"), EchoUtility("t-$kind", kind))
            assertSame(opened, manager.activeTab())
            assertEquals(BinaryInput("photo.png", BYTES), opened.binaryInput)
            assertEquals("", opened.inputText)
        }
        val origin = manager.open(source)
        origin.output = UtilityResult(BYTES, SyntaxStyle.NONE, emptyMap(), emptyList(), null, OutputKind.BINARY, "png", "image/png")
        val image = EchoUtility("image", InputKind.IMAGE)
        assertEquals(BinaryInput("source-output.png", BYTES), forwarder.sendResult(origin, image)?.binaryInput)
        origin.binaryInput = BinaryInput("holiday.jpg", byteArrayOf(1))
        assertEquals("holiday.png", forwarder.sendResult(origin, image)?.binaryInput?.fileName)
        val before = manager.size
        assertFailsWith<IllegalArgumentException> { forwarder.send(ForwardedOutput.Binary(BYTES, "photo.png"), target) }
        assertEquals(before, manager.size)
    }

    @Test
    fun `send output menu disables text only targets for binary output`() = withManager { manager ->
        val forwarder = OutputForwarder(manager)
        val kinds = InputKind.entries
        val registry = UtilityRegistry(kinds.map { EchoUtility(it.name.lowercase(), it) })
        val binaryItems = itemsOf(SendOutputMenu.entries(registry, forwarder) { ForwardedOutput.Binary(BYTES, "a.png") })
        assertEquals(kinds.map { it.name }.sorted(), binaryItems.map { it.text })
        binaryItems.forEach { item ->
            val kind = InputKind.valueOf(item.text)
            assertEquals(kind.acceptsBinary, item.isEnabled, item.text)
            assertEquals(if (kind.acceptsBinary) null else "Accepts text only", item.toolTipText, item.text)
        }
        assertEquals(setOf(InputKind.TEXT, InputKind.DUAL_TEXT, InputKind.NONE), kinds.filterNot { it.acceptsBinary }.toSet())
        val textItems = itemsOf(SendOutputMenu.entries(registry, forwarder) { ForwardedOutput.Text("hi", "UTF-8") })
        assertTrue(textItems.all { it.isEnabled && it.toolTipText == null })
        textItems.first { it.text == "TEXT" }.doClick()
        assertEquals("hi", manager.activeTab()?.inputText)
        assertNull(manager.activeTab()?.binaryInput)
        binaryItems.first { it.text == "IMAGE" }.doClick()
        assertEquals(BinaryInput("a.png", BYTES), manager.activeTab()?.binaryInput)
    }

    private fun itemsOf(entries: List<JComponent>): List<JMenuItem> =
        entries.flatMap { entry -> (entry as JMenu).menuComponents.map { it as JMenuItem } }.sortedBy { it.text }

    @Test
    fun `draft keeps step order and requires two steps to run`() {
        val draft = PipelineDraft()
        assertFalse(draft.runnable)
        draft.add("a")
        draft.add("b", mapOf("k" to "v"))
        draft.add("c")
        assertTrue(draft.runnable)
        assertEquals(0, draft.move(2, 0))
        assertEquals(listOf("c", "a", "b"), draft.steps.map { it.utilityId })
        draft.updateOptions(1, mapOf("x" to "y"))
        assertEquals(PipelineStep("a", mapOf("x" to "y")), draft[1])
        draft.remove(0)
        assertEquals(listOf("a", "b"), draft.steps.map { it.utilityId })
        assertEquals(1, draft.move(1, 5))
    }

    private fun withManager(block: (TabManager) -> Unit) {
        StoreTestDatabase.withSession(StoreTestDatabase.newLocation()) { service ->
            block(TabManager(service, autoPersist = false))
        }
    }

    private companion object {
        val BYTES = byteArrayOf(0x00, 0xFF.toByte(), 0x80.toByte(), 0x7F, 0x0A)
    }
}
