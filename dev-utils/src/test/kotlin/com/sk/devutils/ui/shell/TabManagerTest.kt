package com.sk.devutils.ui.shell

import com.sk.devutils.app.StartupNotices
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.PersistedTab
import com.sk.devutils.persist.RestoreOutcome
import com.sk.devutils.persist.SessionService
import com.sk.devutils.persist.SessionState
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.persist.TabContent
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.security.JwtInspectorTool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class TabManagerTest {

    private class FakeUtility(id: String, name: String) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = name,
            category = UtilityCategory.ENCODING,
            summary = "fake $name",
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

    private class RecordingListener : TabManagerListener {
        val events = ArrayList<String>()
        override fun tabOpened(tab: UtilityTab, index: Int) { events.add("open:${tab.title}@$index") }
        override fun tabClosed(tab: UtilityTab, index: Int) { events.add("close:${tab.title}@$index") }
        override fun tabRenamed(tab: UtilityTab) { events.add("rename:${tab.title}") }
        override fun tabMoved(tab: UtilityTab, fromIndex: Int, toIndex: Int) {
            events.add("move:${tab.title}:$fromIndex>$toIndex")
        }
        override fun activeTabChanged(tab: UtilityTab?, index: Int) { events.add("active:${tab?.title}@$index") }
    }

    private val base64 = FakeUtility("base64", "Base64")
    private val json = FakeUtility("json", "JSON")
    private val url = FakeUtility("url", "URL")
    private val registry = UtilityRegistry(listOf(base64, json, url))

    @Test
    fun `open appends a tab and activates it`() = withManager { manager, _ ->
        val first = manager.open(base64)
        val second = manager.open(json)
        assertEquals(listOf(first, second), manager.openTabs())
        assertEquals(1, manager.activeIndex)
        assertSame(second, manager.activeTab())
        assertEquals("JSON", second.title)
        assertEquals("UTF-8", second.charset)
        assertEquals(LineEnding.LF, second.lineEnding)
    }

    @Test
    fun `same utility opens in independent tabs`() = withManager { manager, _ ->
        val first = manager.open(base64)
        val second = manager.open(base64)
        assertNotSame(first, second)
        assertTrue(first.id != second.id)
        first.inputText = "hello"
        first.options = mapOf("mode" to "decode")
        assertEquals("", second.inputText)
        assertEquals(emptyMap(), second.options)
    }

    @Test
    fun `rename accepts 1 to 64 trimmed characters and rejects others`() = withManager { manager, _ ->
        val tab = manager.open(base64)
        manager.rename(tab, "  Mine  ")
        assertEquals("Mine", tab.title)
        manager.rename(tab, "a".repeat(64))
        assertEquals(64, tab.title.length)
        manager.rename(tab, "\uD83D\uDE00".repeat(64))
        assertEquals(64, tab.title.codePointCount(0, tab.title.length))
        for (bad in listOf("", "   ", "b".repeat(65))) {
            assertFailsWith<IllegalArgumentException> { manager.rename(tab, bad) }
        }
        assertEquals("\uD83D\uDE00".repeat(64), tab.title)
    }

    @Test
    fun `close removes the last tab and clears the active tab`() = withManager { manager, _ ->
        val tab = manager.open(base64)
        manager.close(tab)
        assertEquals(emptyList(), manager.openTabs())
        assertEquals(SessionState.NO_ACTIVE_TAB, manager.activeIndex)
        assertNull(manager.activeTab())
    }

    @Test
    fun `close with edited input closes at once`() = withManager { manager, _ ->
        val tab = manager.open(base64)
        tab.inputText = "draft"
        manager.close(tab)
        assertEquals(emptyList(), manager.openTabs())
        assertFailsWith<IllegalArgumentException> { manager.close(tab) }
    }

    @Test
    fun `closing keeps a sensible active tab`() = withManager { manager, _ ->
        val a = manager.open(base64)
        val b = manager.open(json)
        val c = manager.open(url)
        manager.activate(1)
        manager.close(b)
        assertSame(c, manager.activeTab())
        manager.close(c)
        assertSame(a, manager.activeTab())
        val d = manager.open(json)
        manager.activate(1)
        manager.close(a)
        assertSame(d, manager.activeTab())
        assertEquals(0, manager.activeIndex)
    }

    @Test
    fun `move reorders and the active tab follows`() = withManager { manager, _ ->
        val a = manager.open(base64)
        val b = manager.open(json)
        val c = manager.open(url)
        manager.activate(0)
        manager.move(0, 2)
        assertEquals(listOf(b, c, a), manager.openTabs())
        assertSame(a, manager.activeTab())
        manager.move(1, 0)
        assertEquals(listOf(c, b, a), manager.openTabs())
        assertEquals(2, manager.activeIndex)
        assertFailsWith<IndexOutOfBoundsException> { manager.move(0, 3) }
        assertFailsWith<IndexOutOfBoundsException> { manager.activate(-1) }
    }

    @Test
    fun `next and previous wrap around`() = withManager { manager, _ ->
        manager.next()
        manager.previous()
        assertEquals(SessionState.NO_ACTIVE_TAB, manager.activeIndex)
        manager.open(base64)
        manager.open(json)
        manager.open(url)
        manager.next()
        assertEquals(0, manager.activeIndex)
        manager.previous()
        assertEquals(2, manager.activeIndex)
        manager.previous()
        assertEquals(1, manager.activeIndex)
    }

    @Test
    fun `listeners observe every change`() = withManager { manager, _ ->
        val listener = RecordingListener()
        manager.addListener(listener)
        val a = manager.open(base64)
        manager.open(json)
        manager.rename(a, "First")
        manager.move(0, 1)
        manager.activate(1)
        manager.close(a)
        assertEquals(
            listOf(
                "open:Base64@0", "active:Base64@0",
                "open:JSON@1", "active:JSON@1",
                "rename:First",
                "move:First:0>1",
                "active:First@1",
                "close:First@1", "active:JSON@0"
            ),
            listener.events
        )
    }

    @Test
    fun `changes persist only tab fields and restore in order`() {
        val location = StoreTestDatabase.newLocation()
        StoreTestDatabase.withSession(location) { service ->
            assertTrue(service.update { it.copy(favorites = listOf("json"), tabs = emptyList(), activeTabIndex = -1) })
            val manager = TabManager(service)
            manager.open(base64)
            val second = manager.open(json)
            manager.open(url)
            manager.rename(second, "Pretty")
            second.inputText = "{\"a\":1}"
            second.options = mapOf("indent" to "2")
            manager.activate(1)
            assertTrue(manager.persist())
            assertEquals(listOf("json"), service.load().state.favorites)
        }
        StoreTestDatabase.withSession(location) { service ->
            val manager = TabManager(service)
            val restore = manager.restore(registry)
            assertEquals(RestoreOutcome.RESTORED, restore.outcome)
            assertEquals(listOf("Base64", "Pretty", "URL"), manager.openTabs().map { it.title })
            assertEquals(1, manager.activeIndex)
            val pretty = manager.activeTab()!!
            assertSame(json, pretty.utility)
            assertEquals("{\"a\":1}", pretty.inputText)
            assertEquals(mapOf("indent" to "2"), pretty.options)
            assertEquals(emptyList(), restore.skippedUtilityIds)
        }
    }

    @Test
    fun `user renames are remembered while preset titles are not`() {
        val location = StoreTestDatabase.newLocation()
        StoreTestDatabase.withSession(location) { service ->
            val manager = TabManager(service)
            val preset = manager.open(json)
            val renamed = manager.open(base64)
            manager.retitle(preset, TabTitles.presetTitle("JSON", "Staging"))
            manager.rename(renamed, "Mine")
            assertEquals("JSON: Staging", preset.title)
            assertEquals(false, preset.titleRenamed)
            assertTrue(renamed.titleRenamed)
            assertTrue(manager.duplicate(renamed).titleRenamed)
            manager.close(renamed)
            assertTrue(manager.reopenLast()!!.titleRenamed)
            assertTrue(manager.persist())
        }
        StoreTestDatabase.withSession(location) { service ->
            val manager = TabManager(service)
            manager.restore(registry)
            assertEquals(listOf(false, true, true), manager.openTabs().map { it.titleRenamed })
        }
    }

    @Test
    fun `restore skips unknown utilities and reports truncation`() {
        val location = StoreTestDatabase.newLocation()
        val persisted = listOf(
            PersistedTab("base64", "One", emptyMap(), TabContent.Stored("x"), "UTF-8", LineEnding.CRLF),
            PersistedTab("gone", "Missing", emptyMap(), TabContent.Stored(""), "UTF-8", LineEnding.LF),
            PersistedTab("url", "", emptyMap(), TabContent.Truncated(5_000_000), "ISO-8859-1", LineEnding.CR)
        )
        StoreTestDatabase.withSession(location) { service ->
            assertTrue(service.update { it.copy(tabs = persisted, activeTabIndex = 1) })
        }
        StoreTestDatabase.withSession(location) { service ->
            val manager = TabManager(service)
            val restore = manager.restore(registry)
            assertEquals(listOf("gone"), restore.skippedUtilityIds)
            assertEquals(listOf("One", "URL"), manager.openTabs().map { it.title })
            assertEquals(1, manager.activeIndex)
            val truncated = restore.truncatedTabs.single()
            assertEquals(5_000_000L, truncated.restoredTruncatedBytes)
            assertEquals("", truncated.inputText)
            assertEquals(LineEnding.CR, truncated.lineEnding)
            assertEquals("ISO-8859-1", truncated.charset)
        }
    }

    @Test
    fun `restore opens a hidden utility tab as its replacement and reports it`() {
        val location = StoreTestDatabase.newLocation()
        val analyzer = FakeUtility("crypto.jwt-analyzer", "JWT Analyzer")
        val legacyHash = FakeUtility("crypto.hash-identifier", "Hash Identifier (old)")
        val hashIdentifier = FakeUtility("hash-identifier", "Hash Identifier")
        val inspector = JwtInspectorTool()
        val legacyOptions = mapOf(
            "algorithm" to "jwt-analyzer",
            "inputEncoding" to "RAW",
            "param.wordlist" to "a\nb",
            "param.signerPublicKeyPem" to "PEM"
        )
        val persisted = listOf(
            PersistedTab("crypto.jwt-analyzer", "JWT Analyzer", legacyOptions, TabContent.Stored("t"), "UTF-8", LineEnding.LF),
            PersistedTab("crypto.hash-identifier", "Mine", mapOf("algorithm" to "hash-identifier"), TabContent.Stored("h"), "UTF-8", LineEnding.LF)
        )
        StoreTestDatabase.withSession(location) { service ->
            assertTrue(service.update { it.copy(tabs = persisted, activeTabIndex = 1) })
        }
        StoreTestDatabase.withSession(location) { service ->
            val manager = TabManager(service, autoPersist = false)
            val restore = manager.restore(UtilityRegistry(listOf(analyzer, legacyHash, hashIdentifier, inspector)))
            val (token, hash) = manager.openTabs()
            assertSame(inspector, token.utility)
            assertEquals(inspector.descriptor.displayName, token.title)
            assertEquals(false, token.titleRenamed)
            assertEquals(mapOf(JwtInspectorTool.OPTION_PUBLIC_KEY to "PEM"), token.options)
            assertEquals("a\nb", token.secondaryText)
            assertEquals("t", token.inputText)
            assertSame(hashIdentifier, hash.utility)
            assertEquals("Mine", hash.title)
            assertEquals(emptyMap(), hash.options)
            assertEquals(1, manager.activeIndex)
            assertEquals(emptyList(), restore.skippedUtilityIds)
            assertEquals(
                listOf(
                    ReplacedUtility("crypto.jwt-analyzer", "JWT Analyzer", JwtInspectorTool.ID, inspector.descriptor.displayName),
                    ReplacedUtility("crypto.hash-identifier", "Hash Identifier (old)", "hash-identifier", "Hash Identifier")
                ),
                restore.replacedUtilities
            )
            assertEquals(listOf(JwtInspectorTool.ID, "hash-identifier"), manager.toPersisted().map { it.utilityId })
            val notices = StartupNotices.of(restore)
            assertTrue(
                Messages.text("startup.notice.replaced", "JWT Analyzer", inspector.descriptor.displayName) in notices,
                notices.toString()
            )
            assertTrue(Messages.text("startup.notice.replaced", "Hash Identifier (old)", "Hash Identifier") in notices)
        }
    }

    @Test
    fun `restore keeps a hidden utility when its replacement is not registered`() {
        val location = StoreTestDatabase.newLocation()
        val viewer = FakeUtility("crypto.certificate-viewer", "Certificate Viewer")
        val persisted = listOf(
            PersistedTab("crypto.certificate-viewer", "Certs", emptyMap(), TabContent.Stored("c"), "UTF-8", LineEnding.LF)
        )
        StoreTestDatabase.withSession(location) { service ->
            assertTrue(service.update { it.copy(tabs = persisted, activeTabIndex = 0) })
        }
        StoreTestDatabase.withSession(location) { service ->
            val restore = TabManager(service, autoPersist = false).restore(UtilityRegistry(listOf(viewer)))
            assertSame(viewer, restore.tabs.single().utility)
            assertEquals(emptyList(), restore.replacedUtilities)
        }
    }

    @Test
    fun `restore moves legacy schema and wordlist options into the secondary input`() {
        val location = StoreTestDatabase.newLocation()
        val jsonFormat = FakeUtility(JsonFormatterTool.ID, "JSON Formatter")
        val inspector = FakeUtility(JwtInspectorTool.ID, "JWT Inspector")
        val persisted = listOf(
            PersistedTab(JsonFormatterTool.ID, "Schema", mapOf("mode" to "VALIDATE_SCHEMA", "schema" to "{}"), TabContent.Stored("{}"), "UTF-8", LineEnding.LF),
            PersistedTab(JwtInspectorTool.ID, "Token", mapOf("wordlist" to "a\nb"), TabContent.Stored("t"), "UTF-8", LineEnding.LF),
            PersistedTab("base64", "Plain", mapOf("schema" to "kept"), TabContent.Stored("x"), "UTF-8", LineEnding.LF)
        )
        StoreTestDatabase.withSession(location) { service ->
            assertTrue(service.update { it.copy(tabs = persisted, activeTabIndex = 0) })
        }
        StoreTestDatabase.withSession(location) { service ->
            val manager = TabManager(service)
            manager.restore(UtilityRegistry(listOf(base64, jsonFormat, inspector)))
            val (schema, token, plain) = manager.openTabs()
            assertEquals(mapOf("mode" to "VALIDATE_SCHEMA"), schema.options)
            assertEquals("{}", schema.secondaryText)
            assertEquals(emptyMap(), token.options)
            assertEquals("a\nb", token.secondaryText)
            assertEquals(mapOf("schema" to "kept"), plain.options)
            assertNull(plain.secondaryText)
            assertEquals("{}", manager.duplicate(schema).secondaryText)
        }
    }

    @Test
    fun `default title is clipped to 64 characters`() {
        val long = FakeUtility("long", "L".repeat(80))
        assertEquals("L".repeat(64), TabManager.defaultTitle(long))
        assertNull(TabManager.normalizeTitle(" "))
        assertEquals("ok", TabManager.normalizeTitle(" ok "))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("renameCases")
    fun renameHonoursTheTitleBounds(case: RenameCase) = withManager { manager, _ ->
        val tab = manager.open(base64)
        val listener = RecordingListener()
        manager.addListener(listener)
        val expected = case.expected
        if (expected == null) {
            assertFailsWith<IllegalArgumentException> { manager.rename(tab, case.name) }
            assertEquals("Base64", tab.title)
            assertEquals(emptyList(), listener.events)
        } else {
            manager.rename(tab, case.name)
            assertEquals(expected, tab.title)
            assertEquals(listOf("rename:$expected"), listener.events)
        }
    }

    @Test
    fun `renaming to the current title fires no event`() = withManager { manager, _ ->
        val tab = manager.open(base64)
        val listener = RecordingListener()
        manager.addListener(listener)
        manager.rename(tab, "  Base64 ")
        assertEquals("Base64", tab.title)
        assertEquals(emptyList(), listener.events)
    }

    @Test
    fun `move swaps between first and last positions`() = withManager { manager, _ ->
        val a = manager.open(base64)
        val b = manager.open(json)
        val c = manager.open(url)
        manager.activate(b)
        manager.move(2, 0)
        assertEquals(listOf(c, a, b), manager.openTabs())
        assertSame(b, manager.activeTab())
        assertEquals(2, manager.activeIndex)
        manager.move(0, 2)
        assertEquals(listOf(a, b, c), manager.openTabs())
        assertSame(b, manager.activeTab())
        assertEquals(1, manager.activeIndex)
    }

    @Test
    fun `move to the same index or out of range changes nothing`() = withManager { manager, _ ->
        val a = manager.open(base64)
        val b = manager.open(json)
        val listener = RecordingListener()
        manager.addListener(listener)
        manager.move(1, 1)
        assertFailsWith<IndexOutOfBoundsException> { manager.move(-1, 0) }
        assertFailsWith<IndexOutOfBoundsException> { manager.move(2, 0) }
        assertFailsWith<IndexOutOfBoundsException> { manager.move(0, -1) }
        assertEquals(listOf(a, b), manager.openTabs())
        assertEquals(1, manager.activeIndex)
        assertEquals(emptyList(), listener.events)
    }

    @Test
    fun `activating a tab that is not open is rejected`() = withManager { manager, _ ->
        assertFailsWith<IndexOutOfBoundsException> { manager.activate(0) }
        val a = manager.open(base64)
        val b = manager.open(json)
        manager.close(a)
        assertFailsWith<IllegalArgumentException> { manager.activate(a) }
        assertFailsWith<IndexOutOfBoundsException> { manager.activate(1) }
        assertSame(b, manager.activeTab())
        assertEquals(0, manager.activeIndex)
    }

    @Test
    fun `closing a non-active tab keeps the active tab`() = withManager { manager, _ ->
        val a = manager.open(base64)
        val b = manager.open(json)
        val c = manager.open(url)
        val d = manager.open(json)
        manager.activate(c)
        manager.close(d)
        assertSame(c, manager.activeTab())
        assertEquals(2, manager.activeIndex)
        val listener = RecordingListener()
        manager.addListener(listener)
        manager.close(a)
        assertSame(c, manager.activeTab())
        assertEquals(1, manager.activeIndex)
        assertEquals(listOf(b, c), manager.openTabs())
        assertEquals(listOf("close:Base64@0"), listener.events)
    }

    @Test
    fun `opening with seeded input keeps the input and charset`() = withManager { manager, _ ->
        val seeded = manager.open(base64, "seed", "ISO-8859-1")
        assertEquals("seed", seeded.inputText)
        assertEquals("ISO-8859-1", seeded.charset)
        manager.close(seeded)
        assertEquals(emptyList(), manager.openTabs())
    }

    @Test
    fun `duplicate copies the tab state and inserts it after the source`() = withManager { manager, _ ->
        val a = manager.open(base64)
        val b = manager.open(json, "{\"a\":1}", "ISO-8859-1")
        manager.open(url)
        b.options = mapOf("indent" to "4")
        b.lineEnding = LineEnding.CRLF
        b.output = result("done")
        val copy = manager.duplicate(b)
        assertEquals(listOf("Base64", "JSON", "JSON (2)", "URL"), manager.openTabs().map { it.title })
        assertSame(copy, manager.activeTab())
        assertEquals(2, manager.activeIndex)
        assertSame(json, copy.utility)
        assertEquals("{\"a\":1}", copy.inputText)
        assertEquals(mapOf("indent" to "4"), copy.options)
        assertEquals("ISO-8859-1", copy.charset)
        assertEquals(LineEnding.CRLF, copy.lineEnding)
        assertNull(copy.output)
        assertTrue(copy.id != b.id)
        copy.inputText = "changed"
        copy.options = mapOf("indent" to "2")
        assertEquals("{\"a\":1}", b.inputText)
        assertEquals(mapOf("indent" to "4"), b.options)
        assertSame(a, manager.openTabs().first())
    }

    @Test
    fun `duplicate titles count up from the original title`() = withManager { manager, _ ->
        val original = manager.open(base64)
        val second = manager.duplicate(original)
        assertEquals("Base64 (2)", second.title)
        val third = manager.duplicate(original)
        assertEquals("Base64 (3)", third.title)
        manager.close(third)
        val fromCopy = manager.duplicate(second)
        assertEquals("Base64 (3)", fromCopy.title)
        assertEquals(listOf("Base64", "Base64 (2)", "Base64 (3)"), manager.openTabs().map { it.title })
    }

    @Test
    fun `duplicate title stays within 64 characters`() = withManager { manager, _ ->
        val tab = manager.open(base64)
        manager.rename(tab, "t".repeat(64))
        val copy = manager.duplicate(tab)
        assertEquals("t".repeat(60) + " (2)", copy.title)
        assertEquals(64, copy.title.length)
        assertEquals("t".repeat(60) + " (3)", manager.duplicate(copy).title)
    }

    @Test
    fun `close others keeps the tab and reopen restores the original order`() = withManager { manager, _ ->
        val a = manager.open(base64)
        val b = manager.open(json)
        val c = manager.open(url)
        val d = manager.open(json)
        manager.rename(d, "D")
        manager.activate(d)
        val listener = RecordingListener()
        manager.addListener(listener)
        manager.closeOthers(b)
        assertEquals(listOf(b), manager.openTabs())
        assertSame(b, manager.activeTab())
        assertEquals(0, manager.activeIndex)
        assertEquals(listOf("close:D@3", "close:URL@2", "close:Base64@0"), listener.events.filter { it.startsWith("close:") })
        assertEquals(3, manager.closedCount)
        reopenAll(manager)
        assertEquals(listOf("Base64", "JSON", "URL", "D"), manager.openTabs().map { it.title })
        assertEquals(0, manager.closedCount)
        assertTrue(manager.openTabs().none { it === a || it === c || it === d })
    }

    @Test
    fun `close to the right keeps the left tabs and reopen restores them in place`() = withManager { manager, _ ->
        manager.open(base64)
        val b = manager.open(json)
        manager.open(url)
        manager.open(json).also { manager.rename(it, "D") }
        manager.activate(3)
        manager.closeToTheRight(b)
        assertEquals(listOf("Base64", "JSON"), manager.openTabs().map { it.title })
        assertSame(b, manager.activeTab())
        assertEquals(listOf(2, 3), manager.closedTabs().map { it.index })
        manager.closeToTheRight(b)
        assertEquals(2, manager.closedCount)
        reopenAll(manager)
        assertEquals(listOf("Base64", "JSON", "URL", "D"), manager.openTabs().map { it.title })
    }

    @Test
    fun `close all closes every tab without a prompt and reopens one at a time`() = withManager { manager, _ ->
        val a = manager.open(base64, "draft a")
        val b = manager.open(json, "draft b")
        val c = manager.open(url)
        c.options = mapOf("mode" to "decode")
        manager.closeAll()
        assertEquals(emptyList(), manager.openTabs())
        assertEquals(SessionState.NO_ACTIVE_TAB, manager.activeIndex)
        assertEquals(3, manager.closedCount)
        val first = manager.reopenLast()!!
        assertEquals("Base64", first.title)
        assertEquals("draft a", first.inputText)
        assertEquals(listOf(first), manager.openTabs())
        assertEquals(2, manager.closedCount)
        reopenAll(manager)
        assertEquals(listOf("Base64", "JSON", "URL"), manager.openTabs().map { it.title })
        assertEquals(listOf("draft a", "draft b", ""), manager.openTabs().map { it.inputText })
        assertEquals(mapOf("mode" to "decode"), manager.openTabs()[2].options)
        assertTrue(manager.openTabs().none { it === a || it === b || it === c })
        manager.closeAll()
        manager.closeAll()
        assertEquals(3, manager.closedCount)
    }

    @Test
    fun `reopen restores the tab at its former position with its last result`() = withManager { manager, _ ->
        val a = manager.open(base64)
        val b = manager.open(json, "{}", "UTF-16")
        val c = manager.open(url)
        manager.rename(b, "Mine")
        b.options = mapOf("indent" to "2", "secretKey" to "s3cr3t")
        b.lineEnding = LineEnding.CR
        val last = result("{ }")
        b.output = last
        manager.activate(c)
        manager.close(b)
        assertEquals(listOf(a, c), manager.openTabs())
        val reopened = manager.reopenLast()!!
        assertEquals(listOf(a, reopened, c), manager.openTabs())
        assertSame(reopened, manager.activeTab())
        assertEquals(1, manager.activeIndex)
        assertSame(json, reopened.utility)
        assertEquals("Mine", reopened.title)
        assertEquals("{}", reopened.inputText)
        assertEquals(mapOf("indent" to "2", "secretKey" to "s3cr3t"), reopened.options)
        assertEquals("UTF-16", reopened.charset)
        assertEquals(LineEnding.CR, reopened.lineEnding)
        assertSame(last, reopened.output)
        assertTrue(reopened.id != b.id)
        assertNull(manager.reopenLast())
    }

    @Test
    fun `reopen at the last position appends the tab`() = withManager { manager, _ ->
        val a = manager.open(base64)
        val b = manager.open(json)
        val c = manager.open(url)
        manager.close(c)
        manager.activate(a)
        val reopened = manager.reopenLast()!!
        assertEquals(listOf(a, b, reopened), manager.openTabs())
        assertEquals(2, manager.activeIndex)
    }

    @Test
    fun `reopen with nothing closed returns null and changes nothing`() = withManager { manager, _ ->
        assertNull(manager.reopenLast())
        val a = manager.open(base64)
        val listener = RecordingListener()
        manager.addListener(listener)
        assertNull(manager.reopenLast())
        assertEquals(listOf(a), manager.openTabs())
        assertEquals(emptyList(), listener.events)
    }

    @Test
    fun `closed tab list keeps the 20 most recent entries`() = withManager { manager, _ ->
        val opened = (1..21).map { manager.open(base64, "input $it") }
        opened.forEach { manager.close(it) }
        assertEquals(ClosedTabs.CAPACITY, manager.closedCount)
        assertEquals((21 downTo 2).map { "input $it" }, manager.closedTabs().map { it.snapshot.inputText })
        val restored = reopenAll(manager)
        assertEquals(20, restored.size)
        assertEquals((2..21).map { "input $it" }.reversed(), restored.map { it.inputText })
        assertNull(manager.reopenLast())
    }

    @Test
    fun `closed tabs are kept in memory for the running session only`() {
        val location = StoreTestDatabase.newLocation()
        StoreTestDatabase.withSession(location) { service ->
            val manager = TabManager(service)
            manager.open(json)
            val tab = manager.open(base64)
            tab.options = mapOf("secretKey" to "s3cr3t")
            manager.close(tab)
            assertEquals(mapOf("secretKey" to "s3cr3t"), manager.closedTabs().single().snapshot.options)
            assertEquals(listOf("json"), service.load().state.tabs.map { it.utilityId })
        }
        StoreTestDatabase.withSession(location) { service ->
            val manager = TabManager(service)
            manager.restore(registry)
            assertEquals(0, manager.closedCount)
            assertNull(manager.reopenLast())
            assertEquals(listOf("JSON"), manager.openTabs().map { it.title })
        }
    }

    @Test
    fun `tab commands reject tabs that are not open`() = withManager { manager, _ ->
        val a = manager.open(base64)
        manager.open(json)
        manager.close(a)
        assertFailsWith<IllegalArgumentException> { manager.duplicate(a) }
        assertFailsWith<IllegalArgumentException> { manager.closeOthers(a) }
        assertFailsWith<IllegalArgumentException> { manager.closeToTheRight(a) }
        assertEquals(1, manager.size)
        assertEquals(1, manager.closedCount)
    }

    private fun reopenAll(manager: TabManager): List<UtilityTab> =
        generateSequence { manager.reopenLast() }.toList()

    private fun result(text: String): UtilityResult =
        UtilityResult(text.toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)

    private fun withManager(block: (TabManager, SessionService) -> Unit) {
        StoreTestDatabase.withSession(StoreTestDatabase.newLocation()) { service ->
            block(TabManager(service, autoPersist = false), service)
        }
    }

    data class RenameCase(val label: String, val name: String, val expected: String?) {
        override fun toString(): String = label
    }

    companion object {
        private const val EMOJI = "\uD83D\uDE00"

        @JvmStatic
        fun renameCases(): List<RenameCase> = listOf(
            RenameCase("single character", "x", "x"),
            RenameCase("64 characters", "a".repeat(64), "a".repeat(64)),
            RenameCase("64 characters with padding", "  " + "a".repeat(64) + "\t", "a".repeat(64)),
            RenameCase("accented and symbol", " Café ✓ ", "Café ✓"),
            RenameCase("63 emoji and a letter", EMOJI.repeat(63) + "z", EMOJI.repeat(63) + "z"),
            RenameCase("65 characters", "b".repeat(65), null),
            RenameCase("65 characters with padding", " " + "b".repeat(65) + " ", null),
            RenameCase("65 emoji", EMOJI.repeat(65), null),
            RenameCase("empty", "", null),
            RenameCase("tab and newline only", "\t\n", null),
            RenameCase("ideographic space only", "\u3000", null)
        )
    }
}
