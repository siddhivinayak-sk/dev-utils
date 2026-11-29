package com.sk.devutils.persist

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionModelsTest {

    private val policy = SessionPolicy()

    @Test
    fun emptySessionHasSingleEmptyActiveTab() {
        val state = policy.emptySession()
        assertEquals(1, state.tabs.size)
        assertEquals(0, state.activeTabIndex)
        assertEquals(TabContent.Stored(""), state.tabs.single().inputContent)
        assertEquals(SessionPolicy.DEFAULT_EMPTY_TAB_UTILITY_ID, state.tabs.single().utilityId)
        assertEquals("UTF-8", state.tabs.single().charset)
        assertEquals(LineEnding.LF, state.tabs.single().lineEnding)
        assertNull(state.windowBounds)
        assertEquals(PersistedAppearance.EMPTY, state.appearance)
        assertTrue(state.truncatedTabIndices.isEmpty())
    }

    @Test
    fun activeIndexMustSelectAnOpenTab() {
        val state = policy.emptySession()
        assertFailsWith<IllegalArgumentException> { state.copy(activeTabIndex = 1) }
        assertFailsWith<IllegalArgumentException> { state.copy(activeTabIndex = SessionState.NO_ACTIVE_TAB) }
        assertFailsWith<IllegalArgumentException> { state.copy(tabs = emptyList()) }
        val closedAll = state.copy(tabs = emptyList(), activeTabIndex = SessionState.NO_ACTIVE_TAB)
        assertTrue(closedAll.tabs.isEmpty())
    }

    @Test
    fun policyRejectsInvalidLimits() {
        assertFailsWith<IllegalArgumentException> { SessionPolicy(maxTabContentBytes = -1) }
        assertFailsWith<IllegalArgumentException> { SessionPolicy(emptyTabTitle = "") }
        assertFailsWith<IllegalArgumentException> { SessionPolicy(emptyTabTitle = "x".repeat(65)) }
    }

    @Test
    fun appearanceEntriesAreUpdatedImmutably() {
        val original = PersistedAppearance(mapOf("theme" to "dark"))
        val updated = original.with("theme", "light").with("density", "compact")
        assertEquals("dark", original.value("theme"))
        assertEquals("light", updated.value("theme"))
        assertEquals("compact", updated.value("density"))
        assertNull(updated.value("missing"))
    }
}
