package com.sk.devutils.packaging.model

/** Reads one environment variable, `null` when it is unset. Injectable so tests need no real environment. */
fun interface EnvironmentReader {
    fun read(name: String): String?

    companion object {
        /** The process environment (`System.getenv`). */
        val SYSTEM: EnvironmentReader = EnvironmentReader { System.getenv(it) }

        /** A reader over a fixed map, for tests and tools. */
        fun of(values: Map<String, String>): EnvironmentReader = EnvironmentReader { values[it] }
    }
}

/**
 * The optional Signing_Configuration, read from `DEVUTILS_*` environment variables (Requirement 13).
 *
 * A variable that is unset or blank counts as absent, because GitHub Actions passes an empty string for a secret
 * that does not exist. Signing is off for an operating system until its identity variable is present:
 *
 * - Windows: [WIN_CERT_BASE64] (a Base64 PFX). [WIN_CERT_PASSWORD] is optional (passwordless PFX), and
 *   [WIN_TIMESTAMP_URL] defaults to [DEFAULT_TIMESTAMP_URL].
 * - macOS: [MAC_APP_IDENTITY] (`Developer ID Application: …`). [MAC_INSTALLER_IDENTITY] (`Developer ID
 *   Installer: …`) signs the PKG, [MAC_KEYCHAIN] selects the keychain, and [MAC_NOTARY_APPLE_ID],
 *   [MAC_NOTARY_TEAM_ID], and [MAC_NOTARY_PASSWORD] together turn on notarization.
 * - Linux: no signing.
 *
 * Partial configurations that cannot work are reported by [problems] so the build fails before any tool runs.
 * Nothing here prints a value: [toString] masks every variable, and [redact] removes secret values from tool
 * output. Pure value logic: no Gradle and no I/O.
 */
class SigningConfiguration private constructor(
    /** Windows Authenticode signing, or `null` when off. */
    val windows: WindowsSigning?,
    /** macOS code signing (and optional notarization), or `null` when off. */
    val mac: MacSigning?,
    /** Names of the `DEVUTILS_*` variables that are present (non-blank). */
    val presentVariables: Set<String>,
) {

    /** Windows signing values; [toString] masks them. */
    class WindowsSigning(val certificateBase64: String, val certificatePassword: String, val timestampUrl: String) {
        override fun toString(): String = "WindowsSigning($MASK)"
    }

    /** macOS signing values; [toString] masks them. */
    class MacSigning(
        val appIdentity: String,
        val installerIdentity: String?,
        val keychain: String?,
        val notarization: Notarization?,
    ) {
        override fun toString(): String = "MacSigning($MASK)"
    }

    /** Notarization credentials (Apple ID, team ID, app-specific password); [toString] masks them. */
    class Notarization(val appleId: String, val teamId: String, val password: String) {
        override fun toString(): String = "Notarization($MASK)"
    }

    /** True when signing is on for at least one operating system. */
    val isEnabled: Boolean get() = windows != null || mac != null

    /** True when Distribution_Artifacts built on [os] are signed. */
    fun isEnabledFor(os: OsFamily): Boolean = when (os) {
        OsFamily.WINDOWS -> windows != null
        OsFamily.MACOS -> mac != null
        OsFamily.LINUX -> false
    }

    /**
     * Configuration errors for a build on [os]: variables that are present but cannot take effect because a
     * variable they depend on is missing. Empty when the configuration is usable (including fully absent).
     */
    fun problems(os: OsFamily): List<String> = when (os) {
        OsFamily.WINDOWS -> buildList {
            val dependents = listOf(WIN_CERT_PASSWORD, WIN_TIMESTAMP_URL).filter { it in presentVariables }
            if (WIN_CERT_BASE64 !in presentVariables && dependents.isNotEmpty()) {
                add("${dependents.joinToString(", ")} ${if (dependents.size == 1) "is" else "are"} set but $WIN_CERT_BASE64 is not.")
            }
        }
        OsFamily.MACOS -> buildList {
            val dependents = (listOf(MAC_INSTALLER_IDENTITY, MAC_KEYCHAIN) + NOTARY_VARIABLES).filter { it in presentVariables }
            if (MAC_APP_IDENTITY !in presentVariables && dependents.isNotEmpty()) {
                add("${dependents.joinToString(", ")} ${if (dependents.size == 1) "is" else "are"} set but $MAC_APP_IDENTITY is not.")
            }
            val notary = NOTARY_VARIABLES.filter { it in presentVariables }
            if (notary.isNotEmpty() && notary.size < NOTARY_VARIABLES.size) {
                add("Notarization needs all of ${NOTARY_VARIABLES.joinToString(", ")}; missing: ${(NOTARY_VARIABLES - notary.toSet()).joinToString(", ")}.")
            }
            if (notary.size == NOTARY_VARIABLES.size && MAC_INSTALLER_IDENTITY !in presentVariables) {
                add("Notarization of the PKG needs a signed PKG; set $MAC_INSTALLER_IDENTITY.")
            }
        }
        OsFamily.LINUX -> emptyList()
    }

    /** The secret values present in this configuration, longest first, for [redact]. */
    val secretValues: List<String>
        get() = listOfNotNull(
            windows?.certificateBase64,
            windows?.certificatePassword,
            mac?.notarization?.password,
            mac?.notarization?.appleId,
        ).filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }

    /** [text] with every secret value replaced by [MASK]. */
    fun redact(text: String): String = redact(text, secretValues)

    /**
     * A description without secret values, used as a task input so toggling signing reruns the packaging tasks:
     * on/off per operating system, the timestamp URL, and whether the optional parts are present.
     */
    fun inputFingerprint(): String = buildString {
        append("windows=")
        append(windows?.let { "on,timestamp=${it.timestampUrl}" } ?: "off")
        append(";macos=")
        append(
            mac?.let {
                "on,installer=${it.installerIdentity != null},keychain=${it.keychain != null},notarize=${it.notarization != null}"
            } ?: "off",
        )
        if (problems(OsFamily.WINDOWS).isNotEmpty() || problems(OsFamily.MACOS).isNotEmpty()) append(";invalid")
    }

    /** The one-line notice printed when Distribution_Artifacts built on [os] are unsigned (Requirement 13.2). */
    fun unsignedNotice(os: OsFamily): String = when (os) {
        OsFamily.WINDOWS ->
            "Code signing is off: $WIN_CERT_BASE64 is not set, so the Distribution_Artifacts are unsigned."
        OsFamily.MACOS ->
            "Code signing is off: $MAC_APP_IDENTITY is not set, so the Distribution_Artifacts are unsigned and not notarized."
        OsFamily.LINUX ->
            "Code signing is not supported on Linux, so the Distribution_Artifacts are unsigned."
    }

    /** Lists every variable as `NAME=****` or `NAME=<unset>`; never a value. */
    override fun toString(): String =
        ALL_VARIABLES.joinToString(", ", prefix = "SigningConfiguration(", postfix = ")") { name ->
            "$name=${if (name in presentVariables) MASK else UNSET}"
        }

    companion object {
        const val WIN_CERT_BASE64 = "DEVUTILS_WIN_CERT_BASE64"
        const val WIN_CERT_PASSWORD = "DEVUTILS_WIN_CERT_PASSWORD"
        const val WIN_TIMESTAMP_URL = "DEVUTILS_WIN_TIMESTAMP_URL"
        const val MAC_APP_IDENTITY = "DEVUTILS_MAC_APP_IDENTITY"
        const val MAC_INSTALLER_IDENTITY = "DEVUTILS_MAC_INSTALLER_IDENTITY"
        const val MAC_KEYCHAIN = "DEVUTILS_MAC_KEYCHAIN"
        const val MAC_NOTARY_APPLE_ID = "DEVUTILS_MAC_NOTARY_APPLE_ID"
        const val MAC_NOTARY_TEAM_ID = "DEVUTILS_MAC_NOTARY_TEAM_ID"
        const val MAC_NOTARY_PASSWORD = "DEVUTILS_MAC_NOTARY_PASSWORD"

        /** RFC 3161 timestamp server used when [WIN_TIMESTAMP_URL] is absent. */
        const val DEFAULT_TIMESTAMP_URL = "http://timestamp.digicert.com"

        /** Replacement for a masked or redacted value. */
        const val MASK = "****"
        private const val UNSET = "<unset>"

        val NOTARY_VARIABLES: List<String> = listOf(MAC_NOTARY_APPLE_ID, MAC_NOTARY_TEAM_ID, MAC_NOTARY_PASSWORD)

        val ALL_VARIABLES: List<String> = listOf(
            WIN_CERT_BASE64, WIN_CERT_PASSWORD, WIN_TIMESTAMP_URL,
            MAC_APP_IDENTITY, MAC_INSTALLER_IDENTITY, MAC_KEYCHAIN,
        ) + NOTARY_VARIABLES

        /** Variables whose values are trimmed; passwords keep their exact value. */
        private val PASSWORDS = setOf(WIN_CERT_PASSWORD, MAC_NOTARY_PASSWORD)

        /** Reads the configuration through [environment]; absent or blank variables leave signing off. */
        fun fromEnvironment(environment: EnvironmentReader): SigningConfiguration {
            val values = ALL_VARIABLES.mapNotNull { name ->
                val raw = environment.read(name)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                name to if (name in PASSWORDS) raw else raw.trim()
            }.toMap()

            val windows = values[WIN_CERT_BASE64]?.let { certificate ->
                WindowsSigning(certificate, values[WIN_CERT_PASSWORD].orEmpty(), values[WIN_TIMESTAMP_URL] ?: DEFAULT_TIMESTAMP_URL)
            }
            val notarization = if (NOTARY_VARIABLES.all { it in values }) {
                Notarization(values.getValue(MAC_NOTARY_APPLE_ID), values.getValue(MAC_NOTARY_TEAM_ID), values.getValue(MAC_NOTARY_PASSWORD))
            } else {
                null
            }
            val mac = values[MAC_APP_IDENTITY]?.let { identity ->
                MacSigning(identity, values[MAC_INSTALLER_IDENTITY], values[MAC_KEYCHAIN], notarization)
            }
            return SigningConfiguration(windows, mac, values.keys)
        }

        /** [text] with every non-empty value of [secrets] replaced by [MASK], longest first. */
        fun redact(text: String, secrets: Collection<String>): String =
            secrets.filter { it.isNotEmpty() }.sortedByDescending { it.length }
                .fold(text) { result, secret -> result.replace(secret, MASK) }
    }
}
