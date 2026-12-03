package com.sk.devutils.ui.settings

import com.sk.cryptoutils.app.VersionInfo
import com.sk.devutils.ui.shell.ApplicationVersionText
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

data class LibraryRow(val name: String, val version: String?, val license: String, val url: String)

data class AboutInfo(
    val versionLabel: String,
    val buildDate: String?,
    val javaRuntime: String,
    val operatingSystem: String,
    val libraries: List<LibraryRow>,
    val author: String? = null,
    val repositoryUrl: String? = null,
    val issuesUrl: String? = null
)

object AboutInfoFactory {
    private const val UNKNOWN = "unknown"
    private val buildDateFormat: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC)

    fun create(libraries: List<ThirdPartyLibrary> = ThirdPartyLicenses.libraries): AboutInfo =
        AboutInfo(
            versionLabel = ApplicationVersionText.format(VersionInfo.applicationVersion),
            buildDate = buildDate(VersionInfo.buildTimestamp),
            javaRuntime = javaRuntime(
                Runtime.version().toString(),
                System.getProperty("java.vendor"),
                System.getProperty("java.vm.name")
            ),
            operatingSystem = operatingSystem(
                System.getProperty("os.name"),
                System.getProperty("os.version"),
                System.getProperty("os.arch")
            ),
            libraries = libraries.map { library ->
                LibraryRow(library.name, ThirdPartyLicenses.versionOf(library), library.license, library.url)
            },
            author = recordedValue(VersionInfo.author),
            repositoryUrl = recordedValue(VersionInfo.repositoryUrl),
            issuesUrl = recordedValue(VersionInfo.issuesUrl)
        )

    fun recordedValue(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals(UNKNOWN, ignoreCase = true) || trimmed.startsWith("\${")) return null
        return trimmed
    }

    fun buildDate(raw: String?): String? {
        val trimmed = recordedValue(raw) ?: return null
        return try {
            buildDateFormat.format(Instant.parse(trimmed))
        } catch (unparsed: DateTimeParseException) {
            trimmed
        }
    }

    fun javaRuntime(version: String, vendor: String?, vmName: String?): String {
        val details = listOfNotNull(vendor?.trim()?.ifEmpty { null }, vmName?.trim()?.ifEmpty { null })
        return if (details.isEmpty()) version else "$version (${details.joinToString(", ")})"
    }

    fun operatingSystem(name: String?, version: String?, arch: String?): String =
        listOfNotNull(name, version, arch?.let { "($it)" })
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "()" }
            .joinToString(" ")
            .ifEmpty { UNKNOWN }
}
