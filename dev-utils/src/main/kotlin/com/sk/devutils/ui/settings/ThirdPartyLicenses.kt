package com.sk.devutils.ui.settings

import com.sk.cryptoutils.app.AppLogger
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Properties

data class ThirdPartyLibrary(
    val name: String,
    val license: String,
    val url: String,
    val probeClass: String?,
    val coordinates: String?
)

object ThirdPartyLicenses {
    const val RESOURCE_PATH: String = "/about/third-party-licenses.properties"
    private const val PREFIX = "library."
    private const val POM_ROOT = "META-INF/maven/"
    private const val POM_FILE = "/pom.properties"
    private const val VERSION_KEY = "version"

    val libraries: List<ThirdPartyLibrary> by lazy { load() }

    fun load(): List<ThirdPartyLibrary> {
        val stream = ThirdPartyLicenses::class.java.getResourceAsStream(RESOURCE_PATH)
        if (stream == null) {
            AppLogger.warn("Third-party license list $RESOURCE_PATH is not bundled")
            return emptyList()
        }
        return try {
            stream.use { parse(it) }
        } catch (failure: IOException) {
            AppLogger.warn("Third-party license list could not be read")
            emptyList()
        }
    }

    fun parse(stream: InputStream): List<ThirdPartyLibrary> {
        val properties = Properties()
        InputStreamReader(stream, StandardCharsets.UTF_8).use { properties.load(it) }
        return parse(properties)
    }

    fun parse(properties: Properties): List<ThirdPartyLibrary> {
        val indexes = properties.stringPropertyNames()
            .filter { it.startsWith(PREFIX) }
            .mapNotNull { it.removePrefix(PREFIX).substringBefore('.').toIntOrNull() }
            .toSortedSet()
        return indexes.mapNotNull { index ->
            fun value(field: String): String? =
                properties.getProperty("$PREFIX$index.$field")?.trim()?.takeIf { it.isNotEmpty() }
            val name = value("name") ?: return@mapNotNull null
            val license = value("license") ?: return@mapNotNull null
            ThirdPartyLibrary(name, license, value("url").orEmpty(), value("probe"), value("coordinates"))
        }
    }

    fun versionOf(library: ThirdPartyLibrary, loader: ClassLoader = defaultLoader()): String? =
        pomVersion(library.coordinates, loader) ?: packageVersion(library.probeClass, loader)

    fun isPresent(library: ThirdPartyLibrary, loader: ClassLoader = defaultLoader()): Boolean =
        probe(library.probeClass, loader) != null

    private fun pomVersion(coordinates: String?, loader: ClassLoader): String? {
        val group = coordinates?.substringBefore(':', "")?.takeIf { it.isNotBlank() } ?: return null
        val artifact = coordinates.substringAfter(':', "").takeIf { it.isNotBlank() } ?: return null
        val stream = loader.getResourceAsStream("$POM_ROOT$group/$artifact$POM_FILE") ?: return null
        return try {
            stream.use { input ->
                Properties().apply { load(input) }.getProperty(VERSION_KEY)?.trim()?.takeIf { it.isNotEmpty() }
            }
        } catch (failure: IOException) {
            null
        }
    }

    private fun packageVersion(probeClass: String?, loader: ClassLoader): String? =
        probe(probeClass, loader)?.`package`?.implementationVersion?.trim()?.takeIf { it.isNotEmpty() }

    private fun probe(probeClass: String?, loader: ClassLoader): Class<*>? {
        val name = probeClass ?: return null
        return try {
            Class.forName(name, false, loader)
        } catch (missing: ClassNotFoundException) {
            null
        } catch (failure: LinkageError) {
            null
        }
    }

    private fun defaultLoader(): ClassLoader =
        ThirdPartyLicenses::class.java.classLoader ?: ClassLoader.getSystemClassLoader()
}
