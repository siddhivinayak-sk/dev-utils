package com.sk.devutils.ui.settings

import com.sk.cryptoutils.app.AppLogger
import java.awt.Desktop
import java.awt.HeadlessException
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException

object AboutLinks {
    private val webSchemes = setOf("http", "https")

    fun toUri(url: String?): URI? {
        val uri = try {
            URI(url?.trim().orEmpty())
        } catch (failure: URISyntaxException) {
            return null
        }
        val isWebAddress = uri.scheme?.lowercase() in webSchemes && !uri.host.isNullOrEmpty()
        return uri.takeIf { isWebAddress }
    }

    fun open(url: String?, browser: (URI) -> Unit = ::browseWithDesktop): Boolean {
        val uri = toUri(url) ?: return false
        return try {
            browser(uri)
            true
        } catch (failure: IOException) {
            warn("open-link", failure)
        } catch (failure: UnsupportedOperationException) {
            warn("open-link", failure)
        } catch (failure: HeadlessException) {
            warn("open-link", failure)
        } catch (failure: SecurityException) {
            warn("open-link", failure)
        }
    }

    fun copy(text: String, clipboard: (String) -> Unit = ::copyToSystemClipboard): Boolean =
        try {
            clipboard(text)
            true
        } catch (failure: HeadlessException) {
            warn("copy-link", failure)
        } catch (failure: IllegalStateException) {
            warn("copy-link", failure)
        } catch (failure: SecurityException) {
            warn("copy-link", failure)
        }

    fun openOrCopy(
        url: String,
        browser: (URI) -> Unit = ::browseWithDesktop,
        clipboard: (String) -> Unit = ::copyToSystemClipboard
    ): Boolean = open(url, browser) || copy(url, clipboard)

    private fun browseWithDesktop(uri: URI) {
        if (!Desktop.isDesktopSupported()) throw UnsupportedOperationException("Desktop is not supported")
        val desktop = Desktop.getDesktop()
        if (!desktop.isSupported(Desktop.Action.BROWSE)) throw UnsupportedOperationException("Browse is not supported")
        desktop.browse(uri)
    }

    private fun copyToSystemClipboard(text: String) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }

    private fun warn(stage: String, failure: Exception): Boolean {
        AppLogger.warn("component=about stage=$stage error=${failure.javaClass.name}")
        return false
    }
}
