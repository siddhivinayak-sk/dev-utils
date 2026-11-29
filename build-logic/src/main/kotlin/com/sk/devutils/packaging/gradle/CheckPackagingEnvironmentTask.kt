package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.InstallerFormat
import org.gradle.api.tasks.Nested
import org.gradle.work.DisableCachingByDefault

/**
 * `checkPackagingEnvironment`: runs the shared packaging checks (Host_Platform, App_Version, toolchain tools)
 * and prints what the packaging tasks will use. Declares no outputs, so it runs every time.
 */
@DisableCachingByDefault(because = "Diagnostic task that only prints the packaging environment")
abstract class CheckPackagingEnvironmentTask : PackagingTask(), UsesPackageMetadata {

    @get:Nested
    abstract override val metadata: PackageMetadata

    override fun packagingAction(context: PackagingContext) {
        val tools = context.tools
        val lines = buildList {
            add("Host platform:   ${context.hostPlatform.token}")
            add("App version:     ${context.appVersion}")
            InstallerFormat.entries.forEach { add("  %-13s %s".format("$it:", context.versionFor(it))) }
            add("Toolchain:       ${tools.javaHome}")
            add("  jlink:         ${tools.jlink}")
            add("  jpackage:      ${tools.jpackage}")
            add("  jdeps:         ${tools.jdeps}")
            add("App name:        ${metadata.appName.get()}")
            add("Vendor:          ${metadata.vendor.get()}")
            add("Copyright:       ${metadata.copyright.get()}")
            add("Description:     ${metadata.description.get()}")
            add("macOS bundle id: ${metadata.macBundleId.get()}")
            add("Windows upgrade: ${metadata.winUpgradeUuid.get()}")
            add("Linux package:   ${metadata.linuxPackageName.get()}")
            add("Homepage:        ${metadata.homepage.get()}")
            add("License:         ${metadata.license.get()}")
            add("Java options:    ${metadata.javaOptions.get().joinToString(" ")}")
        }
        lines.forEach(logger::lifecycle)
    }
}
