package com.sk.devutils.ui.http

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.HttpOAuthProfile
import com.sk.devutils.util.http.VariableResolver
import com.sk.devutils.util.http.oauth.OAuthGatewaySession
import java.awt.FlowLayout
import java.net.URI
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPasswordField

internal class HttpStreamAuthorizationPanel(
    private val workspace: HttpClientSession?,
    private val variables: () -> Map<String, String>,
    private val oauth: ((String, CancellationToken, Map<String, String>) -> (() -> Pair<String, OAuthGatewaySession?>))?
) : JPanel(FlowLayout(FlowLayout.LEFT)) {
    private enum class Auth { NONE, BEARER, OAUTH2 }
    private val type = JComboBox(Auth.entries.toTypedArray())
    private val bearer = JPasswordField(20)
    private val profiles = JComboBox<HttpOAuthProfile>().apply { name = "http.stream.oauthProfile" }
    private var selectedProfileId: String? = null
    private var refreshing = false

    init {
        add(JLabel(Messages.text("http.request.auth")))
        HttpUi.choiceLabels(type, "auth")
        add(type)
        add(bearer)
        add(profiles)
        HttpUi.emptyChoice(profiles, "http.oauth.none")
        profiles.addActionListener {
            if (!refreshing) selectedProfileId = (profiles.selectedItem as? HttpOAuthProfile)?.id ?: selectedProfileId
        }
        type.addActionListener { updateFields() }
        refresh()
    }

    fun refresh() {
        refreshing = true
        profiles.removeAllItems()
        workspace?.oauthProfiles?.forEach(profiles::addItem)
        profiles.selectedItem = if (selectedProfileId == null) workspace?.oauthProfiles?.firstOrNull()
            else workspace?.oauthProfiles?.firstOrNull { it.id == selectedProfileId }
        if (selectedProfileId == null) selectedProfileId = (profiles.selectedItem as? HttpOAuthProfile)?.id
        refreshing = false
        profiles.isEnabled = profiles.itemCount > 0
        updateFields()
    }

    private fun updateFields() {
        bearer.isVisible = type.selectedItem == Auth.BEARER
        profiles.isVisible = type.selectedItem == Auth.OAUTH2
    }

    fun prepare(url: String, headers: Map<String, String>, cancel: CancellationToken): () -> Pair<URI, Map<String, String>> {
        val values = variables().toMap()
        fun resolve(value: String): String {
            val missing = VariableResolver.references(value).filter { it !in values }
            require(missing.isEmpty()) { Messages.text("http.unresolved", missing.joinToString(", ")) }
            return VariableResolver.resolve(value, values)
        }
        val uri = URI.create(resolve(url))
        val resolved = headers.mapValues { resolve(it.value) }
        val selected = type.selectedItem as Auth
        val token = if (selected == Auth.BEARER) resolve(String(bearer.password)) else ""
        val acquire = if (selected == Auth.OAUTH2) {
            val profile = profiles.selectedItem as? HttpOAuthProfile
                ?: throw IllegalArgumentException(Messages.text("http.oauth.profileMissing"))
            requireNotNull(oauth) { Messages.text("http.oauth.profileMissing") }(profile.id, cancel, values)
        } else null
        return {
            check(!cancel.cancelled) { Messages.text("http.cancel") }
            val ready = LinkedHashMap(resolved)
            if (selected == Auth.BEARER) ready["Authorization"] = "Bearer $token"
            acquire?.invoke()?.let { (accessToken, session) ->
                ready["Authorization"] = "Bearer $accessToken"
                val httpUri = if (uri.scheme.equals("wss", true)) URI.create("https:" + uri.toString().substringAfter(':')) else uri
                if (session?.appliesTo(httpUri) == true) ready["Cookie"] = session.headerFor(httpUri)
            }
            uri to ready
        }
    }
}
