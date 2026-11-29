package com.sk.devutils.ui.settings

import com.sk.devutils.app.McpControlState
import com.sk.devutils.app.McpControlStatus
import com.sk.devutils.app.McpServerController
import com.sk.devutils.i18n.Messages

object McpStatusText {

    fun state(status: McpControlStatus): String {
        val label = Messages.text("mcp.state." + status.state.name)
        val reason = status.reason
        return if (status.state == McpControlState.FAILED && reason != null) {
            Messages.text("mcp.state.failedWithReason", label, reason)
        } else {
            label
        }
    }

    fun transport(status: McpControlStatus): String =
        if (status.transport == McpServerController.TRANSPORT) Messages.text("mcp.transport.sse") else status.transport

    fun binding(status: McpControlStatus): String {
        val key = if (status.loopbackOnly) "mcp.binding.loopback" else "mcp.binding.other"
        return Messages.text(key, status.bindAddress, status.port.toString())
    }

    fun summary(status: McpControlStatus): String = when (status.state) {
        McpControlState.RUNNING -> Messages.text("mcp.summary.running", status.endpointUrl, binding(status))
        else -> Messages.text("mcp.summary.other", state(status), binding(status))
    }
}
