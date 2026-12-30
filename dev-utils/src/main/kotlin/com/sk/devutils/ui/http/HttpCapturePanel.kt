package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.capture.BypassList
import com.sk.devutils.util.http.capture.CaExportFormat
import com.sk.devutils.util.http.capture.CaptureProxyConfig
import com.sk.devutils.util.http.capture.CaptureProxyException
import com.sk.devutils.util.http.capture.CaptureProxyServer
import com.sk.devutils.util.http.capture.InterceptionCa
import com.sk.devutils.util.http.capture.InterceptionCaException
import com.sk.devutils.util.http.capture.ProxyCredentials
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.net.InetAddress
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.Timer

class HttpCapturePanel(
    private val session: HttpClientSession,
    private val ca: InterceptionCa?,
    private val onTraffic: () -> Unit
) : JPanel(BorderLayout()), AutoCloseable {

    private val bindField = JTextField(CaptureProxyConfig.DEFAULT_BIND_ADDRESS, 12)
    private val portField = JTextField(CaptureProxyConfig.DEFAULT_PORT.toString(), 6)
    private val interceptBox = JCheckBox(Messages.text("http.capture.intercept"))
    private val legalBox = JCheckBox(Messages.text("http.capture.legalAck"))
    private val userField = JTextField(10)
    private val passwordField = JPasswordField(10)
    private val bypassArea = JTextArea(4, 30)
    private val startButton = JButton(Messages.text("http.capture.start"))
    private val stopButton = JButton(Messages.text("http.capture.stop"))
    private val status = JLabel(Messages.text("http.capture.stopped"))
    private val notes = HttpUi.readOnlyArea(Messages.text("http.capture.notes"), 6)
    private var server: CaptureProxyServer? = null
    private val refreshTimer = Timer(REFRESH_MS) { onTraffic() }

    init {
        ActionButtons.configure(startButton, ActionIcons.RUN, primary = true)
        ActionButtons.configure(stopButton, ActionIcons.CANCEL)
        notes.lineWrap = true
        notes.wrapStyleWord = true
        bypassArea.accessibleContext.accessibleName = Messages.text("http.capture.bypass")
        val warning = JLabel("<html>" + Messages.text("http.capture.warning") + "</html>")
        val legal = JLabel("<html>" + Messages.text("http.capture.legal") + "</html>")
        val form = JPanel()
        form.layout = BoxLayout(form, BoxLayout.Y_AXIS)
        form.add(warning)
        form.add(legal)
        form.add(legalBox)
        form.add(row(JLabel(Messages.text("http.capture.bind")), bindField, JLabel(Messages.text("http.capture.port")), portField))
        form.add(row(JLabel(Messages.text("http.capture.user")), userField, JLabel(Messages.text("http.capture.password")), passwordField))
        form.add(row(interceptBox))
        form.add(row(JLabel(Messages.text("http.capture.bypass")), bypassArea))
        form.add(row(startButton, stopButton, status))
        form.add(row(
            button("http.capture.ca.generate", ActionIcons.KEY) { generateCa() },
            button("http.capture.ca.export", ActionIcons.EXPORT) { exportCa() },
            button("http.capture.ca.regenerate", ActionIcons.REFRESH) { regenerateCa() },
            button("http.capture.ca.delete", ActionIcons.DELETE) { deleteCa() }
        ))
        add(form, BorderLayout.NORTH)
        add(HttpUi.scroll(notes), BorderLayout.CENTER)
        stopButton.isEnabled = false
        startButton.isEnabled = false
        legalBox.addActionListener { startButton.isEnabled = !running && legalBox.isSelected }
        interceptBox.isEnabled = ca != null
        startButton.addActionListener { start() }
        stopButton.addActionListener { stop() }
        showNotes(InterceptionCa.trustInstructions())
        refreshTimer.isRepeats = true
    }

    val running: Boolean get() = server?.isRunning == true

    private fun showNotes(text: String) {
        notes.text = text
        notes.caretPosition = 0
    }

    private fun row(vararg components: java.awt.Component): JPanel {
        val panel = JPanel(WrapLayout(FlowLayout.LEFT))
        components.forEach { panel.add(it) }
        return panel
    }

    private fun button(key: String, icon: String, action: () -> Unit): JButton =
        ActionButtons.button(key, icon, action = action).apply { isEnabled = ca != null }

    private fun start() {
        val port = portField.text.trim().toIntOrNull()
        if (port == null) {
            HttpUi.error(this, Messages.text("http.capture.badPort"))
            return
        }
        val bind = bindField.text.trim()
        val loopback = runCatching { InetAddress.getByName(bind).isLoopbackAddress }.getOrDefault(false)
        var nonLoopbackConfirmed = false
        if (!loopback) {
            nonLoopbackConfirmed = HttpUi.confirmBlocking(this, Messages.text("http.capture.nonLoopback", bind), Messages.text("http.warning.title"))
            if (!nonLoopbackConfirmed) return
        }
        var interceptionConfirmed = false
        if (interceptBox.isSelected) {
            interceptionConfirmed = HttpUi.confirmBlocking(this, Messages.text("http.capture.interceptConfirm"), Messages.text("http.warning.title"))
            if (!interceptionConfirmed) return
        }
        val credentials = userField.text.trim().takeIf { it.isNotEmpty() }?.let { ProxyCredentials(it, passwordField.password) }
        try {
            val config = CaptureProxyConfig(
                bindAddress = bind,
                port = port,
                interceptHttps = interceptBox.isSelected,
                bypass = BypassList(bypassArea.text.lines().map { it.trim() }.filter { it.isNotEmpty() }),
                recordWebSocketFrames = true,
                credentials = credentials,
                nonLoopbackConfirmed = nonLoopbackConfirmed,
                interceptionConfirmed = interceptionConfirmed,
                legalNoticeAcknowledged = legalBox.isSelected
            )
            val created = CaptureProxyServer(config, ca, session.traffic.store)
            val bound = created.start()
            server = created
            status.text = Messages.text("http.capture.running", created.proxyAddress() ?: bound.toString())
            startButton.isEnabled = false
            stopButton.isEnabled = true
            refreshTimer.start()
        } catch (e: CaptureProxyException) {
            HttpUi.error(this, e.message.orEmpty())
        } catch (e: IllegalArgumentException) {
            HttpUi.error(this, HttpUi.failureText(e))
        }
    }

    fun stop() {
        server?.stop()
        server = null
        refreshTimer.stop()
        status.text = Messages.text("http.capture.stopped")
        startButton.isEnabled = legalBox.isSelected
        stopButton.isEnabled = false
        onTraffic()
    }

    private fun generateCa() {
        val authority = ca ?: return noCa()
        if (!HttpUi.confirmBlocking(this, Messages.text("http.capture.ca.generateConfirm"), Messages.text("http.warning.title"))) return
        runCa { authority.generate(true) }
    }

    private fun regenerateCa() {
        val authority = ca ?: return noCa()
        if (!HttpUi.confirmBlocking(this, Messages.text("http.capture.ca.regenerateConfirm"), Messages.text("http.warning.title"))) return
        runCa { authority.regenerate(true) }
    }

    private fun deleteCa() {
        val authority = ca ?: return noCa()
        if (!HttpUi.confirmBlocking(this, Messages.text("http.capture.ca.deleteConfirm"), Messages.text("http.warning.title"))) return
        runCa {
            authority.delete(true)
            showNotes(InterceptionCa.removalInstructions())
        }
    }

    private fun exportCa() {
        val authority = ca ?: return noCa()
        val path = HttpUi.chooseSave(this, "devutils-interception-ca.pem") ?: return
        runCa {
            authority.exportCertificate(path, CaExportFormat.PEM)
            showNotes(InterceptionCa.trustInstructions())
        }
    }

    private fun runCa(block: () -> Unit) {
        try {
            block()
            if (!running) status.text = Messages.text("http.capture.ca.done")
        } catch (e: InterceptionCaException) {
            HttpUi.error(this, e.message.orEmpty())
        } catch (e: java.io.IOException) {
            HttpUi.error(this, HttpUi.failureText(e))
        }
    }

    private fun noCa() = HttpUi.error(this, Messages.text("http.capture.ca.unavailable"))

    override fun close() {
        stop()
    }

    companion object {
        private const val REFRESH_MS = 1000
    }
}
