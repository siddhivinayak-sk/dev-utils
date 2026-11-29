package com.sk.devutils.ui.settings

import com.sk.devutils.app.MasterPasswordControl
import com.sk.devutils.app.MasterPasswordOutcome
import com.sk.devutils.app.ProtectionState
import com.sk.devutils.i18n.Messages
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JProgressBar
import javax.swing.SwingUtilities
import javax.swing.UIManager

enum class PasswordRequest { ENABLE, CHANGE, DISABLE }

class NewPasswordEntry(val current: CharArray?, val password: CharArray, val confirmation: CharArray) {
    fun clear() {
        current?.fill(BLANK)
        password.fill(BLANK)
        confirmation.fill(BLANK)
    }

    override fun toString(): String = "NewPasswordEntry"

    private companion object {
        const val BLANK = '\u0000'
    }
}

interface SecurityPrompts {
    fun askNewPassword(parent: Component?, request: PasswordRequest, problem: String?): NewPasswordEntry?

    fun askCurrentPassword(parent: Component?, request: PasswordRequest, problem: String?): CharArray?
}

class SecurityController(
    private val control: MasterPasswordControl?,
    private val prompts: SecurityPrompts = SwingSecurityPrompts(),
    private val eventThread: Executor = Executor { SwingUtilities.invokeLater(it) }
) : AutoCloseable {

    private val listeners = ArrayList<() -> Unit>()
    private val subscription = control?.addStateListener { changed() }
    private var closed = false

    var parent: Component? = null

    var busy: Boolean = false
        private set

    var message: String? = null
        private set

    var failed: Boolean = false
        private set

    val available: Boolean get() = control != null

    val state: ProtectionState? get() = control?.state

    val statusText: String
        get() = when (state) {
            null -> Messages.text("masterPassword.status.unavailable")
            ProtectionState.OFF -> Messages.text("masterPassword.status.off")
            ProtectionState.LOCKED -> Messages.text("masterPassword.status.locked")
            ProtectionState.UNLOCKED -> Messages.text("masterPassword.status.unlocked")
        }

    val canEnable: Boolean get() = !busy && state == ProtectionState.OFF

    val canChange: Boolean get() = !busy && (state == ProtectionState.LOCKED || state == ProtectionState.UNLOCKED)

    val canDisable: Boolean get() = canChange

    val canLock: Boolean get() = !busy && state == ProtectionState.UNLOCKED

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun enable(): CompletableFuture<MasterPasswordOutcome?> {
        val target = control
        if (target == null || !canEnable) return none()
        return askNew(PasswordRequest.ENABLE, null) { entry -> target.enable(entry.password) }
    }

    fun change(): CompletableFuture<MasterPasswordOutcome?> {
        val target = control
        if (target == null || !canChange) return none()
        return askNew(PasswordRequest.CHANGE, null) { entry -> target.change(entry.current ?: CharArray(0), entry.password) }
    }

    fun disable(): CompletableFuture<MasterPasswordOutcome?> {
        val target = control
        if (target == null || !canDisable) return none()
        return askCurrent(PasswordRequest.DISABLE, null) { current -> target.disable(current) }
    }

    fun lockNow(): CompletableFuture<MasterPasswordOutcome?> {
        val target = control
        if (target == null || !canLock) return none()
        return track(STAGE_LOCK, target.lock()) { null }
    }

    override fun close() {
        if (closed) return
        closed = true
        subscription?.close()
        listeners.clear()
    }

    private fun askNew(
        request: PasswordRequest,
        problem: String?,
        action: (NewPasswordEntry) -> CompletableFuture<MasterPasswordOutcome>
    ): CompletableFuture<MasterPasswordOutcome?> {
        val entry = prompts.askNewPassword(parent, request, problem) ?: return none()
        val invalid = when {
            request == PasswordRequest.CHANGE && (entry.current == null || entry.current.isEmpty()) ->
                Messages.text("masterPassword.password.current.empty")
            entry.password.size < MasterPasswordControl.MINIMUM_LENGTH ->
                Messages.text("masterPassword.password.short", MasterPasswordControl.MINIMUM_LENGTH)
            !entry.password.contentEquals(entry.confirmation) -> Messages.text("masterPassword.password.mismatch")
            else -> null
        }
        if (invalid != null) {
            entry.clear()
            return askNew(request, invalid, action)
        }
        entry.confirmation.fill(BLANK)
        return track(request.name, action(entry)) { outcome ->
            if (outcome == MasterPasswordOutcome.WRONG_PASSWORD) askNew(request, message, action) else null
        }
    }

    private fun askCurrent(
        request: PasswordRequest,
        problem: String?,
        action: (CharArray) -> CompletableFuture<MasterPasswordOutcome>
    ): CompletableFuture<MasterPasswordOutcome?> {
        val current = prompts.askCurrentPassword(parent, request, problem) ?: return none()
        if (current.isEmpty()) return askCurrent(request, Messages.text("masterPassword.password.current.empty"), action)
        return track(request.name, action(current)) { outcome ->
            if (outcome == MasterPasswordOutcome.WRONG_PASSWORD) askCurrent(request, message, action) else null
        }
    }

    private fun track(
        stage: String,
        pending: CompletableFuture<MasterPasswordOutcome>,
        retry: (MasterPasswordOutcome) -> CompletableFuture<MasterPasswordOutcome?>?
    ): CompletableFuture<MasterPasswordOutcome?> {
        busy = true
        failed = false
        message = Messages.text("masterPassword.working")
        changed()
        return pending.thenComposeAsync({ outcome ->
            busy = false
            failed = outcome != MasterPasswordOutcome.DONE
            message = messageFor(stage, outcome)
            changed()
            if (closed) CompletableFuture.completedFuture(outcome) else retry(outcome) ?: CompletableFuture.completedFuture(outcome)
        }, eventThread)
    }

    private fun messageFor(stage: String, outcome: MasterPasswordOutcome): String = when (outcome) {
        MasterPasswordOutcome.DONE -> Messages.text("masterPassword.done." + stage.lowercase())
        MasterPasswordOutcome.WRONG_PASSWORD -> Messages.text("masterPassword.password.wrong")
        MasterPasswordOutcome.TOO_SHORT -> Messages.text("masterPassword.password.short", MasterPasswordControl.MINIMUM_LENGTH)
        MasterPasswordOutcome.NOT_ALLOWED -> Messages.text("masterPassword.notAllowed")
        MasterPasswordOutcome.FAILED -> Messages.text("masterPassword.failed")
    }

    private fun none(): CompletableFuture<MasterPasswordOutcome?> = CompletableFuture.completedFuture(null)

    private fun changed() {
        if (closed) return
        listeners.toList().forEach { it() }
    }

    private companion object {
        const val BLANK = '\u0000'
        const val STAGE_LOCK = "LOCK"
    }
}

class SwingSecurityPrompts : SecurityPrompts {

    override fun askNewPassword(parent: Component?, request: PasswordRequest, problem: String?): NewPasswordEntry? {
        val withCurrent = request == PasswordRequest.CHANGE
        val labels = if (withCurrent) listOf(CURRENT, NEW, CONFIRM) else listOf(NEW, CONFIRM)
        val values = PasswordDialogs.ask(parent, title(request), text(request), problem, labels) ?: return null
        return if (withCurrent) NewPasswordEntry(values[0], values[1], values[2]) else NewPasswordEntry(null, values[0], values[1])
    }

    override fun askCurrentPassword(parent: Component?, request: PasswordRequest, problem: String?): CharArray? =
        PasswordDialogs.ask(parent, title(request), text(request), problem, listOf(CURRENT))?.single()

    private fun title(request: PasswordRequest): String =
        Messages.text("masterPassword.dialog." + request.name.lowercase() + ".title")

    private fun text(request: PasswordRequest): String =
        Messages.text("masterPassword.dialog." + request.name.lowercase() + ".message", MasterPasswordControl.MINIMUM_LENGTH)

    private companion object {
        const val CURRENT = "masterPassword.field.current"
        const val NEW = "masterPassword.field.new"
        const val CONFIRM = "masterPassword.field.confirm"
    }
}

class SecurityPanel(val controller: SecurityController) : JPanel(BorderLayout()), AutoCloseable {

    val statusLabel = JLabel(" ")
    val enableButton = JButton(Messages.text("masterPassword.enable"))
    val changeButton = JButton(Messages.text("masterPassword.change"))
    val disableButton = JButton(Messages.text("masterPassword.disable"))
    val lockButton = JButton(Messages.text("masterPassword.lock"))
    val progress = JProgressBar()
    val messageLabel = JLabel(" ")
    private val form = JPanel(GridBagLayout())
    private val defaultForeground = messageLabel.foreground
    private var row = 0

    init {
        controller.parent = this
        form.border = BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING)
        statusLabel.font = statusLabel.font.deriveFont(Font.BOLD)
        statusLabel.accessibleContext.accessibleName = Messages.text("masterPassword.status.accessible")
        progress.isIndeterminate = true
        progress.isVisible = false
        progress.accessibleContext.accessibleName = Messages.text("masterPassword.working")
        messageLabel.accessibleContext.accessibleName = Messages.text("masterPassword.message.accessible")
        enableButton.toolTipText = Messages.text("masterPassword.enable.tooltip")
        changeButton.toolTipText = Messages.text("masterPassword.change.tooltip")
        disableButton.toolTipText = Messages.text("masterPassword.disable.tooltip")
        lockButton.toolTipText = Messages.text("masterPassword.lock.tooltip")
        enableButton.accessibleContext.accessibleName = Messages.text("masterPassword.enable.accessible")
        changeButton.accessibleContext.accessibleName = Messages.text("masterPassword.change.accessible")
        disableButton.accessibleContext.accessibleName = Messages.text("masterPassword.disable.accessible")
        lockButton.accessibleContext.accessibleName = Messages.text("masterPassword.lock")
        section("masterPassword.section")
        line(statusLabel)
        line(JLabel(wrapped(Messages.text(if (controller.available) "masterPassword.description" else "masterPassword.unavailable"))))
        line(enableButton, changeButton, disableButton, lockButton)
        line(progress)
        line(messageLabel)
        val filler = constraints()
        filler.weighty = 1.0
        form.add(JPanel(), filler)
        add(form, BorderLayout.CENTER)
        getAccessibleContext().accessibleName = Messages.text("settings.tab.security")
        enableButton.addActionListener { controller.enable() }
        changeButton.addActionListener { controller.change() }
        disableButton.addActionListener { controller.disable() }
        lockButton.addActionListener { controller.lockNow() }
        controller.addListener(::render)
        render()
    }

    override fun close() = controller.close()

    private fun render() {
        statusLabel.text = controller.statusText
        enableButton.isEnabled = controller.canEnable
        changeButton.isEnabled = controller.canChange
        disableButton.isEnabled = controller.canDisable
        lockButton.isEnabled = controller.canLock
        progress.isVisible = controller.busy
        messageLabel.text = controller.message ?: " "
        messageLabel.foreground = if (controller.failed) errorColor() else defaultForeground
    }

    private fun section(key: String) {
        val label = JLabel(Messages.text(key))
        label.font = label.font.deriveFont(Font.BOLD)
        form.add(label, constraints())
        row++
    }

    private fun line(vararg components: JComponent) {
        val holder = JPanel(FlowLayout(FlowLayout.LEADING, GAP, 0))
        components.forEach { holder.add(it) }
        form.add(holder, constraints())
        row++
    }

    private fun constraints(): GridBagConstraints =
        GridBagConstraints().apply {
            gridx = 0
            gridy = row
            weightx = 1.0
            anchor = GridBagConstraints.LINE_START
            fill = GridBagConstraints.NONE
            insets = Insets(GAP / 2, 0, GAP / 2, GAP)
        }

    private fun wrapped(text: String): String =
        "<html><body style='width: ${TEXT_WIDTH}px'>" +
            text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") +
            "</body></html>"

    private fun errorColor(): Color = UIManager.getColor("Component.error.focusedBorderColor") ?: FALLBACK_ERROR_COLOR

    private companion object {
        const val PADDING = 12
        const val GAP = 8
        const val TEXT_WIDTH = 460
        val FALLBACK_ERROR_COLOR = Color(0xC0, 0x30, 0x30)
    }
}
