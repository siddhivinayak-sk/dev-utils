package com.sk.devutils.ui.time

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.util.spi.PreviewModel
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSlider
import javax.swing.JTextField

internal class TimeZoneTimelinePanel(private val model: PreviewModel.TimeZoneTimeline) : JPanel(BorderLayout()) {
    internal val sliders = linkedMapOf<ZoneId, JSlider>()
    internal val fields = linkedMapOf<ZoneId, JTextField>()
    internal val status = JLabel()
    internal val reset = JButton(text("reset"))
    internal var instant: Instant = model.instant
        private set
    private var updating = false

    init {
        ActionButtons.configure(reset, ActionIcons.RESET)
        val rows = JPanel().apply { layout = BoxLayout(this, BoxLayout.Y_AXIS) }
        model.zones.forEach { zone ->
            val slider = JSlider(0, MINUTES_PER_DAY - 1).apply {
                accessibleContext.accessibleName = text("slider.accessible", zone.id)
            }
            val field = JTextField().apply {
                isEditable = false
                accessibleContext.accessibleName = text("field.accessible", zone.id)
            }
            sliders[zone] = slider
            fields[zone] = field
            rows.add(JPanel(BorderLayout()).apply {
                add(JLabel(zone.id), BorderLayout.NORTH)
                add(slider, BorderLayout.CENTER)
                add(field, BorderLayout.SOUTH)
            })
            slider.addChangeListener {
                if (!updating) select(zone, slider.value)
            }
        }
        reset.addActionListener {
            instant = model.instant
            refresh()
            status.text = text("hint")
        }
        val header = JPanel(FlowLayout(FlowLayout.LEADING)).apply {
            add(reset)
            add(status)
        }
        add(header, BorderLayout.NORTH)
        add(JScrollPane(rows), BorderLayout.CENTER)
        status.text = text("hint")
        refresh()
    }

    private fun select(zone: ZoneId, minute: Int) {
        try {
            val current = instant.atZone(zone)
            val local = current.toLocalDateTime().withHour(minute / 60).withMinute(minute % 60)
            val offsets = zone.rules.getValidOffsets(local)
            val selected = ZonedDateTime.ofLocal(local, zone, current.offset)
            val candidate = selected.toInstant()
            model.zones.forEach { candidate.atZone(it) }
            instant = candidate
            refresh()
            status.text = when {
                offsets.isEmpty() -> text("gap", zone.id, FORMAT.format(selected))
                offsets.size > 1 -> text("overlap", zone.id, FORMAT.format(selected))
                else -> text("hint")
            }
        } catch (failure: DateTimeException) {
            refresh()
            status.text = text("range")
        } catch (failure: ArithmeticException) {
            refresh()
            status.text = text("range")
        }
    }

    private fun refresh() {
        updating = true
        try {
            model.zones.forEach { zone ->
                val value = instant.atZone(zone)
                sliders.getValue(zone).value = value.hour * 60 + value.minute
                fields.getValue(zone).text = FORMAT.format(value)
            }
        } finally {
            updating = false
        }
    }

    companion object {
        private const val MINUTES_PER_DAY = 24 * 60
        private val FORMAT = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        private fun text(key: String, vararg args: String) = Messages.text("utility.timestamp.timeline.$key", *args)
    }
}
