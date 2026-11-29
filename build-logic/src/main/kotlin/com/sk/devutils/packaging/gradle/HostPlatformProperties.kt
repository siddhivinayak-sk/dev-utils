package com.sk.devutils.packaging.gradle

import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory

/**
 * The `os.name` / `os.arch` values from which the packaging tasks detect the Host_Platform.
 *
 * By default they are the JVM system properties of the Gradle daemon. The Gradle properties
 * [OS_NAME_PROPERTY] and [OS_ARCH_PROPERTY] override them, so the functional tests can simulate an unsupported
 * host (`-Pdevutils.packaging.hostOsName=FreeBSD`) without changing `os.name` inside the daemon, which would
 * break Gradle itself. The override only changes what the packaging tasks believe the host to be; `jlink` and
 * `jpackage` still produce output for the real host, so it is meant for tests and diagnostics, not releases.
 */
object HostPlatformProperties {
    const val OS_NAME_PROPERTY = "devutils.packaging.hostOsName"
    const val OS_ARCH_PROPERTY = "devutils.packaging.hostOsArch"

    /** [OS_NAME_PROPERTY] when set, otherwise the `os.name` system property. */
    fun osName(providers: ProviderFactory): Provider<String> =
        providers.gradleProperty(OS_NAME_PROPERTY).orElse(providers.systemProperty("os.name"))

    /** [OS_ARCH_PROPERTY] when set, otherwise the `os.arch` system property. */
    fun osArch(providers: ProviderFactory): Provider<String> =
        providers.gradleProperty(OS_ARCH_PROPERTY).orElse(providers.systemProperty("os.arch"))
}
