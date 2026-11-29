package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.ui.shell.ShellWindow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

class ShutdownCoordinator(
    private val context: DevUtilsContext,
    private val exit: (Int) -> Unit,
    private val persistWaitMillis: Long = HOOK_PERSIST_WAIT_MILLIS
) {

    private val finished = AtomicBoolean(false)
    private val hook = Thread(::onJvmShutdown, HOOK_THREAD_NAME)

    @Volatile
    private var window: ShellWindow? = null

    val isFinished: Boolean get() = finished.get()

    fun attach(shell: ShellWindow) {
        window = shell
        try {
            Runtime.getRuntime().addShutdownHook(hook)
        } catch (alreadyStopping: IllegalStateException) {
            AppLogger.warn("component=bootstrap stage=shutdown-hook error=${alreadyStopping.javaClass.name}")
        }
    }

    fun exitRequested() {
        if (finished.compareAndSet(false, true)) {
            context.close()
            AppLogger.info("component=bootstrap stage=exit code=$EXIT_NORMAL")
            AppLogger.shutdown()
        }
        exit(EXIT_NORMAL)
    }

    private fun onJvmShutdown() {
        if (!finished.compareAndSet(false, true)) return
        AppLogger.info("component=bootstrap stage=shutdown-hook")
        persistOnEventThread()
        context.close()
        AppLogger.shutdown()
    }

    private fun persistOnEventThread() {
        val shell = window ?: return
        val done = CountDownLatch(1)
        try {
            SwingUtilities.invokeLater {
                try {
                    shell.persistSession()
                } finally {
                    done.countDown()
                }
            }
            if (!done.await(persistWaitMillis, TimeUnit.MILLISECONDS)) {
                AppLogger.warn("component=bootstrap stage=shutdown-hook error=persist-timeout")
            }
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (failure: RuntimeException) {
            AppLogger.warn("component=bootstrap stage=shutdown-hook error=${failure.javaClass.name}")
        }
    }

    companion object {
        const val EXIT_NORMAL: Int = 0
        private const val HOOK_THREAD_NAME = "dev-utils-shutdown"
        private const val HOOK_PERSIST_WAIT_MILLIS = 2_000L
    }
}
