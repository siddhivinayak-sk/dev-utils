package com.sk.devutils.packaging.gradle

import org.gradle.api.Task
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Nested

/**
 * Package_Metadata declared once in `crypto-utils/gradle.properties` (Requirement 5.1).
 *
 * Gradle instantiates this managed type for [PackagingExtension.metadata] and for every task implementing
 * [UsesPackageMetadata]; [PackagingPlugin] wires the task copy to the extension copy as a convention.
 */
abstract class PackageMetadata {
    /** `jpackageAppName`, e.g. `Dev Utils`. */
    @get:Input
    abstract val appName: Property<String>

    /** `jpackageVendor`. */
    @get:Input
    abstract val vendor: Property<String>

    /** `jpackageCopyright`. */
    @get:Input
    abstract val copyright: Property<String>

    /** `jpackageDescription`. */
    @get:Input
    abstract val description: Property<String>

    /** `jpackageMacBundleId`, the macOS `CFBundleIdentifier`. */
    @get:Input
    abstract val macBundleId: Property<String>

    /** `jpackageWinUpgradeUuid`, shared by MSI and EXE and stable across App_Versions. */
    @get:Input
    abstract val winUpgradeUuid: Property<String>

    /** `jpackageLinuxPackageName`. */
    @get:Input
    abstract val linuxPackageName: Property<String>

    /** `jpackageHomepage`. */
    @get:Input
    abstract val homepage: Property<String>

    /** `jpackageLicense`. */
    @get:Input
    abstract val license: Property<String>

    /** `jpackageJavaOptions` split on whitespace, one entry per JVM option passed to the Launcher. */
    @get:Input
    abstract val javaOptions: ListProperty<String>

    /** Sets every property of this instance to use the matching property of [source] as its convention. */
    fun conventionFrom(source: PackageMetadata) {
        appName.convention(source.appName)
        vendor.convention(source.vendor)
        copyright.convention(source.copyright)
        description.convention(source.description)
        macBundleId.convention(source.macBundleId)
        winUpgradeUuid.convention(source.winUpgradeUuid)
        linuxPackageName.convention(source.linuxPackageName)
        homepage.convention(source.homepage)
        license.convention(source.license)
        javaOptions.convention(source.javaOptions)
    }
}

/**
 * Marker for packaging tasks whose output depends on the Package_Metadata (app image and installers).
 * Tasks that do not use the metadata (for example `jlinkRuntime`) do not implement it, so editing a
 * description does not invalidate them.
 */
interface UsesPackageMetadata : Task {
    @get:Nested
    val metadata: PackageMetadata
}
