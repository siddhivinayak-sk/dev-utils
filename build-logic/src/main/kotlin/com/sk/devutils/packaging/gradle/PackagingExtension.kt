package com.sk.devutils.packaging.gradle

import org.gradle.api.Action
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Nested
import org.gradle.jvm.toolchain.JavaLauncher

/**
 * The `packaging { }` extension of a project applying `devutils.packaging`.
 *
 * Every property has a convention read through `providers.gradleProperty(...)` from the consuming project's
 * `gradle.properties` (see [PackagingPlugin.Properties] for the property names), so the build script needs
 * no configuration. Values can still be overridden in the build script or with `-P` on the command line.
 */
abstract class PackagingExtension {
    /** Package_Metadata (`jpackage*` properties). */
    @get:Nested
    abstract val metadata: PackageMetadata

    /** App_Version (`appVersion`), validated by `VersionMapper` when a packaging task runs. */
    abstract val appVersion: Property<String>

    /** Java language version of the packaging toolchain (`jdkToolchainVersion`, 25). */
    abstract val jdkToolchainVersion: Property<Int>

    /**
     * Launcher of the Java toolchain for [jdkToolchainVersion], resolved through `JavaToolchainService` and
     * independent of the JVM running Gradle. `jlink`, `jpackage`, and `jdeps` come from its installation.
     */
    abstract val javaLauncher: Property<JavaLauncher>

    /**
     * Directory of the App_Icon_Set (`devutils-source.png`, `devutils.ico`, `devutils.icns`, `devutils.png`);
     * convention: `packaging/icons` under the settings directory (`crypto-utils/packaging/icons`).
     */
    abstract val iconDirectory: DirectoryProperty

    /**
     * WiX CLI version (`wixCliVersion`) named in the install commands that the Windows installer tasks print
     * when WiX or its extensions are missing; the CI workflow installs the same version.
     */
    abstract val wixCliVersion: Property<String>

    fun metadata(action: Action<in PackageMetadata>) {
        action.execute(metadata)
    }
}
