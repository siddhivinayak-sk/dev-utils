package com.sk.devutils.ui.time

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.tab.UtilityExampleTarget
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.time.Chronometer
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.SwingConstants
import javax.swing.Timer
import javax.swing.table.AbstractTableModel

class ChronometerPanel(private val chronometer: Chronometer = Chronometer()) :
    JPanel(BorderLayout(8, 8)), AutoCloseable, UtilityExampleTarget {
    val display = JLabel(Chronometer.formatMillis(0), SwingConstants.CENTER)
    val startButton = JButton(text("start"))
    val lapButton = JButton(text("lap"))
    val resetButton = JButton(text("reset"))
    private val tableModel = LapTableModel()
    val lapTable = JTable(tableModel)
    private val timer = Timer(40) { refresh() }

    init {
        ActionButtons.configure(lapButton, ActionIcons.LAP)
        ActionButtons.configure(resetButton, ActionIcons.RESET)
        display.font = display.font.deriveFont(Font.BOLD, display.font.size2D * 2f)
        display.accessibleContext.accessibleName = text("elapsed")
        val buttons = JPanel(FlowLayout(FlowLayout.CENTER))
        buttons.add(startButton)
        buttons.add(lapButton)
        buttons.add(resetButton)
        val header = JPanel(BorderLayout(0, 8))
        header.add(display, BorderLayout.CENTER)
        header.add(buttons, BorderLayout.SOUTH)
        add(header, BorderLayout.NORTH)
        add(JScrollPane(lapTable), BorderLayout.CENTER)
        startButton.addActionListener {
            if (chronometer.running) {
                chronometer.pause()
                timer.stop()
            } else {
                chronometer.start()
                timer.start()
            }
            refresh()
        }
        lapButton.addActionListener {
            chronometer.lap()
            tableModel.fireTableDataChanged()
            refresh()
        }
        resetButton.addActionListener {
            timer.stop()
            chronometer.reset()
            tableModel.fireTableDataChanged()
            refresh()
        }
        refresh()
    }

    private fun refresh() {
        val elapsed = chronometer.elapsedNanos()
        display.text = Chronometer.formatMillis(elapsed / 1_000_000)
        startButton.text = text(if (chronometer.running) "pause" else if (elapsed > 0) "resume" else "start")
        startButton.accessibleContext.accessibleName = startButton.text
        startButton.toolTipText = startButton.text
        ActionButtons.configure(startButton, if (chronometer.running) ActionIcons.PAUSE else ActionIcons.RUN, primary = true)
        lapButton.isEnabled = chronometer.running && chronometer.lapCount < Chronometer.MAX_LAPS
        resetButton.isEnabled = chronometer.running || elapsed > 0 || chronometer.lapCount > 0
    }

    override fun close() {
        timer.stop()
        if (chronometer.running) chronometer.pause()
    }

    override fun loadExample(example: UtilityExample): Boolean {
        val millis = example.input.toLongOrNull() ?: return false
        if (millis !in 0..Long.MAX_VALUE / 1_000_000) return false
        timer.stop()
        chronometer.setElapsedMillis(millis)
        tableModel.fireTableDataChanged()
        refresh()
        return true
    }

    private inner class LapTableModel : AbstractTableModel() {
        override fun getRowCount(): Int = chronometer.lapCount
        override fun getColumnCount(): Int = 3
        override fun getColumnName(column: Int): String = text(listOf("number", "split", "total")[column])
        override fun getValueAt(row: Int, column: Int): Any {
            val lap = chronometer.lapAt(row)
            return when (column) {
                0 -> row + 1
                1 -> Chronometer.formatMillis(lap.splitNanos / 1_000_000)
                else -> Chronometer.formatMillis(lap.totalNanos / 1_000_000)
            }
        }
    }

    private fun text(key: String) = Messages.text("utility.chronometer.$key")
}
