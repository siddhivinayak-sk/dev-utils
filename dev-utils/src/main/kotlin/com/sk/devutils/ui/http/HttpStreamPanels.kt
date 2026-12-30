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

class HttpWebSocketPanel(
    workspace: com.sk.devutils.util.http.HttpClientSession? = null,
    variables: () -> Map<String, String> = { workspace?.environments?.activeValues().orEmpty() },
    oauth: ((String, com.sk.cryptoutils.crypto.spi.CancellationToken, Map<String, String>) ->
        (() -> Pair<String, com.sk.devutils.util.http.oauth.OAuthGatewaySession?>))? = null
) : JPanel(BorderLayout()), AutoCloseable {
    private val authorization = HttpStreamAuthorizationPanel(workspace, variables, oauth)
    private var preparation: FlagToken? = null
    private val urlField = JTextField("wss://", 36).apply { name = "http.websocket.url" }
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
    private val sendActions = mutableListOf<JButton>()
    private val logActions = mutableListOf<JButton>()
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
        north.add(authorization, BorderLayout.SOUTH)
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
        refresh()
    }

    private fun current(): WebSocketSession? = session

    private fun button(key: String, icon: String, primary: Boolean = false, action: () -> Unit): JButton =
        ActionButtons.button(key, icon, primary, action).also {
            if (key in setOf("http.stream.sendText", "http.stream.sendHex", "http.stream.ping")) sendActions += it
            if (key in setOf("http.stream.clear", "http.stream.exportJson", "http.stream.exportText")) logActions += it
        }

    private fun connect() {
        val flag = FlagToken()
        val prepare = try {
            authorization.prepare(urlField.text.trim(), parseHeaderMap(headersArea.text), flag)
        } catch (e: IllegalArgumentException) {
            HttpUi.error(this, HttpUi.failureText(e))
            return
        }
        val protocols = subprotocolField.text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val reconnect = reconnectBox.isSelected
        val hook = HttpUi.hook(this)
        session?.abort()
        session = null
        preparation = flag
        connectButton.isEnabled = false
        disconnectButton.isEnabled = true
        HttpUi.background("http-ws-connect") {
            try {
                val (uri, headers) = prepare()
                if (flag.cancelled) return@background
                val config = WebSocketConfig(uri = uri, headers = headers, subprotocols = protocols,
                    hasCredentials = hasCredentials(headers), reconnect = reconnect)
                val created = WebSocketSession(HttpClientCore(HttpClientSettings()), config, hook)
                HttpUi.onEdt { if (flag.cancelled) created.abort() else session = created }
                if (flag.cancelled) { created.abort(); return@background }
                created.connect()
                if (flag.cancelled) created.abort()
            } catch (e: Exception) {
                if (flag.cancelled) HttpUi.onEdt { state.text = Messages.text("http.cancel") }
                else HttpUi.error(this, HttpUi.failureText(e))
            }
            finally {
                HttpUi.onEdt { preparation = null; connectButton.isEnabled = true; disconnectButton.isEnabled = false; refresh() }
            }
        }
    }

    private fun disconnect() {
        preparation?.flag = true
        refresh()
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
        sendActions.forEach { it.isEnabled = active?.state == StreamState.OPEN }
        logActions.forEach { it.isEnabled = (active?.log?.size() ?: 0) > 0 }
        if (active == null) {
            state.text = if (preparation != null) StreamState.CONNECTING.name else StreamState.IDLE.name
            connectButton.isEnabled = preparation == null
            disconnectButton.isEnabled = preparation != null
            return
        }
        state.text = active.state.name
        val text = entryLines(active.log, filterField.text)
        if (text != logArea.text) {
            logArea.text = text
            logArea.caretPosition = logArea.document.length
        }
        val live = preparation != null || active.state == StreamState.OPEN || active.state == StreamState.CONNECTING || active.state == StreamState.CLOSING
        connectButton.isEnabled = !live
        disconnectButton.isEnabled = live
    }

    override fun close() {
        preparation?.flag = true
        timer.stop()
        session?.abort()
    }

    fun refreshWorkspace() = authorization.refresh()

    companion object {
        private const val REFRESH_MS = 500
    }
}

class HttpSsePanel(
    workspace: com.sk.devutils.util.http.HttpClientSession? = null,
    variables: () -> Map<String, String> = { workspace?.environments?.activeValues().orEmpty() },
    oauth: ((String, com.sk.cryptoutils.crypto.spi.CancellationToken, Map<String, String>) ->
        (() -> Pair<String, com.sk.devutils.util.http.oauth.OAuthGatewaySession?>))? = null
) : JPanel(BorderLayout()), AutoCloseable {
    private val authorization = HttpStreamAuthorizationPanel(workspace, variables, oauth)
    private var preparation: FlagToken? = null
    private val urlField = JTextField("https://", 36).apply { name = "http.sse.url" }
    private val lastIdField = JTextField(10)
    private val headersArea = HttpUi.editArea(Messages.text("http.stream.headers"), 3)
    private val logArea = HttpUi.readOnlyArea(Messages.text("http.stream.log"))
    private val filterField = JTextField(12)
    private val state = JLabel(StreamState.IDLE.name)
    private val reconnectBox = JCheckBox(Messages.text("http.stream.reconnect"))
    private val startButton = JButton(Messages.text("http.stream.connect"))
    private val stopButton = JButton(Messages.text("http.stream.disconnect"))
    private var session: SseSession? = null
    private val logActions = mutableListOf<JButton>()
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
            b.name = "http.stream.clear"
            ActionButtons.configure(b, ActionIcons.CLEAR)
            logActions += b
            b.addActionListener {
                session?.clearLog()
                refresh()
            }
        })
        bottom.add(ActionButtons.button("http.stream.exportJson", ActionIcons.EXPORT) { export(StreamExportFormat.JSON) }.also { logActions += it })
        bottom.add(ActionButtons.button("http.stream.exportText", ActionIcons.EXPORT) { export(StreamExportFormat.TEXT) }.also { logActions += it })
        val north = JPanel(BorderLayout())
        north.add(top, BorderLayout.NORTH)
        north.add(HttpUi.scroll(headersArea), BorderLayout.CENTER)
        north.add(authorization, BorderLayout.SOUTH)
        add(north, BorderLayout.NORTH)
        add(HttpUi.scroll(logArea), BorderLayout.CENTER)
        add(bottom, BorderLayout.SOUTH)
        stopButton.isEnabled = false
        startButton.addActionListener { start() }
        stopButton.addActionListener {
            preparation?.flag = true
            session?.stop()
            refresh()
        }
        timer.start()
        refresh()
    }

    private fun start() {
        val flag = FlagToken()
        val prepare = try {
            authorization.prepare(urlField.text.trim(), parseHeaderMap(headersArea.text), flag)
        } catch (e: IllegalArgumentException) {
            HttpUi.error(this, HttpUi.failureText(e))
            return
        }
        val lastId = lastIdField.text.trim()
        val reconnect = reconnectBox.isSelected
        val hook = HttpUi.hook(this)
        session?.stop()
        session = null
        preparation = flag
        startButton.isEnabled = false
        stopButton.isEnabled = true
        HttpUi.background("http-sse-start") {
            try {
                val (uri, headers) = prepare()
                if (flag.cancelled) return@background
                val created = SseSession(HttpClientCore(HttpClientSettings()),
                    SseConfig(uri = uri, headers = headers, hasCredentials = hasCredentials(headers),
                        initialLastEventId = lastId, reconnect = reconnect), hook)
                HttpUi.onEdt { if (flag.cancelled) created.close() else session = created }
                if (flag.cancelled) { created.close(); return@background }
                created.start()
                if (flag.cancelled) created.close()
            } catch (e: Exception) {
                if (flag.cancelled) HttpUi.onEdt { state.text = Messages.text("http.cancel") }
                else HttpUi.error(this, HttpUi.failureText(e))
            } finally {
                HttpUi.onEdt { preparation = null; startButton.isEnabled = true; stopButton.isEnabled = false; refresh() }
            }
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
        logActions.forEach { it.isEnabled = (active?.log?.size() ?: 0) > 0 || active?.nonStream != null }
        if (active == null) {
            state.text = if (preparation != null) StreamState.CONNECTING.name else StreamState.IDLE.name
            startButton.isEnabled = preparation == null
            stopButton.isEnabled = preparation != null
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
        val live = preparation != null || active.state == StreamState.OPEN || active.state == StreamState.CONNECTING
        startButton.isEnabled = !live
        stopButton.isEnabled = live
    }

    override fun close() {
        preparation?.flag = true
        timer.stop()
        session?.close()
    }

    fun refreshWorkspace() = authorization.refresh()

    companion object {
        private const val REFRESH_MS = 500
    }
}
