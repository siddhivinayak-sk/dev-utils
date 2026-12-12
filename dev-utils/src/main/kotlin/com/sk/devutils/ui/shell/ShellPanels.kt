package com.sk.devutils.ui.shell

import com.sk.cryptoutils.persist.store.NotesRepository
import com.sk.devutils.persist.SessionService
import com.sk.devutils.ui.http.HttpClientPanel
import com.sk.devutils.ui.convert.ColorPanel
import com.sk.devutils.ui.notes.NotesPanel
import com.sk.devutils.ui.pipeline.OutputForwarder
import com.sk.devutils.ui.tab.UtilityPanelFactory
import com.sk.devutils.ui.text.TextSuitePanel
import com.sk.devutils.ui.time.ChronometerPanel
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.HttpClientUtility
import com.sk.devutils.util.http.capture.InterceptionCa
import com.sk.devutils.util.convert.ColorTool
import com.sk.devutils.util.notes.NotesUtility
import com.sk.devutils.util.text.TextActionFavoritesStore
import com.sk.devutils.util.text.TextActionRecentStore
import com.sk.devutils.util.text.TextSuiteSession
import com.sk.devutils.util.text.TextSuiteUtility
import com.sk.devutils.util.time.ChronometerUtility
import javax.swing.JComponent

class ShellPanels(
    private val registry: UtilityRegistry,
    private val forwarder: OutputForwarder,
    private val sessionService: SessionService,
    private val notes: NotesRepository?,
    private val httpSession: HttpClientSession?,
    private val interceptionCa: InterceptionCa? = null
) : UtilityPanelFactory {

    override fun create(utilityId: String): JComponent? =
        when (utilityId) {
            NotesUtility.ID -> notes?.let { NotesPanel(it, registry, forwarder) }
            TextSuiteUtility.ID -> textSuite()
            HttpClientUtility.ID -> httpSession?.let { HttpClientPanel(it, interceptionCa) }
            ChronometerUtility.ID -> ChronometerPanel()
            ColorTool.ID -> ColorPanel()
            else -> null
        }

    private fun textSuite(): JComponent? {
        val utility = registry.find(TextSuiteUtility.ID) as? TextSuiteUtility ?: return null
        return TextSuitePanel(
            TextSuiteSession(utility.catalog()),
            TextActionFavoritesStore(sessionService),
            TextActionRecentStore(sessionService)
        )
    }
}
