package com.sk.devutils.app

import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.PersistedTab
import com.sk.devutils.persist.RestoreOutcome
import com.sk.devutils.persist.SessionPolicy
import com.sk.devutils.persist.TabContent
import com.sk.devutils.ui.dnd.DropNotices
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DevUtilsBootstrapTest {

    @Test
    fun `fresh assemble wires services and opens one empty tab`() {
        DevUtilsBootstrap(newLocation()).assemble().use { context ->
            assertEquals(RestoreOutcome.FRESH, context.session.outcome)
            assertEquals(27 + 5 + 14 + CryptoUtilityCatalog.tools.size + CryptoUtilityCatalog.standaloneIds.size, context.registry.size)
            assertFalse(context.readOnly)
            assertFalse(context.mcpController.enabled)
            val restore = context.restoreTabs()
            assertEquals(RestoreOutcome.FRESH, restore.outcome)
            assertEquals(listOf(SessionPolicy.DEFAULT_EMPTY_TAB_UTILITY_ID), restore.tabs.map { it.utilityId })
            assertEquals(0, restore.activeIndex)
            assertEquals(emptyList(), context.startupNotices(restore))
        }
    }

    @Test
    fun `saved session restores and reports truncated tabs`() {
        val location = newLocation()
        DevUtilsBootstrap(location).assemble().use { context ->
            val state = context.session.state.copy(
                tabs = listOf(
                    tab("json-format", "Payload", TabContent.Stored("{}")),
                    tab("base64", "Big", TabContent.Truncated(4096))
                ),
                activeTabIndex = 1,
                favorites = listOf("uuid")
            )
            assertTrue(context.sessionService.save(state))
        }
        DevUtilsBootstrap(location).assemble().use { context ->
            assertEquals(RestoreOutcome.RESTORED, context.session.outcome)
            val restore = context.restoreTabs()
            assertEquals(listOf("Payload", "Big"), restore.tabs.map { it.title })
            assertEquals(1, restore.activeIndex)
            assertEquals("{}", restore.tabs.first().inputText)
            assertEquals(listOf("uuid"), context.favoritesStore.favorites())
            val expected = Messages.text("startup.notice.truncated", "Big", DropNotices.formatSize(4096))
            assertEquals(listOf(expected), context.startupNotices(restore))
        }
    }

    @Test
    fun `exit request closes the context once and exits normally`() {
        val context = DevUtilsBootstrap(newLocation()).assemble()
        val exitCodes = CopyOnWriteArrayList<Int>()
        val coordinator = ShutdownCoordinator(context, { exitCodes.add(it) })
        coordinator.exitRequested()
        coordinator.exitRequested()
        assertTrue(context.isClosed)
        assertTrue(coordinator.isFinished)
        assertEquals(listOf(0, 0), exitCodes)
        context.close()
    }

    private fun tab(utilityId: String, title: String, content: TabContent): PersistedTab =
        PersistedTab(utilityId, title, emptyMap(), content, "UTF-8", LineEnding.LF)

    private fun newLocation(): DatabaseLocation =
        StorageDirectory.locationIn(createTempDirectory("dev-utils-bootstrap").resolve("store"))
}
