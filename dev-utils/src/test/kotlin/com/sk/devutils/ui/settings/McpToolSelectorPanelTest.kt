package com.sk.devutils.ui.settings

import com.sk.cryptoutils.mcp.McpService
import com.sk.cryptoutils.mcp.McpSettings
import com.sk.devutils.app.McpServerController
import com.sk.devutils.i18n.Messages
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals

class McpToolSelectorPanelTest {

    @Test
    fun `selector panel builds and exposes its accessible name`() {
        val controller = McpServerController(McpService(initialSettings = McpSettings(bindAddress = LOOPBACK, port = 0)))
        try {
            var name: String? = null
            var failure: Throwable? = null
            SwingUtilities.invokeAndWait {
                try {
                    val panel = McpToolSelectorPanel(controller)
                    name = panel.accessibleContext.accessibleName
                    panel.close()
                } catch (error: Throwable) {
                    failure = error
                }
            }
            failure?.let { throw it }
            assertEquals(Messages.text("settings.mcp.selector.title"), name)
        } finally {
            controller.close()
        }
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
    }
}
