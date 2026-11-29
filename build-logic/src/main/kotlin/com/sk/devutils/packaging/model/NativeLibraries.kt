package com.sk.devutils.packaging.model

/**
 * Coordinates, JAR layouts, and error messages for the dependencies that carry a Native_Library
 * (DuckDB JDBC and webp-imageio). Pure value logic: no Gradle and no I/O.
 */
object NativeLibraries {

    const val DUCKDB_GROUP = "org.duckdb"
    const val DUCKDB_MODULE = "duckdb_jdbc"
    const val WEBP_IMAGEIO_GROUP = "com.github.usefulness"
    const val WEBP_IMAGEIO_MODULE = "webp-imageio"

    /** `group:module` of the DuckDB JDBC driver. */
    const val DUCKDB_NAME = "$DUCKDB_GROUP:$DUCKDB_MODULE"

    /** `group:module` of webp-imageio. */
    const val WEBP_IMAGEIO_NAME = "$WEBP_IMAGEIO_GROUP:$WEBP_IMAGEIO_MODULE"

    /** True when `group:module` identifies the DuckDB JDBC driver. */
    fun isDuckdb(group: String, module: String): Boolean = group == DUCKDB_GROUP && module == DUCKDB_MODULE

    /** True when `group:module` identifies webp-imageio. */
    fun isWebpImageio(group: String, module: String): Boolean =
        group == WEBP_IMAGEIO_GROUP && module == WEBP_IMAGEIO_MODULE

    /** Dependency notation of the DuckDB Platform_Native_Jar of [platform], e.g. `org.duckdb:duckdb_jdbc:2.0.1.0:windows_amd64`. */
    fun duckdbPlatformNotation(version: String, platform: TargetPlatform): String =
        "$DUCKDB_NAME:$version:${TargetPlatform.duckdbClassifier.getValue(platform)}"

    /**
     * JAR directory that holds the webp-imageio Native_Library of [platform], with a trailing `/`
     * (`native/Windows/x86_64/`, `native/Mac/aarch64/`, `native/Linux/x86_64/`, ...).
     */
    fun webpImageioNativeDirectory(platform: TargetPlatform): String {
        val os = when (platform.os) {
            OsFamily.WINDOWS -> "Windows"
            OsFamily.MACOS -> "Mac"
            OsFamily.LINUX -> "Linux"
        }
        val arch = when (platform.arch) {
            Arch.X64 -> "x86_64"
            Arch.ARM64 -> "aarch64"
        }
        return "native/$os/$arch/"
    }

    /** True when [entryNames] (JAR entry names) contain a file under [webpImageioNativeDirectory] of [platform]. */
    fun hasWebpImageioNative(entryNames: Iterable<String>, platform: TargetPlatform): Boolean {
        val directory = webpImageioNativeDirectory(platform)
        return entryNames.any { it.startsWith(directory) && it.length > directory.length && !it.endsWith("/") }
    }

    /**
     * Error text for a Native_Library dependency that publishes no Native_Library for [platform]
     * (Requirement 8.4): names the dependency, its version, and the Target_Platform, followed by [detail].
     */
    fun missingNativeLibraryMessage(dependency: String, version: String, platform: TargetPlatform, detail: String): String =
        "$dependency $version publishes no Native_Library for target platform ${platform.token}: $detail"

    /** [missingNativeLibraryMessage] for a DuckDB Platform_Native_Jar that did not resolve to exactly one JAR. */
    fun duckdbPlatformJarMissingMessage(version: String, platform: TargetPlatform, resolvedFileCount: Int): String {
        val notation = duckdbPlatformNotation(version, platform)
        val detail = if (resolvedFileCount == 0) {
            "the Platform_Native_Jar '$notation' could not be resolved from the configured repositories."
        } else {
            "the Platform_Native_Jar '$notation' resolved to $resolvedFileCount files instead of one."
        }
        return missingNativeLibraryMessage(DUCKDB_NAME, version, platform, detail)
    }

    /** [missingNativeLibraryMessage] for a webp-imageio JAR without a [webpImageioNativeDirectory] entry. */
    fun webpImageioMissingMessage(version: String, platform: TargetPlatform, jarName: String): String =
        missingNativeLibraryMessage(
            WEBP_IMAGEIO_NAME,
            version,
            platform,
            "'$jarName' has no entry under '${webpImageioNativeDirectory(platform)}'.",
        )

    /**
     * Error text when the DuckDB driver on the runtime class path and the Platform_Native_Jar would differ in
     * version, which would break the class-path parity with the shaded JAR (Requirement 1.5).
     */
    fun duckdbVersionMismatchMessage(resolvedVersions: Collection<String>, platformJarVersion: String): String =
        "runtimeClasspath resolves $DUCKDB_NAME ${resolvedVersions.joinToString(", ")}, but the Platform_Native_Jar " +
            "is requested for duckdbVersion=$platformJarVersion. Align duckdbVersion with the resolved driver version."
}
