package com.sk.devutils.util.http.oauth

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.http.HttpModelJson
import java.awt.BorderLayout
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.OutputStream
import java.io.PrintStream
import java.net.CookieHandler
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.URI
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import javafx.application.Platform
import javafx.concurrent.Worker
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.web.WebEngine
import javafx.scene.web.WebView
import javafx.stage.Stage
import javafx.util.Callback
import javax.swing.JButton
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.system.exitProcess

internal object GatewayLoginBrowser {
    @JvmStatic
    fun main(args: Array<String>) {
        val pipe = System.out
        System.setOut(PrintStream(OutputStream.nullOutputStream()))
        val done = AtomicBoolean()
        fun complete(result: Map<String, Any>) {
            if (!done.compareAndSet(false, true)) return
            pipe.println(HttpModelJson.mapper.writeValueAsString(result))
            pipe.flush()
            exitProcess(0)
        }
        fun fail(error: String, errorType: String = "") =
            complete(mapOf("ok" to false, "error" to error, "errorType" to errorType))
        try {
            require(args.size == 2 || args.size == 4)
            val target = URI.create(args[0])
            val discovery = args.getOrNull(2)?.toBooleanStrict() ?: true
            val cookieTarget = args.getOrNull(3)?.let(URI::create) ?: target
            require(target.scheme.equals("https", true) && target.host != null && target.rawUserInfo == null &&
                target.rawFragment == null && (!discovery || target.rawQuery == null &&
                target.rawPath.endsWith("/.well-known/openid-configuration")))
            require(cookieTarget.scheme.equals("https", true) && cookieTarget.host.equals(target.host, true) &&
                (cookieTarget.port.takeIf { it >= 0 } ?: 443) == (target.port.takeIf { it >= 0 } ?: 443) &&
                cookieTarget.rawUserInfo == null)
            val directory = Path.of(args[1])
            val started = Instant.now()
            val cookies = CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER)
            CookieHandler.setDefault(cookies)
            SwingUtilities.invokeLater {
                try {
                    val bridge = JFXPanel()
                    Platform.setImplicitExit(false)
                    val window = JFrame(Messages.text("http.oauth.managedTitle"))
                    val controls = JPanel(BorderLayout()).apply {
                        add(JLabel(Messages.text("http.oauth.managedInstructions")), BorderLayout.CENTER)
                        add(JButton(Messages.text("http.cancel")).apply {
                            addActionListener { fail("cancelled") }
                        }, BorderLayout.EAST)
                    }
                    window.add(controls, BorderLayout.NORTH)
                    window.add(bridge, BorderLayout.CENTER)
                    window.setSize(1050, 800)
                    window.setLocationByPlatform(true)
                    window.defaultCloseOperation = JFrame.DO_NOTHING_ON_CLOSE
                    window.addWindowListener(object : WindowAdapter() {
                        override fun windowClosing(event: WindowEvent) = fail("cancelled")
                    })
                    Timer(300_000) { fail("gateway_login_timeout") }.apply { isRepeats = false; start() }
                    window.isVisible = true
                    Platform.runLater {
                        try {
                            val popups = mutableListOf<Stage>()
                            var left = false
                            fun capture(required: Boolean) {
                                val captured = cookies.cookieStore.get(cookieTarget).filter { cookie ->
                                    val domain = cookie.domain.orEmpty().removePrefix(".")
                                    (cookieTarget.host.equals(domain, true) ||
                                        cookie.domain?.startsWith(".") == true && cookieTarget.host.endsWith(".$domain", true)) &&
                                        cookie.secure && !cookie.hasExpired() &&
                                        OAuthGatewaySession.matchesPath(cookieTarget.rawPath.ifEmpty { "/" }, cookie.path ?: "/") &&
                                        (!discovery || cookie.name == "_oauth2_proxy" || cookie.name.matches(Regex("_oauth2_proxy_[0-9]+")))
                                }
                                if (captured.isEmpty()) {
                                    if (required) fail("gateway_cookies_missing")
                                    return
                                }
                                val expiry = captured.filter { it.maxAge >= 0 }.minOfOrNull {
                                    started.plusSeconds(it.maxAge).epochSecond
                                }
                                val result = linkedMapOf<String, Any>("ok" to true, "cookies" to captured.map {
                                    mapOf("name" to it.name, "value" to it.value, "path" to (it.path ?: "/"),
                                        "secure" to it.secure)
                                })
                                expiry?.let { result["expiresAt"] = it }
                                complete(result)
                            }
                            fun configure(engine: WebEngine) {
                                engine.userDataDirectory = directory.toFile()
                                engine.isJavaScriptEnabled = true
                                engine.createPopupHandler = Callback {
                                    val view = WebView()
                                    configure(view.engine)
                                    Stage().apply {
                                        scene = Scene(view, 900.0, 750.0)
                                        popups += this
                                        show()
                                    }
                                    view.engine
                                }
                                engine.locationProperty().addListener { _, _, location ->
                                    if (location.isNotEmpty() && location != "about:blank" &&
                                        !location.startsWith("https://", true)) {
                                        engine.loadWorker.cancel()
                                        fail("gateway_browser_failed")
                                    }
                                    val uri = runCatching { URI.create(location) }.getOrNull() ?: return@addListener
                                    if (!sameOrigin(target, uri)) left = true
                                    else if (!discovery && left && !GatewaySessionManager.LOGIN_PATH.containsMatchIn(uri.rawPath.orEmpty())) {
                                        capture(false)
                                    }
                                }
                                engine.loadWorker.stateProperty().addListener { _, _, state ->
                                    if (state == Worker.State.FAILED) fail("gateway_browser_failed")
                                    if (state == Worker.State.SUCCEEDED && sameTarget(target, engine.location)) capture(true)
                                }
                            }
                            val view = WebView()
                            configure(view.engine)
                            bridge.scene = Scene(view)
                            view.engine.load(target.toASCIIString())
                        } catch (failure: RuntimeException) {
                            fail("gateway_browser_failed", failure.javaClass.simpleName)
                        } catch (failure: LinkageError) {
                            fail("gateway_browser_failed", failure.javaClass.simpleName)
                        }
                    }
                } catch (failure: RuntimeException) {
                    fail("gateway_browser_failed", failure.javaClass.simpleName)
                } catch (failure: LinkageError) {
                    fail("gateway_browser_failed", failure.javaClass.simpleName)
                }
            }
        } catch (failure: RuntimeException) {
            fail("gateway_browser_failed", failure.javaClass.simpleName)
        } catch (failure: LinkageError) {
            fail("gateway_browser_failed", failure.javaClass.simpleName)
        }
    }

    private fun sameOrigin(target: URI, uri: URI): Boolean =
        uri.scheme.equals("https", true) && uri.host.equals(target.host, true) &&
            (if (uri.port == -1) 443 else uri.port) == (if (target.port == -1) 443 else target.port)

    private fun sameTarget(target: URI, location: String): Boolean {
        val uri = try {
            URI.create(location)
        } catch (failure: IllegalArgumentException) {
            return false
        }
        return sameOrigin(target, uri) &&
            uri.rawPath == target.rawPath && uri.rawQuery == target.rawQuery && uri.rawFragment == null && uri.rawUserInfo == null
    }
}
