package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.stream.SseConfig
import com.sk.devutils.util.http.stream.SseSession
import com.sk.devutils.util.http.stream.StreamExportFormat
import com.sk.devutils.util.http.stream.StreamLog
import com.sk.devutils.util.http.stream.StreamLogFilter
import com.sk.devutils.util.http.stream.StreamState
import com.sk.devutils.util.http.stream.WebSocketConfig
import com.sk.devutils.util.http.stream.WebSocketSession
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.net.URI
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.Timer

private fun parseHeaderMap(text: String): Map<String, String> {
    val map = LinkedHashMap<String, String>()
    text.lines().map { it.trim() }.filter { it.isNotEmpty() && it.contains(':') }.forEach {
        map[it.substringBefore(':').trim()] = it.substringAfter(':').trim()
    }
    return map
}

private fun hasCredentials(headers: Map<String, String>): Boolean =
    headers.keys.any { it.equals("Authorization", true) || it.equals("Proxy-Authorization", true) }

private fun entryLines(log: StreamLog, filter: String): String =
    log.filter(StreamLogFilter(text = filter)).joinToString("\n") {
        "${java.time.Instant.ofEpochMilli(it.timestampMillis)} ${it.direction.name.lowercase()} ${it.kind.name.lowercase()}" +
            (it.label?.let { l -> " [$l]" } ?: "") + "\n" + it.display()
    }

class HttpWebSocketPanel : JPanel(BorderLayout()), AutoCloseable {
    private val urlField = JTextField("wss://", 36)
    private val subprotocolField = JTextField(12)
    private val headersArea = HttpUi.editArea(Messages.text("http.stream.headers"), 3)
    private val messageArea = HttpUi.editArea(Messages.text("http.stream.message"), 3)
    private val logArea = HttpUi.readOnlyArea(Messages.text("http.stream.log"))
    private val filterField = JTextField(12)
    private val state = JLabel(StreamState.IDLE.name)
    private val reconnectBox = JCheckBox(Messages.text("http.stream.reconnect"))
    private val connectButton = JButton(Messages.text("http.stream.connect"))
    private val disconnectButton = JButton(Messages.text("http.stream.disconnect"))
    private var session: WebSocketSession? = null
    private val timer = Timer(REFRESH_MS) { refresh() }

    init {
        ActionButtons.configure(connectButton, ActionIcons.CONNECT, primary = true)
        ActionButtons.configure(disconnectButton, ActionIcons.DISCONNECT)
        val top = JPanel(WrapLayout(FlowLayout.LEFT))
        top.add(JLabel("URL"))
        top.add(urlField)
        top.add(JLabel(Messages.text("http.stream.subprotocols")))
        top.add(subprotocolField)
        top.add(reconnectBox)
        top.add(connectButton)
        top.add(disconnectButton)
        top.add(state)
        val send = JPanel(WrapLayout(FlowLayout.LEFT))
        send.add(button("http.stream.sendText", ActionIcons.RUN, primary = true) { sendText() })
        send.add(button("http.stream.sendHex", ActionIcons.HEX, primary = true) { sendHex() })
        send.add(button("http.stream.ping", ActionIcons.CONNECT) { current()?.let { s -> guarded { s.sendPing() } } })
        send.add(JLabel(Messages.text("http.stream.filter")))
        send.add(filterField)
        send.add(button("http.stream.clear", ActionIcons.CLEAR) { current()?.log?.clear(); refresh() })
        send.add(button("http.stream.exportJson", ActionIcons.EXPORT) { export(StreamExportFormat.JSON) })
        send.add(button("http.stream.exportText", ActionIcons.EXPORT) { export(StreamExportFormat.TEXT) })
        val north = JPanel(BorderLayout())
        north.add(top, BorderLayout.NORTH)
        north.add(HttpUi.scroll(headersArea), BorderLayout.CENTER)
        val south = JPanel(BorderLayout())
        south.add(send, BorderLayout.NORTH)
        south.add(HttpUi.scroll(messageArea), BorderLayout.CENTER)
        add(north, BorderLayout.NORTH)
        add(HttpUi.scroll(logArea), BorderLayout.CENTER)
        add(south, BorderLayout.SOUTH)
        disconnectButton.isEnabled = false
        connectButton.addActionListener { connect() }
        disconnectButton.addActionListener { disconnect() }
        timer.start()
    }

    private fun current(): WebSocketSession? = session

    private fun button(key: String, icon: String, primary: Boolean = false, action: () -> Unit): JButton =
        ActionButtons.button(key, icon, primary, action)

    private fun connect() {
        val uri = try {
            URI.create(urlField.text.trim())
        } catch (e: IllegalArgumentException) {
            HttpUi.error(this, HttpUi.failureText(e))
            return
        }
        val headers = parseHeaderMap(headersArea.text)
        val protocols = subprotocolField.text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val config = WebSocketConfig(
            uri = uri,
            headers = headers,
            subprotocols = protocols,
            hasCredentials = hasCredentials(headers),
            reconnect = reconnectBox.isSelected
        )
        val created = WebSocketSession(HttpClientCore(HttpClientSettings()), config, HttpUi.hook(this))
        session?.abort()
        session = created
        connectButton.isEnabled = false
        disconnectButton.isEnabled = true
        HttpUi.background("http-ws-connect") {
            try {
                created.connect()
            } catch (e: Exception) {
                HttpUi.error(this, HttpUi.failureText(e))
            }
            HttpUi.onEdt { refresh() }
        }
    }

    private fun disconnect() {
        val active = session ?: return
        HttpUi.background("http-ws-close") {
            active.disconnect()
            HttpUi.onEdt { refresh() }
        }
    }

    private fun sendText() {
        val active = session ?: return
        guarded { active.sendText(messageArea.text) }
    }

    private fun sendHex() {
        val active = session ?: return
        guarded { active.sendBinaryHex(messageArea.text) }
    }

    private fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            HttpUi.error(this, HttpUi.failureText(e))
        }
        refresh()
    }

    private fun export(format: StreamExportFormat) {
        val active = session ?: return
        val name = if (format == StreamExportFormat.JSON) "websocket-log.json" else "websocket-log.txt"
        HttpUi.saveText(this, active.log.export(format, StreamLogFilter(text = filterField.text)), name)
    }

    fun refresh() {
        val active = session
        if (active == null) {
            state.text = StreamState.IDLE.name
            return
        }
        state.text = active.state.name
        val text = entryLines(active.log, filterField.text)
        if (text != logArea.text) {
            logArea.text = text
            logArea.caretPosition = logArea.document.length
        }
        val live = active.state == StreamState.OPEN || active.state == StreamState.CONNECTING || active.state == StreamState.CLOSING
        connectButton.isEnabled = !live
        disconnectButton.isEnabled = live
    }

    override fun close() {
        timer.stop()
        session?.abort()
    }

    companion object {
        private const val REFRESH_MS = 500
    }
}

class HttpSsePanel : JPanel(BorderLayout()), AutoCloseable {
    private val urlField = JTextField("https://", 36)
    private val lastIdField = JTextField(10)
    private val headersArea = HttpUi.editArea(Messages.text("http.stream.headers"), 3)
    private val logArea = HttpUi.readOnlyArea(Messages.text("http.stream.log"))
    private val filterField = JTextField(12)
    private val state = JLabel(StreamState.IDLE.name)
    private val reconnectBox = JCheckBox(Messages.text("http.stream.reconnect"))
    private val startButton = JButton(Messages.text("http.stream.connect"))
    private val stopButton = JButton(Messages.text("http.stream.disconnect"))
    private var session: SseSession? = null
    private val timer = Timer(REFRESH_MS) { refresh() }

    init {
        ActionButtons.configure(startButton, ActionIcons.CONNECT, primary = true)
        ActionButtons.configure(stopButton, ActionIcons.DISCONNECT)
        val top = JPanel(WrapLayout(FlowLayout.LEFT))
        top.add(JLabel("URL"))
        top.add(urlField)
        top.add(JLabel("Last-Event-ID"))
        top.add(lastIdField)
        top.add(reconnectBox)
        top.add(startButton)
        top.add(stopButton)
        top.add(state)
        val bottom = JPanel(WrapLayout(FlowLayout.LEFT))
        bottom.add(JLabel(Messages.text("http.stream.filter")))
        bottom.add(filterField)
        bottom.add(JButton(Messages.text("http.stream.clear")).also { b ->
            ActionButtons.configure(b, ActionIcons.CLEAR)
            b.addActionListener {
                session?.log?.clear()
                refresh()
            }
        })
        bottom.add(ActionButtons.button("http.stream.exportJson", ActionIcons.EXPORT) { export(StreamExportFormat.JSON) })
        bottom.add(ActionButtons.button("http.stream.exportText", ActionIcons.EXPORT) { export(StreamExportFormat.TEXT) })
        val north = JPanel(BorderLayout())
        north.add(top, BorderLayout.NORTH)
        north.add(HttpUi.scroll(headersArea), BorderLayout.CENTER)
        add(north, BorderLayout.NORTH)
        add(HttpUi.scroll(logArea), BorderLayout.CENTER)
        add(bottom, BorderLayout.SOUTH)
        stopButton.isEnabled = false
        startButton.addActionListener { start() }
        stopButton.addActionListener {
            session?.stop()
            refresh()
        }
        timer.start()
    }

    private fun start() {
        val uri = try {
            URI.create(urlField.text.trim())
        } catch (e: IllegalArgumentException) {
            HttpUi.error(this, HttpUi.failureText(e))
            return
        }
        val headers = parseHeaderMap(headersArea.text)
        val config = SseConfig(
            uri = uri,
            headers = headers,
            hasCredentials = hasCredentials(headers),
            initialLastEventId = lastIdField.text.trim(),
            reconnect = reconnectBox.isSelected
        )
        session?.stop()
        val created = SseSession(HttpClientCore(HttpClientSettings()), config, HttpUi.hook(this))
        session = created
        try {
            created.start()
        } catch (e: IllegalStateException) {
            HttpUi.error(this, HttpUi.failureText(e))
        }
        refresh()
    }

    private fun export(format: StreamExportFormat) {
        val active = session ?: return
        val name = if (format == StreamExportFormat.JSON) "sse-log.json" else "sse-log.txt"
        HttpUi.saveText(this, active.log.export(format, StreamLogFilter(text = filterField.text)), name)
    }

    fun refresh() {
        val active = session
        if (active == null) {
            state.text = StreamState.IDLE.name
            return
        }
        state.text = buildString {
            append(active.state.name)
            if (active.lastEventId.isNotEmpty()) append("  id=").append(active.lastEventId)
            active.retryMillis?.let { append("  retry=").append(it).append(" ms") }
            active.failure?.let { append("  ").append(it) }
        }
        val plain = active.nonStream
        val text = if (plain != null) {
            Messages.text("http.stream.nonStream", plain.status) + "\n" + (plain.body.asText() ?: "[binary]")
        } else {
            entryLines(active.log, filterField.text)
        }
        if (text != logArea.text) {
            logArea.text = text
            logArea.caretPosition = logArea.document.length
        }
        val live = active.state == StreamState.OPEN || active.state == StreamState.CONNECTING
        startButton.isEnabled = !live
        stopButton.isEnabled = live
    }

    override fun close() {
        timer.stop()
        session?.close()
    }

    companion object {
        private const val REFRESH_MS = 500
    }
}
