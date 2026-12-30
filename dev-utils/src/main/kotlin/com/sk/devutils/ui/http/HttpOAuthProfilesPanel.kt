package com.sk.devutils.ui.http

import com.fasterxml.jackson.databind.node.ObjectNode
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.HttpModelJson
import com.sk.devutils.util.http.HttpOAuthProfile
import com.sk.devutils.util.http.VariableResolver
import com.sk.devutils.util.http.oauth.OAuthGatewaySession
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.FlowLayout
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JList
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.ListSelectionModel

internal class HttpOAuthProfilesPanel(
    private val session: HttpClientSession,
    private val warningDialogs: () -> Boolean,
    private val environmentValues: () -> Map<String, String> = { session.environments.activeValues() },
    private val useProfile: (String) -> Unit = {}
) : JPanel(BorderLayout()), AutoCloseable {
    val navigationPanel = JPanel(BorderLayout()).apply { name = "http.oauth.navigation" }
    private val profiles = DefaultListModel<HttpOAuthProfile>()
    private val choices = JList(profiles).apply {
        name = "http.oauth.profiles"
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        accessibleContext.accessibleName = Messages.text("http.oauth.profiles")
    }
    private val heading = HttpUi.heading()
    private val state = HttpUi.stateLabel("http.oauth.state")
    private val savedSnapshots = mutableMapOf<String, ObjectNode>()
    private val stateTimer = javax.swing.Timer(STATE_POLL_MS) { if (isShowing) updateState() }
    private val editors = linkedMapOf<String, HttpOAuthPanel>()
    private val configurationVersions = mutableMapOf<String, String>()
    private val executionVariables = mutableMapOf<String, Map<String, String>>()
    private val cards = CardLayout()
    private val content = JPanel(cards)
    private val host = JPanel(BorderLayout())
    private val selectedActions = mutableListOf<JButton>()
    private var refreshing = false
    private var shown: HttpOAuthProfile? = null

    init {
        val controls = JPanel(WrapLayout(FlowLayout.LEFT))
        fun action(key: String, icon: String, selected: Boolean = true, work: (HttpOAuthProfile?) -> Unit) {
            val button = HttpUi.iconButton(key, icon) {
                try {
                    work(choices.selectedValue)
                } catch (failure: IllegalArgumentException) {
                    HttpUi.error(this, HttpUi.failureText(failure))
                }
            }
            controls.add(button)
            if (selected) selectedActions += button
        }
        action("http.oauth.profileNew", ActionIcons.ADD, selected = false) {
            create(askName(null) ?: return@action, HttpModelJson.mapper.createObjectNode())
        }
        action("http.oauth.profileSave", ActionIcons.SAVE) { profile -> profile?.let(::persist) }
        action("http.oauth.profileRename", ActionIcons.RENAME) { profile ->
            profile ?: return@action
            val name = askName(profile.name) ?: return@action
            require(session.oauthProfiles.none { it.id != profile.id && it.name == name }) { Messages.text("http.oauth.profileDuplicate") }
            profile.name = name
            heading.text = name
            session.changed()
        }
        action("http.oauth.profileClone", ActionIcons.COPY) { profile ->
            profile ?: return@action
            persist(profile)
            create(askName(Messages.text("http.oauth.profileCloneName", profile.name)) ?: return@action,
                profile.configuration.deepCopy())
        }
        action("http.oauth.profileDelete", ActionIcons.DELETE) { profile ->
            profile ?: return@action
            if (DialogSupport.confirm(this, Messages.text("http.oauth.profileDeleteConfirm", profile.name),
                    Messages.text("http.tab.oauth"), JOptionPane.YES_NO_OPTION,
                    JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return@action
            shown = null
            choices.clearSelection()
            session.oauthProfiles.removeAll { it.id == profile.id }
            session.changed()
        }
        navigationPanel.add(controls, BorderLayout.NORTH)
        navigationPanel.add(JScrollPane(choices), BorderLayout.CENTER)
        val editor = JPanel(BorderLayout())
        editor.add(JPanel(BorderLayout()).apply {
            add(heading, BorderLayout.CENTER)
            add(state, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        editor.add(host, BorderLayout.CENTER)
        content.add(JPanel(), EMPTY)
        content.add(editor, EDITOR)
        add(content, BorderLayout.CENTER)
        choices.addListSelectionListener { if (!it.valueIsAdjusting && !refreshing) showSelected() }
        refresh()
        stateTimer.start()
    }

    private fun askName(initial: String?): String? =
        DialogSupport.input(this, Messages.text("http.oauth.profileName"), Messages.text("http.tab.oauth"), initial)
            ?.trim()?.takeIf { it.isNotEmpty() }

    private fun create(name: String, configuration: ObjectNode) {
        require(session.oauthProfiles.none { it.name == name }) { Messages.text("http.oauth.profileDuplicate") }
        val profile = HttpOAuthProfile(name = name, configuration = configuration)
        session.oauthProfiles += profile
        session.changed()
        refresh()
        choices.setSelectedValue(profile, true)
    }

    private fun editor(profile: HttpOAuthProfile): HttpOAuthPanel = editors.getOrPut(profile.id) {
        HttpOAuthPanel(warningDialogs = warningDialogs, gatewayManager = session.gatewaySessions, variables = {
            executionVariables[profile.id] ?: environmentValues()
        }, tokensCleared = {
            profile.tokens = null
            session.runtimeChanged()
        }, tokenChanged = {
            profile.tokens = it
            editors[profile.id]?.let { panel ->
                profile.tokenEnvironment = referencedVariables(panel.configurationSnapshot().toString(),
                    executionVariables[profile.id] ?: environmentValues())
                profile.tokenConfiguration = tokenConfiguration(panel)
            }
            session.runtimeChanged()
        }) {
            persist(profile)
            useProfile(profile.id)
        }.apply {
            loadConfiguration(profile.configuration)
            configurationVersions[profile.id] = profile.configuration.toString()
            displayTokens(profile.tokens)
            savedSnapshots[profile.id] = edited(profile, this, false)
        }
    }

    private fun edited(profile: HttpOAuthProfile, panel: HttpOAuthPanel, commit: Boolean = true) =
        panel.configurationSnapshot(commit).apply {
            if (path("refreshToken").asText() == profile.tokens?.refreshToken) {
                put("refreshToken", profile.configuration.path("refreshToken").asText())
            }
        }

    private fun persist(profile: HttpOAuthProfile) {
        val panel = editors[profile.id] ?: return
        val edited = edited(profile, panel)
        savedSnapshots[profile.id] = edited
        if (edited == profile.configuration || session.oauthProfiles.none { it.id == profile.id }) return updateState()
        profile.configuration = edited
        configurationVersions[profile.id] = edited.toString()
        session.changed()
        updateState()
    }

    private fun updateState() {
        val profile = shown
        val panel = profile?.let { editors[it.id] }
        HttpUi.showState(state, when {
            panel == null -> HttpUi.SaveState.NONE
            edited(profile, panel, false) == savedSnapshots[profile.id] -> HttpUi.SaveState.SAVED
            else -> HttpUi.SaveState.UNSAVED
        })
    }

    fun commitEdits() = session.oauthProfiles.forEach(::persist)

    private fun showSelected() {
        shown?.let(::persist)
        val profile = choices.selectedValue
        shown = profile
        heading.text = profile?.name.orEmpty()
        host.removeAll()
        profile?.let { host.add(editor(it), BorderLayout.CENTER) }
        cards.show(content, if (profile == null) EMPTY else EDITOR)
        selectedActions.forEach { it.isEnabled = profile != null }
        host.revalidate()
        host.repaint()
        updateState()
    }

    fun refresh() {
        editors.keys.filter { id -> session.oauthProfiles.none { it.id == id } }.forEach {
            editors.remove(it)?.close()
            configurationVersions.remove(it)
            savedSnapshots.remove(it)
        }
        session.oauthProfiles.forEach { profile ->
            editors[profile.id]?.takeIf { configurationVersions[profile.id] != profile.configuration.toString() }?.let {
                it.loadConfiguration(profile.configuration)
                configurationVersions[profile.id] = profile.configuration.toString()
                savedSnapshots[profile.id] = edited(profile, it, false)
            }
            editors[profile.id]?.displayTokens(profile.tokens)
        }
        val id = choices.selectedValue?.id
        refreshing = true
        profiles.clear()
        session.oauthProfiles.forEach(profiles::addElement)
        choices.setSelectedValue(session.oauthProfiles.firstOrNull { it.id == id }, true)
        refreshing = false
        if (shown?.id != choices.selectedValue?.id || shown?.name != heading.text) {
            shown = shown?.takeIf { old -> session.oauthProfiles.any { it.id == old.id } }
            showSelected()
        } else selectedActions.forEach { it.isEnabled = choices.selectedValue != null }
    }

    fun selectProfile(id: String) {
        choices.setSelectedValue(session.oauthProfiles.firstOrNull { it.id == id }, true)
    }

    fun prepare(id: String, cancel: CancellationToken, variables: Map<String, String> = session.environments.activeValues()): () -> Pair<String, OAuthGatewaySession?> {
        val profile = session.oauthProfiles.firstOrNull { it.id == id }
            ?: throw IllegalArgumentException(Messages.text("http.oauth.profileMissing"))
        val panel = editor(profile)
        check(!panel.isAuthorizing) { Messages.text("http.oauth.authorizationBusy") }
        persist(profile)
        panel.displayTokens(profile.tokens)
        executionVariables[id] = variables
        val referenced = referencedVariables(profile.configuration.toString(), variables)
        val gateway: (CancellationToken) -> OAuthGatewaySession?
        val token: () -> String
        try {
            gateway = panel.gatewayPreparation()
            token = panel.tokenProvider(profile.tokens.takeIf {
                profile.tokenEnvironment == referenced && profile.tokenConfiguration == tokenConfiguration(panel)
            }, cancel)
        } catch (failure: Exception) {
            executionVariables.remove(id)
            throw failure
        }
        return {
            try {
                val accessToken = token()
                accessToken to gateway(cancel)
            } finally {
                HttpUi.onEdt { executionVariables.remove(id) }
            }
        }
    }

    override fun close() {
        stateTimer.stop()
        commitEdits()
        editors.values.forEach(HttpOAuthPanel::close)
    }

    private fun tokenConfiguration(panel: HttpOAuthPanel) = panel.configurationSnapshot().apply {
        remove(listOf("redirectPort", "refreshToken"))
    }

    private fun referencedVariables(configuration: String, variables: Map<String, String>): Map<String, String> {
        val names = VariableResolver.references(configuration)
        return variables.filterKeys { it in names }
    }

    private companion object {
        const val EMPTY = "empty"
        const val EDITOR = "editor"
        const val STATE_POLL_MS = 400
    }
}
