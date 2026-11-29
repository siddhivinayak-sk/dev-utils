package com.sk.devutils.app

import com.sk.cryptoutils.app.VersionInfo

object VersionLine {

    private const val UNKNOWN_VALUE = "unknown"
    private const val REPLACEMENT = ' '

    fun render(appVersion: String, runtimeVersion: String, osName: String, osArch: String): String =
        "Dev Utils ${singleLine(appVersion)} (Java ${singleLine(runtimeVersion)}, " +
            "${singleLine(osName)} ${singleLine(osArch)})"

    fun render(): String =
        render(
            appVersion = VersionInfo.applicationVersion,
            runtimeVersion = Runtime.version().toString(),
            osName = System.getProperty("os.name") ?: UNKNOWN_VALUE,
            osArch = System.getProperty("os.arch") ?: UNKNOWN_VALUE
        )

    fun singleLine(value: String): String =
        if (value.none(::breaksLine)) value else String(CharArray(value.length) { index ->
            if (breaksLine(value[index])) REPLACEMENT else value[index]
        })

    private fun breaksLine(char: Char): Boolean =
        Character.isISOControl(char) || char == '\u2028' || char == '\u2029'
}
