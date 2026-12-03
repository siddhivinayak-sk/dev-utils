package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.AppIcons
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.GraphicsEnvironment
import java.lang.reflect.InvocationTargetException
import java.util.Locale
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

internal const val EXIT_USAGE: Int = 64

fun main(args: Array<String>) {
    when (val command = CommandLine.parse(args)) {
        LaunchCommand.PrintVersion -> {
            println(VersionLine.render())
            System.out.flush()
            exitProcess(ShutdownCoordinator.EXIT_NORMAL)
        }
        LaunchCommand.SmokeTest -> {
            StartupProperties.apply()
            exitProcess(SmokeTest.run())
        }
        is LaunchCommand.Invalid -> {
            System.err.println(command.message)
            System.err.flush()
            exitProcess(EXIT_USAGE)
        }
        LaunchCommand.RunGui -> runGui()
    }
}

private fun runGui() {
    StartupProperties.apply()
    val code = DevUtilsLauncher.run(DevUtilsBootstrap())
    if (code != ShutdownCoordinator.EXIT_NORMAL) exitProcess(code)
}

object DevUtilsLauncher {

    fun run(bootstrap: DevUtilsBootstrap, report: (StartupFailure) -> Unit = ::report): Int =
        try {
            bootstrap.start()
            StartupSplash.close()
            ShutdownCoordinator.EXIT_NORMAL
        } catch (failure: Throwable) {
            StartupSplash.close()
            val startup = StartupFailure.of(failure, bootstrap.location)
            if (startup.kind != StartupFailureKind.HEADLESS) {
                AppLogger.error(
                    "component=bootstrap stage=start kind=${startup.kind} error=${StartupFailure.causeChain(failure)}"
                )
            }
            report(startup)
            AppLogger.shutdown()
            startup.exitCode
        }

    fun report(failure: StartupFailure) {
        if (GraphicsEnvironment.isHeadless() || !showDialog(failure)) printToStderr(failure)
    }

    private fun showDialog(failure: StartupFailure): Boolean =
        try {
            val show = {
                AppIcons.install(JOptionPane.getRootFrame())
                DialogSupport.message(
                    null,
                    failure.userMessage,
                    Messages.text("startup.error.title"),
                    JOptionPane.ERROR_MESSAGE
                )
            }
            if (SwingUtilities.isEventDispatchThread()) show() else SwingUtilities.invokeAndWait(Runnable(show))
            true
        } catch (unavailable: InvocationTargetException) {
            false
        } catch (unavailable: RuntimeException) {
            false
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }

    private fun printToStderr(failure: StartupFailure) {
        System.err.println(Messages.text("startup.error.title") + ": " + failure.userMessage)
    }
}

object StartupProperties {

    private const val MAC_SCREEN_MENU_BAR = "apple.laf.useScreenMenuBar"
    private const val MAC_APPLICATION_NAME = "apple.awt.application.name"
    private const val MAC_APPEARANCE = "apple.awt.application.appearance"
    private const val SLF4J_VERBOSITY = "slf4j.internal.verbosity"

    fun apply(osName: String = System.getProperty("os.name").orEmpty()) {
        setDefault(SLF4J_VERBOSITY, "ERROR")
        if (!osName.lowercase(Locale.ROOT).startsWith("mac")) return
        setDefault(MAC_SCREEN_MENU_BAR, "true")
        setDefault(MAC_APPLICATION_NAME, Messages.text("shell.title"))
        setDefault(MAC_APPEARANCE, "system")
    }

    private fun setDefault(key: String, value: String) {
        if (System.getProperty(key) == null) System.setProperty(key, value)
    }
}
