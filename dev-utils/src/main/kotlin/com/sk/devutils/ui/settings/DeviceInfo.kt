package com.sk.devutils.ui.settings

import com.sk.devutils.i18n.Messages
import java.awt.GraphicsEnvironment
import java.lang.management.ManagementFactory
import java.util.Locale
import java.util.TimeZone

object DeviceInfo {
    fun collect(): List<Pair<String, String>> {
        val runtime = Runtime.getRuntime()
        val operatingSystem = ManagementFactory.getOperatingSystemMXBean()
        val extended = operatingSystem as? com.sun.management.OperatingSystemMXBean
        val displays = if (GraphicsEnvironment.isHeadless()) {
            unavailable()
        } else {
            GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.joinToString("; ") { device ->
                val mode = device.displayMode
                "${mode.width} x ${mode.height}"
            }.ifEmpty { unavailable() }
        }
        return listOf(
            row("os", operatingSystem.name),
            row("osVersion", operatingSystem.version),
            row("architecture", operatingSystem.arch),
            row("processors", operatingSystem.availableProcessors.toString()),
            row("memoryTotal", bytes(extended?.totalMemorySize)),
            row("memoryFree", bytes(extended?.freeMemorySize)),
            row("javaVersion", System.getProperty("java.runtime.version")),
            row("javaVendor", System.getProperty("java.vendor")),
            row("heapLimit", bytes(runtime.maxMemory())),
            row("locale", Locale.getDefault().toLanguageTag()),
            row("timezone", TimeZone.getDefault().id),
            row("displays", displays)
        )
    }

    fun bytes(value: Long?): String =
        if (value == null || value < 0) unavailable()
        else Messages.text("device.bytes", "%,d".format(value))

    private fun row(name: String, value: String?): Pair<String, String> =
        Messages.text("device.row.$name") to value?.takeIf { it.isNotBlank() }.orEmpty().ifEmpty { unavailable() }

    private fun unavailable(): String = Messages.text("device.unavailable")
}
