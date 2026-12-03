package com.sk.devutils.packaging.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaBasePlugin
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService

/**
 * Packaging plugin applied to `:dev-utils` through the `devutils.packaging` convention plugin.
 *
 * It creates the `packaging` extension from the consuming project's Gradle properties, resolves the Java
 * toolchain launcher for `jdkToolchainVersion`, and gives every [PackagingTask] its conventions. Packaging
 * tasks are registered with [registerPackagingTask], so they receive App_Version, host `os.name`/`os.arch`
 * (overridable for tests through [HostPlatformProperties]), the toolchain launcher, and (for [UsesPackageMetadata] tasks) the Package_Metadata without further wiring.
 * Nothing is added to `build`, `check`, `jar`, or `shadowJar`.
 */
class PackagingPlugin : Plugin<Project> {

    /** Names of the Gradle properties read from the consuming project (Requirements 5.1, 10.6). */
    object Properties {
        const val APP_VERSION = "appVersion"
        const val JDK_TOOLCHAIN_VERSION = "jdkToolchainVersion"
        const val APP_NAME = "jpackageAppName"
        const val VENDOR = "jpackageVendor"
        const val COPYRIGHT = "jpackageCopyright"
        const val DESCRIPTION = "jpackageDescription"
        const val MAC_BUNDLE_ID = "jpackageMacBundleId"
        const val WIN_UPGRADE_UUID = "jpackageWinUpgradeUuid"
        const val LINUX_PACKAGE_NAME = "jpackageLinuxPackageName"
        const val HOMEPAGE = "jpackageHomepage"
        const val LICENSE = "jpackageLicense"
        const val JAVA_OPTIONS = "jpackageJavaOptions"
        const val WIX_CLI_VERSION = "wixCliVersion"
    }

    override fun apply(project: Project) {
        project.pluginManager.apply(JavaBasePlugin::class.java)
        val providers = project.providers
        val extension = project.extensions.create(EXTENSION_NAME, PackagingExtension::class.java)
        extension.applyGradlePropertyConventions(providers)
        extension.iconDirectory.convention(project.layout.settingsDirectory.dir(ICON_DIRECTORY))

        val toolchains = project.extensions.getByType(JavaToolchainService::class.java)
        extension.javaLauncher.convention(
            toolchains.launcherFor { languageVersion.set(extension.jdkToolchainVersion.map(JavaLanguageVersion::of)) },
        )

        project.tasks.withType(PackagingTask::class.java).configureEach {
            appVersion.convention(extension.appVersion)
            hostOsName.convention(HostPlatformProperties.osName(providers))
            hostOsArch.convention(HostPlatformProperties.osArch(providers))
            javaLauncher.convention(extension.javaLauncher)
        }
        project.tasks.withType(UsesPackageMetadata::class.java).configureEach {
            metadata.conventionFrom(extension.metadata)
        }
        val signingStateProvider = SigningStateValueSource.provider(project)
        val signingNoticeService = SigningNoticeService.register(project)
        project.tasks.withType(UsesSigning::class.java).configureEach {
            signingState.convention(signingStateProvider)
            signingNotice.convention(signingNoticeService)
            usesService(signingNoticeService)
        }

        registerPackagingTask(project, "checkPackagingEnvironment", CheckPackagingEnvironmentTask::class.java) {
            description = "Validates the host platform, App_Version, and Java toolchain and prints the packaging settings."
        }
        val jlinkRuntime = JlinkRuntimeTask.register(project)
        val iconSet = GenerateIconSetTask.register(project, extension)
        val splashImage = GenerateSplashImageTask.register(project, extension)
        RenderPlaceholderIconTask.register(project)
        // Release-job tasks: no Host_Platform or toolchain checks, so they run on any runner (Requirements 12.5, 12.7).
        CheckReleaseTagTask.register(project, extension)
        CombineChecksumsTask.register(project, extension)
        // The class-path task needs `runtimeClasspath` and the `jar` task, so it waits for the `java` plugin.
        project.pluginManager.withPlugin("java") {
            val appClasspath = AppClasspathTask.register(project, splashImage)
            SuggestModulesTask.register(project, appClasspath, extension)
            val appImage = AppImageTask.register(project, appClasspath, jlinkRuntime, extension)
            VerifyPackageTask.register(project, appImage, jlinkRuntime, extension)
            val portableArchive = PortableArchiveTask.register(project, appImage, extension)
            val nativeInstallers = NativeInstallerTask.register(project, appImage, extension)
            val checksums = ChecksumTask.register(
                project,
                extension,
                portableArchive,
                nativeInstallers,
                project.tasks.withType(NativeInstallerTask::class.java),
            )
            ChecksumTask.registerPackageAll(project, portableArchive, nativeInstallers, checksums)
            iconSet.configure {
                windowIconResource.convention(project.layout.projectDirectory.file(GenerateIconSetTask.WINDOW_ICON_RESOURCE))
            }
            // generateIconSet writes a resource; order it before processResources when both run in one build.
            // This adds ordering only, so processResources still does not depend on it.
            project.tasks.named(JavaPlugin.PROCESS_RESOURCES_TASK_NAME) { mustRunAfter(iconSet) }
        }
    }

    private fun PackagingExtension.applyGradlePropertyConventions(providers: ProviderFactory) {
        fun property(name: String): Provider<String> = providers.gradleProperty(name)

        appVersion.convention(property(Properties.APP_VERSION))
        jdkToolchainVersion.convention(property(Properties.JDK_TOOLCHAIN_VERSION).map { it.trim().toInt() })
        wixCliVersion.convention(property(Properties.WIX_CLI_VERSION))
        metadata.appName.convention(property(Properties.APP_NAME))
        metadata.vendor.convention(property(Properties.VENDOR))
        metadata.copyright.convention(property(Properties.COPYRIGHT))
        metadata.description.convention(property(Properties.DESCRIPTION))
        metadata.macBundleId.convention(property(Properties.MAC_BUNDLE_ID))
        metadata.winUpgradeUuid.convention(property(Properties.WIN_UPGRADE_UUID))
        metadata.linuxPackageName.convention(property(Properties.LINUX_PACKAGE_NAME))
        metadata.homepage.convention(property(Properties.HOMEPAGE))
        metadata.license.convention(property(Properties.LICENSE))
        metadata.javaOptions.convention(property(Properties.JAVA_OPTIONS).map(::splitJavaOptions))
    }

    companion object {
        const val EXTENSION_NAME = "packaging"
        const val TASK_GROUP = "distribution"

        /** App_Icon_Set directory relative to the settings directory (`crypto-utils`). */
        const val ICON_DIRECTORY = "packaging/icons"

        /**
         * Registers a packaging task in [project]. Conventions come from the `withType` rules in [apply], so the
         * [configure] block only sets what is specific to the task (inputs, outputs, dependencies).
         */
        fun <T : PackagingTask> registerPackagingTask(
            project: Project,
            name: String,
            type: Class<T>,
            configure: T.() -> Unit = {},
        ) = project.tasks.register(name, type) { configure() }

        /** Splits `jpackageJavaOptions` on whitespace into individual JVM options. */
        fun splitJavaOptions(raw: String): List<String> = raw.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
    }
}
