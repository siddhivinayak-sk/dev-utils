package com.sk.devutils.ui.preset

import com.sk.devutils.app.MasterPasswordControl
import com.sk.devutils.app.MasterPasswordOutcome
import com.sk.devutils.app.ProtectionState
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.settings.PasswordDialogs
import java.awt.Component
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import javax.swing.SwingUtilities

interface UnlockPrompts {
    fun askPassword(parent: Component?, problem: String?): CharArray?

    fun inform(parent: Component?, message: String)
}

class UnlockPrompt(
    val control: MasterPasswordControl,
    private val prompts: UnlockPrompts = SwingUnlockPrompts(),
    private val eventThread: Executor = Executor { SwingUtilities.invokeLater(it) }
) : AutoCloseable {

    private var pending: CompletableFuture<Boolean>? = null

    var declined: Boolean = false
        private set

    private val subscription = control.addStateListener { state -> if (state == ProtectionState.UNLOCKED) declined = false }

    fun offer(parent: Component?): CompletableFuture<Boolean> = request(parent, explicit = false)

    fun request(parent: Component?): CompletableFuture<Boolean> = request(parent, explicit = true)

    override fun close() {
        subscription.close()
    }

    private fun request(parent: Component?, explicit: Boolean): CompletableFuture<Boolean> {
        if (control.state != ProtectionState.LOCKED) return CompletableFuture.completedFuture(true)
        pending?.let { return it }
        if (!explicit && declined) return CompletableFuture.completedFuture(false)
        val result = CompletableFuture<Boolean>()
        pending = result
        attempt(parent, null, result)
        return result
    }

    private fun attempt(parent: Component?, problem: String?, result: CompletableFuture<Boolean>) {
        val password = prompts.askPassword(parent, problem)
        if (password == null) {
            declined = true
            finish(result, false)
            return
        }
        if (password.isEmpty()) {
            attempt(parent, Messages.text("masterPassword.password.current.empty"), result)
            return
        }
        control.unlock(password).whenCompleteAsync({ outcome, _ ->
            when (outcome) {
                MasterPasswordOutcome.DONE -> finish(result, true)
                MasterPasswordOutcome.WRONG_PASSWORD -> attempt(parent, Messages.text("masterPassword.password.wrong"), result)
                else -> {
                    finish(result, control.state != ProtectionState.LOCKED)
                    if (control.state == ProtectionState.LOCKED) prompts.inform(parent, Messages.text("masterPassword.unlock.failed"))
                }
            }
        }, eventThread)
    }

    private fun finish(result: CompletableFuture<Boolean>, unlocked: Boolean) {
        if (pending === result) pending = null
        result.complete(unlocked)
    }
}

class SwingUnlockPrompts : UnlockPrompts {

    override fun askPassword(parent: Component?, problem: String?): CharArray? =
        PasswordDialogs.ask(
            parent,
            Messages.text("masterPassword.unlock.title"),
            Messages.text("masterPassword.unlock.message"),
            problem,
            listOf("masterPassword.field.master")
        )?.single()

    override fun inform(parent: Component?, message: String) {
        PasswordDialogs.inform(parent, Messages.text("masterPassword.unlock.title"), message)
    }
}
