package com.sk.devutils.packaging.model

/** Every Distribution_Artifact format whose version string the [VersionMapper] produces. */
enum class InstallerFormat { MSI, EXE, DMG, PKG, DEB, RPM, ZIP, TAR_GZ }

/** Validates App_Version and maps it to each installer format's accepted version string. */
object VersionMapper {

    /** Windows `ProductVersion` limits for MAJOR, MINOR, and PATCH. */
    const val WINDOWS_MAJOR_LIMIT: Int = 255
    const val WINDOWS_MINOR_LIMIT: Int = 255
    const val WINDOWS_PATCH_LIMIT: Int = 65535

    /** Formats whose version fields accept only the numeric `MAJOR.MINOR.PATCH`. */
    private val NUMERIC_ONLY = setOf(InstallerFormat.MSI, InstallerFormat.EXE, InstallerFormat.DMG, InstallerFormat.PKG)

    /** Linux package formats whose version field forbids `-` (RPM) or reads it as the revision separator (DEB). */
    private val LINUX_PACKAGE = setOf(InstallerFormat.DEB, InstallerFormat.RPM)

    sealed interface Outcome {
        data class Mapped(val version: SemanticVersion, val byFormat: Map<InstallerFormat, String>) : Outcome
        data class Rejected(val reason: VersionRejection, val message: String) : Outcome
    }

    enum class VersionRejection { PATTERN, WINDOWS_LIMIT, MACOS_MAJOR_ZERO }

    /**
     * Rejects [rawVersion] if it fails [SemanticVersion.PATTERN], exceeds a Windows installer limit, or has
     * MAJOR 0 (checked in that order). Otherwise maps it for every [InstallerFormat]:
     * - MSI, EXE, DMG, and PKG get the numeric `MAJOR.MINOR.PATCH`.
     * - DEB and RPM get the numeric part followed by `~` and the pre-release suffix with every `-` inside the
     *   suffix replaced by `.` (`1.0.0-rc.1` → `1.0.0~rc.1`, `1.0.0-alpha-2` → `1.0.0~alpha.2`). RPM forbids `-`
     *   anywhere in `Version` and Debian treats `-` as the revision separator; `~` sorts a pre-release before the
     *   final release in both `rpmvercmp` and `dpkg --compare-versions`. Without a suffix they get `MAJOR.MINOR.PATCH`.
     * - ZIP and TAR_GZ get the full original version including any suffix.
     */
    fun map(rawVersion: String): Outcome {
        val version = SemanticVersion.parse(rawVersion).getOrElse {
            return Outcome.Rejected(VersionRejection.PATTERN, SemanticVersion.patternMessage(rawVersion))
        }

        val exceeded = listOfNotNull(
            limitViolation("MAJOR", version.major, WINDOWS_MAJOR_LIMIT),
            limitViolation("MINOR", version.minor, WINDOWS_MINOR_LIMIT),
            limitViolation("PATCH", version.patch, WINDOWS_PATCH_LIMIT),
        )
        if (exceeded.isNotEmpty()) {
            return Outcome.Rejected(
                VersionRejection.WINDOWS_LIMIT,
                "App_Version '$rawVersion' exceeds the Windows installer version limits: ${exceeded.joinToString("; ")}",
            )
        }

        if (version.major == 0) {
            return Outcome.Rejected(
                VersionRejection.MACOS_MAJOR_ZERO,
                "App_Version '$rawVersion' is not supported: macOS bundle versions require a MAJOR component of at least 1",
            )
        }

        val numeric = version.numericString()
        val full = version.toString()
        val linux = linuxPackageVersion(version)
        val byFormat = InstallerFormat.entries.associateWith {
            when (it) {
                in NUMERIC_ONLY -> numeric
                in LINUX_PACKAGE -> linux
                else -> full
            }
        }
        return Outcome.Mapped(version, byFormat)
    }

    private fun linuxPackageVersion(version: SemanticVersion): String {
        val suffix = version.preRelease ?: return version.numericString()
        return "${version.numericString()}~${suffix.replace('-', '.')}"
    }

    private fun limitViolation(component: String, value: Int, limit: Int): String? =
        if (value > limit) "$component is $value but the limit for $component is $limit" else null
}
