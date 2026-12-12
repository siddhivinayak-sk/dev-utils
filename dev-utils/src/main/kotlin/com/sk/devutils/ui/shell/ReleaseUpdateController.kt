package com.sk.devutils.ui.shell

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.app.VersionInfo
import com.sk.devutils.app.ReleaseCheck
import com.sk.devutils.app.ReleaseChecker
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.SessionService
import com.sk.devutils.ui.settings.AboutLinks
import java.awt.Window
import java.sql.SQLException
import java.util.concurrent.ExecutionException
import javax.swing.JCheckBox
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import javax.swing.SwingWorker

internal class ReleaseUpdateController(
    private val owner: Window,
    private val session: SessionService,
    private val checker: ReleaseChecker = ReleaseChecker(VersionInfo.applicationVersion)
) {
    private data class Outcome(val result: ReleaseCheck, val showAutomatic: Boolean)

    private var running = false
    private var manualRequested = false

    fun check(manual: Boolean) {
        require(SwingUtilities.isEventDispatchThread())
        manualRequested = manualRequested || manual
        if (running) return
        running = true
        object : SwingWorker<Outcome, Void>() {
            override fun doInBackground(): Outcome {
                val showAutomatic = try {
                    session.preference(PREFERENCE) != "true"
                } catch (failure: SQLException) {
                    AppLogger.warn("component=updates stage=read-preference error=${failure.javaClass.name}")
                    false
                } catch (failure: IllegalStateException) {
                    AppLogger.warn("component=updates stage=read-preference error=${failure.javaClass.name}")
                    false
                }
                return Outcome(checker.check(), showAutomatic)
            }

            override fun done() {
                running = false
                val manualResult = manualRequested
                manualRequested = false
                if (!owner.isDisplayable) return
                val outcome = try {
                    get()
                } catch (failure: ExecutionException) {
                    val cause = failure.cause ?: failure
                    AppLogger.warn("component=updates stage=check error=${cause.javaClass.name}")
                    if (manualResult) showMessage(Messages.text("update.failed", VersionInfo.applicationVersion), JOptionPane.ERROR_MESSAGE)
                    return
                } catch (failure: InterruptedException) {
                    Thread.currentThread().interrupt()
                    AppLogger.warn("component=updates stage=check error=InterruptedException")
                    if (manualResult) showMessage(Messages.text("update.failed", VersionInfo.applicationVersion), JOptionPane.ERROR_MESSAGE)
                    return
                }
                if (outcome.result.updateAvailable && (manualResult || outcome.showAutomatic)) {
                    showAvailable(outcome.result)
                } else if (manualResult) {
                    showMessage(Messages.text("update.current", outcome.result.current, outcome.result.latest), JOptionPane.INFORMATION_MESSAGE)
                }
            }
        }.execute()
    }

    private fun showAvailable(result: ReleaseCheck) {
        val suppress = JCheckBox(Messages.text("update.suppress"))
        val open = Messages.text("update.open")
        val later = Messages.text("update.later")
        val pane = JOptionPane(
            arrayOf(Messages.text("update.available", result.current, result.latest), suppress),
            JOptionPane.INFORMATION_MESSAGE, JOptionPane.YES_NO_OPTION, null, arrayOf(open, later), later
        )
        DialogSupport.display(pane, owner, Messages.text("update.title"))
        if (suppress.isSelected && !saveSuppression()) {
            showMessage(Messages.text("update.saveFailed"), JOptionPane.ERROR_MESSAGE)
        }
        if (pane.value == open && !AboutLinks.open(result.releaseUrl)) {
            showMessage(Messages.text("update.openFailed", result.releaseUrl), JOptionPane.ERROR_MESSAGE)
        }
    }

    private fun saveSuppression(): Boolean = try {
        session.savePreference(PREFERENCE, "true")
    } catch (failure: SQLException) {
        AppLogger.warn("component=updates stage=save-preference error=${failure.javaClass.name}")
        false
    } catch (failure: IllegalStateException) {
        AppLogger.warn("component=updates stage=save-preference error=${failure.javaClass.name}")
        false
    }

    private fun showMessage(message: String, type: Int) =
        DialogSupport.message(owner, message, Messages.text("update.title"), type)

    companion object {
        private const val PREFERENCE = "updates.suppressAutomaticPopup"
    }
}
