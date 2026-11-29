package com.sk.devutils.packaging.model

/** Operating-system family of a [TargetPlatform]. */
enum class OsFamily { WINDOWS, MACOS, LINUX }

/** CPU architecture of a [TargetPlatform]. */
enum class Arch { X64, ARM64 }

/**
 * The supported release targets. [token] is the platform part of every Artifact_Name.
 *
 * Pure value logic: no Gradle and no I/O. Callers pass `System.getProperty("os.name")`
 * and `System.getProperty("os.arch")` into [detect].
 */
enum class TargetPlatform(val token: String, val os: OsFamily, val arch: Arch) {
    WINDOWS_X64("windows-x64", OsFamily.WINDOWS, Arch.X64),
    MACOS_X64("macos-x64", OsFamily.MACOS, Arch.X64),
    MACOS_ARM64("macos-arm64", OsFamily.MACOS, Arch.ARM64),
    LINUX_X64("linux-x64", OsFamily.LINUX, Arch.X64),
    LINUX_ARM64("linux-arm64", OsFamily.LINUX, Arch.ARM64);

    companion object {
        /** Classifier of the DuckDB JDBC Platform_Native_Jar for each target. */
        val duckdbClassifier: Map<TargetPlatform, String> = mapOf(
            WINDOWS_X64 to "windows_amd64",
            MACOS_X64 to "macos_amd64",
            MACOS_ARM64 to "macos_arm64",
            LINUX_X64 to "linux_amd64",
            LINUX_ARM64 to "linux_arm64",
        )

        /**
         * Maps JVM `os.name` / `os.arch` values to a target, or returns `null` when the
         * pair is not a supported target (for example Windows on arm64, or FreeBSD).
         *
         * OS names match case-insensitively: `Windows 11`, `Windows Server 2025` → Windows;
         * `Mac OS X`, `macOS`, `Darwin` → macOS; `Linux` → Linux.
         * Architectures `amd64`/`x86_64` → [Arch.X64] and `aarch64`/`arm64` → [Arch.ARM64].
         */
        fun detect(osName: String, osArch: String): TargetPlatform? {
            val os = osFamilyOf(osName) ?: return null
            val arch = archOf(osArch) ?: return null
            return entries.firstOrNull { it.os == os && it.arch == arch }
        }

        /** Returns the target whose [token] equals [token] exactly, or `null`. */
        fun parse(token: String): TargetPlatform? = entries.firstOrNull { it.token == token }

        /** Error text for an unsupported Host_Platform (Requirement 1.6). */
        fun unsupportedHostMessage(osName: String, osArch: String): String =
            "Unsupported host platform '$osName' / '$osArch'. " +
                "Supported target platforms: ${entries.joinToString(", ") { it.token }}."

        private fun osFamilyOf(osName: String): OsFamily? {
            val name = osName.trim().lowercase()
            return when {
                name.startsWith("windows") -> OsFamily.WINDOWS
                name.startsWith("mac") || name == "darwin" -> OsFamily.MACOS
                name == "linux" -> OsFamily.LINUX
                else -> null
            }
        }

        private fun archOf(osArch: String): Arch? = when (osArch.trim().lowercase()) {
            "amd64", "x86_64" -> Arch.X64
            "aarch64", "arm64" -> Arch.ARM64
            else -> null
        }
    }
}
