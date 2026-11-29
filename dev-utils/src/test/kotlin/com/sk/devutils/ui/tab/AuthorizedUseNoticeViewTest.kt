package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.DismissedNoticeStore
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.Component
import java.awt.Container
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthorizedUseNoticeViewTest {
    private class UpperUtility(id: String, securityTool: Boolean) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = id,
            category = UtilityCategory.SECURITY,
            summary = id,
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = securityTool
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(String(request.input, request.charset).uppercase().toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    @Test
    fun bannerShowsForSecurityToolsAndNeverGatesTheRunAction() {
        val location = StoreTestDatabase.newLocation()
        UtilityExecutor(workerCount = 1).use { executor ->
            StoreTestDatabase.withSession(location) { service ->
                val store = DismissedNoticeStore(service)
                lateinit var view: UtilityTabView
                onEdt {
                    val plain = UtilityTabView(tabFor(UpperUtility("plain", false)), executor, dismissedNotices = store)
                    assertNull(plain.authorizedUseBanner)
                    assertTrue(banners(plain).isEmpty())
                    plain.close()
                    view = UtilityTabView(tabFor(UpperUtility(SECURE_ID, true)), executor, dismissedNotices = store)
                    val banner = assertNotNull(view.authorizedUseBanner)
                    assertTrue(banner.isVisible)
                    assertEquals(listOf<Component>(banner), banners(view))
                    assertEquals(Messages.text("security.notice.authorized"), banner.messageLabel.text)
                    assertEquals(Messages.text("security.notice.accessible"), banner.accessibleContext.accessibleName)
                    assertTrue(banner.dismissButton.isFocusable && banner.dismissButton.isEnabled)
                    assertTrue(view.runAction.isEnabled)
                    assertTrue(view.loadAction.isEnabled)
                    assertTrue(view.inputEditor.textArea.isEditable)
                    assertTrue(view.run())
                }
                awaitIdle { !view.running }
                onEdt {
                    assertEquals("ABC", view.outputEditor.text)
                    val banner = assertNotNull(view.authorizedUseBanner)
                    assertTrue(banner.isVisible)
                    assertTrue(view.runAction.isEnabled)
                    banner.dismissButton.doClick()
                    assertFalse(banner.isVisible)
                    assertTrue(view.runAction.isEnabled)
                    view.close()
                }
                assertTrue(store.isDismissed(SECURE_ID))
            }
            StoreTestDatabase.withSession(location) { service ->
                val store = DismissedNoticeStore(service)
                onEdt {
                    val reopened = UtilityTabView(tabFor(UpperUtility(SECURE_ID, true)), executor, dismissedNotices = store)
                    assertFalse(assertNotNull(reopened.authorizedUseBanner).isVisible)
                    assertTrue(reopened.runAction.isEnabled)
                    reopened.close()
                    val other = UtilityTabView(tabFor(UpperUtility("other-secure", true)), executor, dismissedNotices = store)
                    assertTrue(assertNotNull(other.authorizedUseBanner).isVisible)
                    other.close()
                }
            }
        }
    }

    @Test
    fun bannerDismissesWithoutAStore() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(tabFor(UpperUtility(SECURE_ID, true)), executor)
                val banner = assertNotNull(view.authorizedUseBanner)
                assertTrue(banner.isVisible)
                banner.dismiss()
                banner.dismiss()
                assertFalse(banner.isVisible)
                assertTrue(view.runAction.isEnabled)
                banner.updateUI()
                view.close()
            }
        }
    }

    private fun tabFor(utility: Utility): UtilityTab =
        UtilityTab(1, utility, utility.descriptor.displayName, "abc", emptyMap(), "UTF-8", LineEnding.LF)

    private fun banners(container: Container): List<Component> =
        container.components.flatMap { child ->
            when (child) {
                is AuthorizedUseNoticeBanner -> listOf(child)
                is Container -> banners(child)
                else -> emptyList()
            }
        }

    private fun awaitIdle(done: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (System.nanoTime() < deadline) {
            var finished = false
            onEdt { finished = done() }
            if (finished) return
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError("The operation did not finish")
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

    private companion object {
        const val SECURE_ID = "secure-upper"
        const val WAIT_NANOS = 10_000_000_000L
        const val POLL_MILLIS = 20L
    }
}
