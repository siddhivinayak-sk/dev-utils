package com.sk.devutils.ui.dnd

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.ui.error.ErrorNotice
import com.sk.devutils.ui.error.ErrorNoticePanel
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.nio.charset.Charset
import java.util.concurrent.ExecutionException
import javax.swing.JComponent
import javax.swing.SwingWorker

class DropTargetHandler(
    private val component: JComponent,
    private val settings: DropSettings,
    private val sink: DropInputSink,
    private val noticePanel: ErrorNoticePanel,
    private val charset: () -> Charset,
    confirmer: FileLoadConfirmer = DialogFileLoadConfirmer(component)
) : DropTargetAdapter() {
    private val loader = DropLoader(settings, confirmer)
    private var installedTarget: DropTarget? = null
    private var previousTarget: DropTarget? = null
    private var lastDropNotice: ErrorNotice? = null

    val isInstalled: Boolean
        get() = installedTarget != null

    fun install(): DropTargetHandler {
        if (installedTarget != null) return this
        previousTarget = component.dropTarget
        installedTarget = DropTarget(component, DnDConstants.ACTION_COPY, this, true)
        return this
    }

    fun uninstall() {
        installedTarget ?: return
        component.dropTarget = previousTarget
        installedTarget = null
        previousTarget = null
    }

    override fun dragEnter(event: DropTargetDragEvent) {
        event.acceptDrag(DnDConstants.ACTION_COPY)
    }

    override fun dragOver(event: DropTargetDragEvent) {
        event.acceptDrag(DnDConstants.ACTION_COPY)
    }

    override fun drop(event: DropTargetDropEvent) {
        event.acceptDrop(DnDConstants.ACTION_COPY)
        val item = DroppedItemReader.read(event.transferable)
        event.dropComplete(item is DroppedItem.Text || item is DroppedItem.Files)
        process(item)
    }

    fun process(item: DroppedItem) {
        val selectedCharset = charset()
        val worker = object : SwingWorker<DropOutcome, Unit>() {
            override fun doInBackground(): DropOutcome = loader.load(item, selectedCharset)

            override fun done() {
                deliver(outcomeOf(this))
            }
        }
        worker.execute()
    }

    private fun outcomeOf(worker: SwingWorker<DropOutcome, Unit>): DropOutcome = try {
        worker.get()
    } catch (failure: ExecutionException) {
        DropNotices.unreadable(settings.utilityId, null, failure.cause ?: failure)
    } catch (failure: Exception) {
        DropNotices.unreadable(settings.utilityId, null, failure)
    }

    private fun deliver(outcome: DropOutcome) {
        when (outcome) {
            is DropOutcome.TextLoaded -> {
                clearDropNotice()
                sink.onText(outcome.text)
                outcome.report?.let(sink::onReport)
            }
            is DropOutcome.BinaryLoaded -> {
                clearDropNotice()
                sink.onBinary(outcome.bytes, outcome.fileName)
                outcome.report?.let(sink::onReport)
            }
            is DropOutcome.Declined -> Unit
            is DropOutcome.Failed -> {
                AppLogger.warn(outcome.logLine)
                lastDropNotice = outcome.notice
                noticePanel.showNotice(outcome.notice)
            }
        }
    }

    private fun clearDropNotice() {
        val shown = lastDropNotice ?: return
        if (noticePanel.notice === shown) noticePanel.dismiss()
        lastDropNotice = null
    }

    companion object {
        fun install(
            component: JComponent,
            settings: DropSettings,
            sink: DropInputSink,
            noticePanel: ErrorNoticePanel,
            charset: () -> Charset
        ): DropTargetHandler = DropTargetHandler(component, settings, sink, noticePanel, charset).install()
    }
}
