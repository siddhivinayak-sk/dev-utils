package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.ArtifactNamer
import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.OsFamily
import com.sk.devutils.packaging.model.SigningConfiguration
import com.sk.devutils.packaging.model.TargetPlatform
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.LocalState
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import org.gradle.work.DisableCachingByDefault
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject

/**
 * `msiInstaller`, `exeInstaller` (Windows), `dmgInstaller`, `pkgInstaller` (macOS), `debInstaller`, `rpmInstaller`
 * (Linux): runs the toolchain's `jpackage --app-image <App_Image> --type <format>` and moves the installer to
 * `build/dist/<Artifact_Name>` (Requirements 4.1–4.11, 5.4, 9.2, 9.3, 10.2).
 *
 * - Every installer is built from the one App_Image of `appImage`, so all formats carry identical application
 *   bytes. `--app-version` is the [InstallerFormat] mapping of the App_Version (numeric for MSI, EXE, DMG, PKG;
 *   `MAJOR.MINOR.PATCH~suffix` for DEB and RPM); the Artifact_Name keeps the full App_Version.
 * - Package_Metadata gives `--name`, `--vendor`, `--copyright`, `--description`, and `--about-url` (homepage);
 *   the Host_Platform icon of the App_Icon_Set is passed with `--icon`.
 * - Windows: per-user install without administrator rights, directory chooser, Start menu entry in the
 *   [winMenuGroup] group, optional desktop shortcut (prompted), and the fixed `jpackageWinUpgradeUuid` shared by
 *   MSI and EXE, so a newer installer replaces an older one (Requirements 4.4–4.6, 4.8, 4.9).
 * - macOS: bundle identifier and name; the PKG installs into [macInstallDirectory] (`/Applications`).
 * - Linux: package name, desktop menu entry (`--linux-shortcut`) in [linuxMenuGroup] with the PNG icon, the
 *   [linuxAppCategory] section/group, and for RPM the `jpackageLicense` license type.
 *
 * No `--resource-dir` is passed, so the installers use jpackage's default scripts and WiX sources, which install
 * and remove only the App_Image and the menu entries; nothing refers to the User_Data_Directory, which upgrades
 * and uninstalls therefore leave in place (Requirements 4.10, 9.2, 9.3).
 *
 * Signing ([UsesSigning], Requirement 13) happens inside this task, before the installer is moved to its
 * Artifact_Name, so names are the same as for unsigned builds and a failed signing leaves no artifact:
 * Windows MSI/EXE are signed with `signtool`; the DMG gets `--mac-sign` with the Application identity and is then
 * signed with `codesign`; the PKG gets `--mac-sign` with the Installer identity. With notarization credentials
 * the DMG and PKG are submitted with `xcrun notarytool submit --wait` and stapled. Otherwise the unsigned notice
 * is printed once per build.
 *
 * Before jpackage runs, [ToolProbe] checks the external tools of the format (WiX, `fakeroot`/`dpkg-deb`,
 * `rpmbuild`) and the task fails with the tool name and install command when one is missing (Requirement 4.11).
 * jpackage writes into a per-format work directory (`build/jpackage-installers/<format>`) that is cleaned first.
 */
@DisableCachingByDefault(
    because = "Installers are large and platform specific, and jpackage rebuilds them from the local App_Image",
)
abstract class NativeInstallerTask : PackagingTask(), UsesPackageMetadata, UsesSigning {

    @get:Nested
    abstract override val metadata: PackageMetadata

    /** The installer format; one of MSI, EXE, DMG, PKG, DEB, RPM. */
    @get:Input
    abstract val format: Property<InstallerFormat>

    /** The App_Image produced by `appImage` (`Dev Utils`, or `Dev Utils.app` on macOS); jpackage `--app-image`. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val appImage: DirectoryProperty

    /** App_Icon_Set icon of the Host_Platform (`.ico`, `.icns`, or `.png`). */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val icon: RegularFileProperty

    /** Windows Start menu group; convention: the application name. */
    @get:Input
    abstract val winMenuGroup: Property<String>

    /** Linux desktop menu group; convention: [LINUX_MENU_GROUP]. */
    @get:Input
    abstract val linuxMenuGroup: Property<String>

    /** DEB section and RPM group; convention: [LINUX_APP_CATEGORY]. */
    @get:Input
    abstract val linuxAppCategory: Property<String>

    /** Installation directory of the macOS PKG; convention: [MAC_INSTALL_DIRECTORY]. */
    @get:Input
    abstract val macInstallDirectory: Property<String>

    /** WiX CLI version used in the install hints (`wixCliVersion`); does not affect the installer. */
    @get:Internal
    abstract val wixCliVersion: Property<String>

    /** jpackage work directory, deleted before each run; convention `build/jpackage-installers/<format>`. */
    @get:LocalState
    abstract val workDirectory: DirectoryProperty

    /** The Distribution_Artifact `build/dist/<Artifact_Name>`. */
    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @get:Inject
    abstract val fileSystemOperations: FileSystemOperations

    override fun packagingAction(context: PackagingContext) {
        val installerFormat = format.get()
        val expectedOs = hostOs(installerFormat)
        if (context.hostPlatform.os != expectedOs) {
            throw GradleException(
                "The ${installerFormat.name} Native_Installer can only be built on $expectedOs; " +
                    "the Host_Platform is ${context.hostPlatform.token}.",
            )
        }
        probeTools(installerFormat, context.hostPlatform.os)
        val signing = resolveSigning(context.hostPlatform.os)
        val macSigning = SigningCommands.macJpackageSigning(signing.mac, installerFormat)
        if (installerFormat == InstallerFormat.PKG && signing.mac != null && macSigning == null) {
            logger.warn("{}: {} is not set, so the PKG is not signed.", name, SigningConfiguration.MAC_INSTALLER_IDENTITY)
        }

        val work = workDirectory.get().asFile
        fileSystemOperations.delete { delete(work) }
        val destination = work.resolve("out").apply { mkdirs() }

        val spec = InstallerSpec(
            format = installerFormat,
            appName = metadata.appName.get(),
            appVersion = context.versionFor(installerFormat),
            appImage = appImage.get().asFile,
            icon = icon.get().asFile,
            vendor = metadata.vendor.get(),
            copyright = metadata.copyright.get(),
            description = metadata.description.get(),
            homepage = metadata.homepage.get(),
            license = metadata.license.get(),
            macBundleId = metadata.macBundleId.get(),
            macInstallDirectory = macInstallDirectory.get(),
            winUpgradeUuid = metadata.winUpgradeUuid.get(),
            winMenuGroup = winMenuGroup.get(),
            linuxPackageName = metadata.linuxPackageName.get(),
            linuxMenuGroup = linuxMenuGroup.get(),
            linuxAppCategory = linuxAppCategory.get(),
            destination = destination,
            macSigning = macSigning,
        )
        runJpackage(context.tools.jpackage, jpackageArguments(spec))

        val produced = singleInstaller(destination, installerFormat)
        signInstaller(signing, installerFormat, produced)
        val target = outputFile.get().asFile
        val expectedName = ArtifactNamer.name(context.appVersion, context.hostPlatform, installerFormat)
        check(target.name == expectedName) { "Output file ${target.name} does not match the Artifact_Name $expectedName" }
        target.parentFile.mkdirs()
        Files.move(produced.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        logger.lifecycle("{}: built {} from {} with {}", name, target, spec.appImage, context.tools.jpackage)
    }

    /** Signs, notarizes, and staples [installer] as [signing] requires for [installerFormat]. */
    private fun signInstaller(signing: SigningConfiguration, installerFormat: InstallerFormat, installer: File) {
        if (!signing.isEnabledFor(hostOs(installerFormat))) return
        val signer = CodeSigner(signing, logger)
        when (installerFormat) {
            InstallerFormat.MSI, InstallerFormat.EXE -> signer.signWindows(listOf(installer))
            InstallerFormat.DMG -> signer.signMac(listOf(installer), hardenedRuntime = false)
            else -> Unit
        }
        val notarize = installerFormat == InstallerFormat.DMG || installerFormat == InstallerFormat.PKG
        if (notarize && signing.mac?.notarization != null) signer.notarizeAndStaple(installer)
    }

    /** Fails with the [ToolProbe] message when a tool of [installerFormat] is missing. */
    private fun probeTools(installerFormat: InstallerFormat, os: OsFamily) {
        val searchPath = ToolProbe.hostSearchPath(os, System.getenv(), System.getProperty("user.home"))
        ToolProbe.check(installerFormat, searchPath, wixCliVersionOrPlaceholder()).getOrElse { throw GradleException(it.message ?: it.toString()) }
        if (os == OsFamily.WINDOWS) searchPath.find("wix")?.let { checkWixExtensions(installerFormat, it) }
    }

    /**
     * Runs `wix extension list -g` and fails when an extension jpackage needs is missing. When the listing itself
     * fails, the check is skipped and jpackage reports any problem.
     */
    private fun checkWixExtensions(installerFormat: InstallerFormat, wix: File) {
        val output = ByteArrayOutputStream()
        val result = execOperations.exec {
            executable = wix.absolutePath
            args("extension", "list", "-g")
            standardOutput = output
            errorOutput = output
            isIgnoreExitValue = true
        }
        if (result.exitValue != 0) {
            logger.warn("{}: 'wix extension list -g' exited with {}; skipping the WiX extension check.", name, result.exitValue)
            return
        }
        val missing = ToolProbe.missingWixExtensions(output.toString(Charsets.UTF_8))
        if (missing.isNotEmpty()) {
            throw GradleException(ToolProbe.wixExtensionMessage(installerFormat, missing, wixCliVersionOrPlaceholder()))
        }
    }

    private fun wixCliVersionOrPlaceholder(): String = wixCliVersion.getOrElse("<version>")

    private fun runJpackage(jpackage: File, arguments: List<String>) {
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val result = execOperations.exec {
            executable = jpackage.absolutePath
            args(arguments)
            standardOutput = stdout
            errorOutput = stderr
            isIgnoreExitValue = true
        }
        if (result.exitValue != 0) {
            val details = (stderr.toString(Charsets.UTF_8) + stdout.toString(Charsets.UTF_8)).trim()
            throw GradleException("jpackage --type ${format.get().jpackageType()} failed with exit code ${result.exitValue}:\n$details")
        }
        stdout.toString(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }?.let { logger.info(it) }
    }

    /** The values of one `jpackage --app-image` installer invocation; [jpackageArguments] turns them into arguments. */
    data class InstallerSpec(
        val format: InstallerFormat,
        val appName: String,
        val appVersion: String,
        val appImage: File,
        val icon: File,
        val vendor: String,
        val copyright: String,
        val description: String,
        val homepage: String,
        val license: String,
        val macBundleId: String,
        val macInstallDirectory: String,
        val winUpgradeUuid: String,
        val winMenuGroup: String,
        val linuxPackageName: String,
        val linuxMenuGroup: String,
        val linuxAppCategory: String,
        val destination: File,
        /** macOS jpackage signing options for DMG and PKG; `null` builds an unsigned installer. */
        val macSigning: SigningCommands.MacJpackageSigning? = null,
    )

    companion object {
        /** jpackage work directories, relative to the build directory. */
        const val WORK_DIRECTORY = "jpackage-installers"
        const val LIFECYCLE_TASK_NAME = "nativeInstallers"
        const val LINUX_MENU_GROUP = "Development"
        const val LINUX_APP_CATEGORY = "devel"
        const val MAC_INSTALL_DIRECTORY = "/Applications"

        /** Installer formats built on each Host_Platform operating system (Requirements 4.1–4.3). */
        fun installerFormats(os: OsFamily): List<InstallerFormat> = when (os) {
            OsFamily.WINDOWS -> listOf(InstallerFormat.MSI, InstallerFormat.EXE)
            OsFamily.MACOS -> listOf(InstallerFormat.DMG, InstallerFormat.PKG)
            OsFamily.LINUX -> listOf(InstallerFormat.DEB, InstallerFormat.RPM)
        }

        /** The operating system that builds [format]. */
        fun hostOs(format: InstallerFormat): OsFamily =
            OsFamily.entries.firstOrNull { format in installerFormats(it) }
                ?: throw IllegalArgumentException("$format is not a Native_Installer format")

        /** Task name of [format], e.g. `msiInstaller`. */
        fun taskName(format: InstallerFormat): String = "${format.name.lowercase()}Installer"

        /** jpackage `--type` value of [format]: `msi`, `exe`, `dmg`, `pkg`, `deb`, or `rpm`. */
        fun InstallerFormat.jpackageType(): String {
            hostOs(this)
            return ArtifactNamer.extension(this)
        }

        /** The jpackage command-line arguments for [spec]. */
        fun jpackageArguments(spec: InstallerSpec): List<String> = buildList {
            add("--type"); add(spec.format.jpackageType())
            add("--app-image"); add(spec.appImage.absolutePath)
            add("--name"); add(spec.appName)
            add("--app-version"); add(spec.appVersion)
            add("--vendor"); add(spec.vendor)
            add("--copyright"); add(spec.copyright)
            add("--description"); add(spec.description)
            add("--about-url"); add(spec.homepage)
            add("--icon"); add(spec.icon.absolutePath)
            add("--dest"); add(spec.destination.absolutePath)
            when (spec.format) {
                InstallerFormat.MSI, InstallerFormat.EXE -> {
                    add("--win-per-user-install")
                    add("--win-dir-chooser")
                    add("--win-menu")
                    add("--win-menu-group"); add(spec.winMenuGroup)
                    add("--win-shortcut-prompt")
                    add("--win-shortcut")
                    add("--win-upgrade-uuid"); add(spec.winUpgradeUuid)
                }
                InstallerFormat.DMG, InstallerFormat.PKG -> {
                    add("--mac-package-identifier"); add(spec.macBundleId)
                    add("--mac-package-name"); add(spec.appName)
                    if (spec.format == InstallerFormat.PKG) {
                        add("--install-dir"); add(spec.macInstallDirectory)
                    }
                    spec.macSigning?.let { addAll(it.arguments()) }
                }
                InstallerFormat.DEB, InstallerFormat.RPM -> {
                    add("--linux-package-name"); add(spec.linuxPackageName)
                    add("--linux-shortcut")
                    add("--linux-menu-group"); add(spec.linuxMenuGroup)
                    add("--linux-app-category"); add(spec.linuxAppCategory)
                    if (spec.format == InstallerFormat.RPM) {
                        add("--linux-rpm-license-type"); add(spec.license)
                    }
                }
                InstallerFormat.ZIP, InstallerFormat.TAR_GZ -> error("unreachable")
            }
        }

        /** The single `*.<extension>` file jpackage wrote into [destination]. */
        fun singleInstaller(destination: File, format: InstallerFormat): File {
            val suffix = ".${ArtifactNamer.extension(format)}"
            val files = destination.listFiles { file -> file.isFile && file.name.endsWith(suffix, ignoreCase = true) }.orEmpty()
            return files.singleOrNull() ?: throw GradleException(
                "Expected one $suffix file from jpackage in $destination but found ${files.map { it.name }.sorted()}.",
            )
        }

        /** The Artifact_Name of [format], or a placeholder while the host or App_Version is invalid. */
        fun artifactFileName(appVersion: String, osName: String, osArch: String, format: InstallerFormat): String {
            val platform = TargetPlatform.detect(osName, osArch)
            val version = PackagingPreconditions.mappedVersion(appVersion).getOrNull()?.version
            return if (platform != null && version != null) {
                ArtifactNamer.name(version, platform, format)
            } else {
                "dev-utils-invalid-installer.${ArtifactNamer.extension(format)}"
            }
        }

        /**
         * Registers the two installer tasks of the Host_Platform (chosen from the JVM `os.name`/`os.arch` at
         * configuration time, like `portableArchive`) and the `nativeInstallers` lifecycle task depending on them.
         * On an unsupported host no installer task is registered and `nativeInstallers` fails with the
         * unsupported-host message.
         */
        fun register(
            project: Project,
            appImageTask: TaskProvider<AppImageTask>,
            extension: PackagingExtension,
        ): TaskProvider<Task> {
            val providers = project.providers
            val osName = HostPlatformProperties.osName(providers)
            val osArch = HostPlatformProperties.osArch(providers)
            val host = TargetPlatform.detect(osName.get(), osArch.get())
            val formats = host?.let { installerFormats(it.os) }.orEmpty()

            val installers = formats.map { installerFormat ->
                PackagingPlugin.registerPackagingTask(project, taskName(installerFormat), NativeInstallerTask::class.java) {
                    description = "Builds the ${installerFormat.name} Native_Installer from the App_Image into " +
                        "build/${PortableArchiveTask.OUTPUT_DIRECTORY} with the toolchain jpackage."
                    dependsOn(appImageTask)
                    format.convention(installerFormat)
                    appImage.convention(appImageTask.flatMap { it.appImageDirectory })
                    icon.convention(extension.iconDirectory.file(AppImageTask.iconFileName(host?.os)))
                    winMenuGroup.convention(metadata.appName)
                    linuxMenuGroup.convention(LINUX_MENU_GROUP)
                    linuxAppCategory.convention(LINUX_APP_CATEGORY)
                    macInstallDirectory.convention(MAC_INSTALL_DIRECTORY)
                    wixCliVersion.convention(extension.wixCliVersion)
                    workDirectory.convention(project.layout.buildDirectory.dir("$WORK_DIRECTORY/${installerFormat.name.lowercase()}"))
                    outputFile.convention(
                        project.layout.buildDirectory.dir(PortableArchiveTask.OUTPUT_DIRECTORY).zip(
                            appVersion.zip(hostOsName.zip(hostOsArch) { os, arch -> os to arch }) { version, (os, arch) ->
                                artifactFileName(version, os, arch, installerFormat)
                            },
                        ) { dist, fileName -> dist.file(fileName) },
                    )
                }
            }
            return project.tasks.register(LIFECYCLE_TASK_NAME) {
                group = PackagingPlugin.TASK_GROUP
                description = "Builds the Native_Installers of the Host_Platform (" +
                    formats.joinToString(", ") { taskName(it) }.ifEmpty { "none on this host" } + ")."
                dependsOn(installers)
                if (host == null) doFirst(PortableArchiveTask.ValidateHostAndVersion(extension.appVersion, osName, osArch))
            }
        }
    }
}
