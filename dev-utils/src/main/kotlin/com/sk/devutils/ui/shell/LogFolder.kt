package com.sk.devutils.ui.shell

import com.sk.cryptoutils.app.AppLogger
import java.awt.Desktop
import java.awt.HeadlessException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

object LogFolder {
    fun open(directory: Path, opener: (Path) -> Unit = ::openWithDesktop): Boolean =
        try {
            Files.createDirectories(directory)
            opener(directory)
            true
        } catch (failure: IOException) {
            warn(failure)
        } catch (failure: UnsupportedOperationException) {
            warn(failure)
        } catch (failure: HeadlessException) {
            warn(failure)
        } catch (failure: SecurityException) {
            warn(failure)
        }

    private fun openWithDesktop(directory: Path) {
        if (!Desktop.isDesktopSupported()) throw UnsupportedOperationException("Desktop is not supported")
        val desktop = Desktop.getDesktop()
        if (!desktop.isSupported(Desktop.Action.OPEN)) throw UnsupportedOperationException("Open is not supported")
        desktop.open(directory.toFile())
    }

    private fun warn(failure: Exception): Boolean {
        AppLogger.warn("component=shell stage=open-log-folder error=${failure.javaClass.name}")
        return false
    }
}
