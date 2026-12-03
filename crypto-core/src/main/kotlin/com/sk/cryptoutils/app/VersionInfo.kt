package com.sk.cryptoutils.app

import java.util.Properties

object VersionInfo {

    private const val VERSION_RESOURCE_PATH = "/version.properties"
    private const val UNRESOLVED_TOKEN_PREFIX = "\${"
    private const val UNKNOWN_VALUE = "unknown"
    private const val FALLBACK_VERSION = "0.0.0"

    private val properties = loadVersionProperties()

    val applicationVersion: String = resolve("version", FALLBACK_VERSION)
    val buildTimestamp: String = resolve("buildTimestamp", UNKNOWN_VALUE)
    val author: String = resolve("author", UNKNOWN_VALUE)
    val repositoryUrl: String = resolve("repositoryUrl", UNKNOWN_VALUE)
    val issuesUrl: String = resolve("issuesUrl", UNKNOWN_VALUE)
    val kotlinVersion: String = resolve("kotlinVersion", UNKNOWN_VALUE)
    val bouncyCastleVersion: String = resolve("bouncyCastleVersion", UNKNOWN_VALUE)
    val nimbusJoseVersion: String = resolve("nimbusJoseVersion", UNKNOWN_VALUE)
    val duckdbVersion: String = resolve("duckdbVersion", UNKNOWN_VALUE)
    val flatlafVersion: String = resolve("flatlafVersion", UNKNOWN_VALUE)
    val jacksonVersion: String = resolve("jacksonVersion", UNKNOWN_VALUE)

    val displayVersion: String
        get() = "v$applicationVersion"

    val javaRuntimeVersion: String
        get() = System.getProperty("java.version", UNKNOWN_VALUE)

    val operatingSystemName: String
        get() = System.getProperty("os.name", UNKNOWN_VALUE)

    val libraryVersions: Map<String, String>
        get() = linkedMapOf(
            "Kotlin" to kotlinVersion,
            "BouncyCastle" to bouncyCastleVersion,
            "Nimbus JOSE+JWT" to nimbusJoseVersion,
            "DuckDB" to duckdbVersion,
            "FlatLaf" to flatlafVersion,
            "Jackson" to jacksonVersion
        )

    private fun loadVersionProperties(): Properties {
        val loaded = Properties()
        VersionInfo::class.java.getResourceAsStream(VERSION_RESOURCE_PATH)?.use { stream ->
            loaded.load(stream)
        }
        return loaded
    }

    private fun resolve(key: String, fallback: String): String {
        val value = properties.getProperty(key)
        if (value.isNullOrBlank() || value.startsWith(UNRESOLVED_TOKEN_PREFIX)) {
            return fallback
        }
        return value
    }
}
