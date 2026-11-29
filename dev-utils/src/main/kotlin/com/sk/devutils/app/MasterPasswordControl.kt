package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretProtectionService
import com.sk.cryptoutils.persist.secret.WrongMasterPasswordException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import javax.swing.SwingUtilities

enum class ProtectionState { OFF, LOCKED, UNLOCKED }

enum class MasterPasswordOutcome { DONE, WRONG_PASSWORD, TOO_SHORT, NOT_ALLOWED, FAILED }

class MasterPasswordControl(
    val protection: SecretProtectionService,
    private val presets: PresetService,
    private val eventThread: Executor = Executor { SwingUtilities.invokeLater(it) }
) {

    private val listeners = CopyOnWriteArrayList<(ProtectionState) -> Unit>()

    @Volatile
    var state: ProtectionState = read()
        private set

    val minimumLength: Int get() = MINIMUM_LENGTH

    fun enable(password: CharArray): CompletableFuture<MasterPasswordOutcome> =
        if (password.size < MINIMUM_LENGTH) rejected(password) else run(STAGE_ENABLE, password) { protection.enable(password) }

    fun change(current: CharArray, next: CharArray): CompletableFuture<MasterPasswordOutcome> =
        if (next.size < MINIMUM_LENGTH) {
            rejected(current, next)
        } else {
            run(STAGE_CHANGE, current, next) { protection.changePassword(current, next) }
        }

    fun disable(current: CharArray): CompletableFuture<MasterPasswordOutcome> =
        run(STAGE_DISABLE, current) { protection.disable(current) }

    fun unlock(password: CharArray): CompletableFuture<MasterPasswordOutcome> =
        run(STAGE_UNLOCK, password) { protection.unlock(password) }

    fun lock(): CompletableFuture<MasterPasswordOutcome> = run(STAGE_LOCK) { protection.lock() }

    fun addStateListener(listener: (ProtectionState) -> Unit): AutoCloseable {
        listeners.add(listener)
        return AutoCloseable { listeners.remove(listener) }
    }

    private fun rejected(vararg secrets: CharArray): CompletableFuture<MasterPasswordOutcome> {
        secrets.forEach { it.fill(BLANK) }
        return CompletableFuture.completedFuture(MasterPasswordOutcome.TOO_SHORT)
    }

    private fun run(stage: String, vararg secrets: CharArray, action: () -> Unit): CompletableFuture<MasterPasswordOutcome> {
        return presets.exclusive { attempt(stage, action) }.handle { outcome, failure ->
            secrets.forEach { it.fill(BLANK) }
            val result = outcome ?: failed(stage, failure)
            AppLogger.info("component=security stage=$stage outcome=${result.name.lowercase()} state=${state.name.lowercase()}")
            publish()
            result
        }
    }

    private fun attempt(stage: String, action: () -> Unit): MasterPasswordOutcome =
        try {
            action()
            MasterPasswordOutcome.DONE
        } catch (failure: WrongMasterPasswordException) {
            MasterPasswordOutcome.WRONG_PASSWORD
        } catch (failure: IllegalArgumentException) {
            MasterPasswordOutcome.TOO_SHORT
        } catch (failure: IllegalStateException) {
            MasterPasswordOutcome.NOT_ALLOWED
        } catch (failure: Exception) {
            failed(stage, failure)
        } finally {
            state = read()
        }

    private fun failed(stage: String, failure: Throwable?): MasterPasswordOutcome {
        val root = if (failure is CompletionException) failure.cause ?: failure else failure
        AppLogger.warn("component=security stage=$stage error=${root?.javaClass?.name}")
        return MasterPasswordOutcome.FAILED
    }

    private fun publish() {
        val current = state
        if (listeners.isEmpty()) return
        try {
            eventThread.execute {
                listeners.forEach { listener ->
                    try {
                        listener(current)
                    } catch (failure: RuntimeException) {
                        AppLogger.warn("component=security stage=state-listener error=${failure.javaClass.name}")
                    }
                }
            }
        } catch (rejected: RejectedExecutionException) {
            AppLogger.warn("component=security stage=state-publish error=${rejected.javaClass.name}")
        }
    }

    private fun read(): ProtectionState = when {
        !protection.enabled -> ProtectionState.OFF
        protection.unlocked -> ProtectionState.UNLOCKED
        else -> ProtectionState.LOCKED
    }

    companion object {
        const val MINIMUM_LENGTH: Int = DbSecretProtectionService.MIN_PASSWORD_LENGTH
        private const val BLANK = '\u0000'
        private const val STAGE_ENABLE = "enable"
        private const val STAGE_CHANGE = "change"
        private const val STAGE_DISABLE = "disable"
        private const val STAGE_UNLOCK = "unlock"
        private const val STAGE_LOCK = "lock"
    }
}
