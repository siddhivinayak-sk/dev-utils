package com.sk.devutils.persist

import com.sk.devutils.ui.shell.TabManager
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SessionWriterTest {

    private class FakeUtility(id: String) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = id,
            category = UtilityCategory.ENCODING,
            summary = "fake $id",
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

    private class CountingTarget(private val service: SessionService) {
        val completed = AtomicInteger()
        val threads: MutableList<Thread> = Collections.synchronizedList(ArrayList())

        fun write(update: SessionUpdate): Boolean {
            threads.add(Thread.currentThread())
            val result = service.update(update)
            completed.incrementAndGet()
            return result
        }
    }

    private class CapturingHandler : Handler() {
        val messages: MutableList<String> = Collections.synchronizedList(ArrayList())
        override fun publish(record: LogRecord) {
            if (record.level.intValue() >= Level.WARNING.intValue()) messages.add(record.message)
        }
        override fun flush() {}
        override fun close() {}
    }

    private val seededTab = PersistedTab(
        utilityId = "seed",
        title = "Seed",
        options = emptyMap(),
        inputContent = TabContent.Stored("seed"),
        charset = "UTF-8",
        lineEnding = LineEnding.LF
    )

    private val baseState = SessionPolicy().emptySession()

    @Test
    fun `fifty opens switches and closes cause at most two writes`() {
        val service = SessionService(null)
        service.save(service.policy.emptySession().copy(tabs = listOf(seededTab), activeTabIndex = 0))
        val target = CountingTarget(service)
        val writer = SessionWriter(target::write, COALESCE_MILLIS)
        try {
            val manager = TabManager(service, writer = writer)
            val utility = FakeUtility("base64")
            val tabs = (1..TAB_COUNT).map { manager.open(utility, inputText = "input $it") }
            tabs.indices.reversed().forEach { manager.activate(it) }
            tabs.forEach { manager.close(it) }

            awaitIdle(writer, target)
            Thread.sleep(COALESCE_MILLIS * 3)

            assertTrue(target.completed.get() in 1..2, "writes=${target.completed.get()}")
            val stored = service.load().state
            assertEquals(manager.toPersisted(), stored.tabs)
            assertEquals(manager.activeIndex, stored.activeTabIndex)
            assertEquals(SessionState.NO_ACTIVE_TAB, stored.activeTabIndex)
        } finally {
            writer.close()
        }
    }

    @Test
    fun `flush waits for an in-progress write and writes the pending snapshot immediately`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val written: MutableList<String> = Collections.synchronizedList(ArrayList())
        val writer = SessionWriter({ update ->
            val label = update(baseState).tabs.single().title
            if (label == "first") {
                started.countDown()
                release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }
            written.add(label)
            true
        }, LONG_DELAY_MILLIS)
        try {
            writer.submit { titled("first") }
            val firstFlush = Thread { writer.flush() }.apply { start() }
            assertTrue(started.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))

            writer.submit { titled("second") }
            assertTrue(writer.hasPending)
            val secondFlush = Thread { writer.flush() }.apply { start() }
            secondFlush.join(BLOCKED_CHECK_MILLIS)
            assertTrue(secondFlush.isAlive)
            assertEquals(emptyList(), written.toList())

            release.countDown()
            secondFlush.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS))
            firstFlush.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS))
            assertFalse(secondFlush.isAlive)
            assertFalse(firstFlush.isAlive)
            assertEquals(listOf("first", "second"), written.toList())
            assertFalse(writer.hasPending)
        } finally {
            release.countDown()
            writer.close()
        }
    }

    @Test
    fun `tab manager flushPendingWrites persists the latest tabs before the delay`() {
        val service = SessionService(null)
        val target = CountingTarget(service)
        val writer = SessionWriter(target::write, LONG_DELAY_MILLIS)
        try {
            val manager = TabManager(service, writer = writer)
            manager.open(FakeUtility("json"), inputText = "{}")
            manager.open(FakeUtility("url"), inputText = "a=b")
            manager.activate(0)
            assertEquals(0, target.completed.get())

            manager.flushPendingWrites()

            assertEquals(1, target.completed.get())
            val stored = service.load().state
            assertEquals(manager.toPersisted(), stored.tabs)
            assertEquals(0, stored.activeTabIndex)
        } finally {
            writer.close()
        }
    }

    @Test
    fun `snapshot runs on the submitting thread and the write runs on the writer thread`() {
        val snapshotOnEdt = AtomicReference<Boolean>()
        val writeThread = AtomicReference<Thread>()
        val written = CountDownLatch(1)
        val writer = SessionWriter({ _ ->
            writeThread.set(Thread.currentThread())
            written.countDown()
            true
        }, SHORT_DELAY_MILLIS)
        try {
            SwingUtilities.invokeAndWait {
                writer.submit {
                    snapshotOnEdt.set(SwingUtilities.isEventDispatchThread())
                    titled("edt")
                }
            }
            assertEquals(true, snapshotOnEdt.get())
            assertTrue(written.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
            val thread = assertNotNull(writeThread.get())
            assertEquals("dev-utils-session-writer", thread.name)
            assertNotEquals(Thread.currentThread(), thread)
        } finally {
            writer.close()
        }
    }

    @Test
    fun `a failing write is logged and the next submit is still written`() {
        val handler = CapturingHandler()
        val logger = Logger.getLogger("com.sk.cryptoutils")
        logger.addHandler(handler)
        val calls = AtomicInteger()
        val written: MutableList<String> = Collections.synchronizedList(ArrayList())
        val writer = SessionWriter({ update ->
            val label = update(baseState).tabs.single().title
            when (calls.incrementAndGet()) {
                1 -> throw IllegalStateException("boom")
                2 -> false
                else -> {
                    written.add(label)
                    true
                }
            }
        }, LONG_DELAY_MILLIS)
        try {
            writer.submit { titled("throws") }
            writer.flush()
            writer.submit { titled("rejected") }
            writer.flush()
            writer.submit { titled("kept") }
            writer.flush()

            assertEquals(3, calls.get())
            assertEquals(listOf("kept"), written.toList())
            val warnings = handler.messages.filter { it.startsWith("component=session-writer") }
            assertEquals(2, warnings.size)
            assertTrue(warnings.any { it.contains("error=java.lang.IllegalStateException") })
            assertTrue(warnings.any { it.contains("outcome=failed") })
            assertTrue(warnings.none { it.contains("boom") })
        } finally {
            logger.removeHandler(handler)
            writer.close()
        }
    }

    @Test
    fun `close flushes once and later submits write immediately on the caller thread`() {
        val written: MutableList<Pair<String, Thread>> = Collections.synchronizedList(ArrayList())
        val writer = SessionWriter({ update ->
            written.add(update(baseState).tabs.single().title to Thread.currentThread())
            true
        }, LONG_DELAY_MILLIS)
        writer.submit { titled("pending") }
        assertTrue(writer.hasPending)

        writer.close()
        writer.close()

        assertTrue(writer.isClosed)
        assertFalse(writer.hasPending)
        assertEquals(listOf("pending"), written.map { it.first })

        writer.submit { titled("after") }

        assertEquals(listOf("pending", "after"), written.map { it.first })
        assertSame(Thread.currentThread(), written.last().second)
    }

    private fun titled(title: String): SessionUpdate =
        { state -> state.copy(tabs = listOf(seededTab.copy(title = title)), activeTabIndex = 0) }

    private fun awaitIdle(writer: SessionWriter, target: CountingTarget) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS)
        while (writer.hasPending || target.completed.get() == 0) {
            check(System.nanoTime() < deadline) { "The session writer did not write in time" }
            Thread.sleep(POLL_MILLIS)
        }
    }

    private companion object {
        const val TAB_COUNT = 50
        const val COALESCE_MILLIS = 250L
        const val SHORT_DELAY_MILLIS = 20L
        const val LONG_DELAY_MILLIS = 60_000L
        const val BLOCKED_CHECK_MILLIS = 150L
        const val TIMEOUT_SECONDS = 10L
        const val POLL_MILLIS = 10L
    }
}
