package com.sk.devutils.util.text

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.persist.SessionService
import com.sk.devutils.ui.text.TextSuitePanel
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TextSuiteUtilityTest {

    private val utility = TextSuiteUtility()

    private fun request(input: String, options: Map<String, String>) =
        UtilityRequest(input.toByteArray(), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    @Test
    fun `catalog combines transform and search actions in the text category`() {
        assertEquals(UtilityCategory.TEXT, utility.descriptor.category)
        assertEquals(TextTransformActions.all.size + TextSearchActions.all.size, utility.catalog().actions().size)
        assertTrue(utility.listActions("find all").any { it.id == "search.find.all" })
    }

    @Test
    fun `run applies exactly the selected action and keeps CRLF`() {
        val result = utility.run(request("ab\r\ncd", mapOf("action" to "case.upper")))
        assertEquals("AB\r\nCD", String(result.output))
        assertEquals("CRLF", result.details["lineEnding"])
        assertEquals("WHOLE_TEXT", result.details["scope"])
    }

    @Test
    fun `run honours the selection range`() {
        val result = utility.run(
            request("abc def", mapOf("action" to "case.upper", "selectionStart" to "4", "selectionEnd" to "7"))
        )
        assertEquals("abc DEF", String(result.output))
    }

    @Test
    fun `whole-text removal needs confirmation`() {
        val action = utility.catalog().actions().first { it.removesContent && it in TextTransformActions.all }
        val removing = mapOf("action" to action.id.value)
        assertFailsWith<IllegalStateException> { utility.run(request("a\n\nb", removing)) }
        utility.run(request("a\n\nb", removing + ("confirmWholeText" to "true")))
    }

    @Test
    fun `unknown action is rejected by validation`() {
        assertTrue(utility.validate(request("x", mapOf("action" to "nope"))).isNotEmpty())
    }

    @Test
    fun `menu ranks exact name then prefix then keyword matches`() {
        val menu = TextActionMenu(utility.catalog())
        val ranked = menu.rank("uppercase")
        assertEquals("case.upper", ranked.first().id.value)
        val prefix = menu.rank("sort")
        assertTrue(prefix.first().name.lowercase().startsWith("sort"))
    }

    @Test
    fun `search finds actions by group and multiple terms`() {
        val catalog = utility.catalog()
        assertEquals(catalog.byGroup(TextActionGroup.STATISTICS), catalog.search("statistics"))
        assertTrue(catalog.search("case upper").any { it.id.value == "case.upper" })
    }

    @Test
    fun `all statistics runs on the selected text with configured parameters`() {
        val result = utility.run(request("ignored one two one", mapOf(
            "action" to "stats.all", "selectionStart" to "8", "selectionEnd" to "19", "params" to "charset=UTF-8\ntop=1"
        )))
        val output = String(result.output)
        assertTrue(output.contains("Characters: 11"))
        assertTrue(output.contains("Words: 3"))
        assertTrue(output.contains("Lines: 1"))
        assertTrue(output.contains("Bytes in UTF-8: 11"))
        assertTrue(output.contains("2\tone"))
        assertTrue(!output.contains("1\ttwo"))
    }

    @Test
    fun `menu lists favorites and recents first and reports shortcut conflicts`() {
        val sessionService = SessionService(null)
        val favorites = TextActionFavoritesStore(sessionService)
        val recents = TextActionRecentStore(sessionService)
        favorites.mark(TextActionId("case.lower"))
        recents.record(TextActionId("case.upper"))
        val menu = TextActionMenu(utility.catalog(), favorites::favorites, recents::entries)
        val sections = menu.sections("")
        assertEquals(MenuSectionKind.FAVORITES, sections[0].kind)
        assertEquals(MenuSectionKind.RECENT, sections[1].kind)
        assertTrue(sections.drop(2).all { it.kind == MenuSectionKind.GROUP })
        val clash = object : TextAction by utility.catalog().find("case.upper")!! {
            override val id = TextActionId("case.clash")
        }
        val conflicted = TextActionMenu(TextActionCatalog(utility.catalog().actions() + clash))
        assertEquals(1, conflicted.shortcutConflicts().size)
    }

    @Test
    fun `session records one undo step per replace and restores it`() {
        val session = TextSuiteSession(utility.catalog())
        val action = utility.catalog().find("case.upper")!!
        val run = assertIs<TextSuiteRun.Outcome>(session.run(action, "abc", null, emptyMap()))
        val completed = assertIs<TextRunOutcome.Completed>(run.outcome)
        val replaced = session.replace("abc", completed.output)
        assertEquals("ABC", replaced)
        assertEquals("abc", session.undo())
        assertEquals(null, session.undo())
    }

    @Test
    fun `session asks for whole-text confirmation before removing content`() {
        val session = TextSuiteSession(utility.catalog())
        val action = utility.catalog().actions().first { it.removesContent }
        assertIs<TextSuiteRun.WholeTextConfirmationRequired>(session.run(action, "a\n\nb", null, emptyMap()))
        session.confirmWholeText = false
        assertIs<TextSuiteRun.Outcome>(session.run(action, "a\n\nb", null, emptyMap()))
    }

    @Test
    fun `panel builds and runs the selected action`() {
        val session = TextSuiteSession(utility.catalog())
        val panel = TextSuitePanel(session)
        panel.setInput("abc")
        panel.selectAction(utility.catalog().find("case.upper")!!)
        panel.runSelected()
        assertEquals("ABC", panel.outputText)
        panel.applyOutput()
        assertEquals("ABC", panel.inputText)
        panel.undo()
        assertEquals("abc", panel.inputText)
        panel.close()
        assertNotNull(TextSuitePanel.keyStrokeOf("Ctrl+Shift+U"))
    }

    @Test
    fun `slugify is discoverable and works in the panel`() {
        val session = TextSuiteSession(utility.catalog())
        val action = assertNotNull(utility.catalog().find("case.slugify"))
        assertEquals("case.slugify", TextActionMenu(utility.catalog()).rank("slugify").first().id.value)
        assertIs<TextSuiteRun.WholeTextConfirmationRequired>(session.run(action, "Hello, World!", null, emptyMap()))
        session.confirmWholeText = false
        val panel = TextSuitePanel(session)
        try {
            panel.setInput("Hello, World!")
            panel.selectAction(action)
            panel.runSelected()
            assertEquals("hello-world", panel.outputText)
        } finally {
            panel.close()
        }
    }

    @Test
    fun `random picker is discoverable and runs in the panel`() {
        val session = TextSuiteSession(utility.catalog())
        val action = assertNotNull(utility.catalog().find("lines.sample"))
        assertTrue(TextActionMenu(utility.catalog()).rank("randomizer").any { it.id == action.id })
        assertIs<TextSuiteRun.WholeTextConfirmationRequired>(session.run(action, "a\nb", null, emptyMap()))
        session.confirmWholeText = false
        val panel = TextSuitePanel(session)
        try {
            panel.setInput("a\nb")
            panel.selectAction(action)
            panel.runSelected()
            assertTrue(panel.outputText in listOf("a", "b"))
        } finally {
            panel.close()
        }
    }

    @Test
    fun `obfuscation is discoverable undoable and confirms whole input`() {
        val session = TextSuiteSession(utility.catalog())
        val action = assertNotNull(utility.catalog().find("convert.text.obfuscate"))
        assertEquals(action.id, TextActionMenu(utility.catalog()).rank("obfuscate").first().id)
        assertIs<TextSuiteRun.WholeTextConfirmationRequired>(session.run(action, "hello world", null, emptyMap()))
        session.confirmWholeText = false
        val panel = TextSuitePanel(session)
        try {
            panel.setInput("hello world")
            panel.selectAction(action)
            panel.runSelected()
            assertEquals("***** *****", panel.outputText)
            panel.applyOutput()
            panel.undo()
            assertEquals("hello world", panel.inputText)
        } finally {
            panel.close()
        }
    }
}
