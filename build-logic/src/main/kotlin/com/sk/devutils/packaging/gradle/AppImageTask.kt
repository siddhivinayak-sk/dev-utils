package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.LegalNotices
import com.sk.devutils.packaging.model.OsFamily
import com.sk.devutils.packaging.model.SplashImage
import com.sk.devutils.packaging.model.TargetPlatform
import com.sk.devutils.packaging.model.VersionMapper
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import org.gradle.work.DisableCachingByDefault
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile
import javax.inject.Inject

/**
 * `appImage`: runs the toolchain's `jpackage --type app-image` over the `prepareAppClasspath` output and the
 * `jlinkRuntime` image and writes the App_Image to `build/jpackage/Dev Utils` (`Dev Utils.app` on macOS)
 * (Requirements 1.1–1.3, 5.2, 5.4, 5.6, 7.1, 7.3, 7.6, 7.7, 8.1, 8.2, 9.1).
 *
 * - The Launcher runs [mainClass] from the plain JAR on the Bundled_Runtime with every `jpackageJavaOptions`
 *   entry as its own `--java-options` value (`--enable-native-access=ALL-UNNAMED`, Requirement 7.3).
 * - Windows gets a second launcher `dev-utils-console` with `win-console=true` (Requirement 7.7); the primary
 *   launcher has no console (Requirement 7.1). macOS gets `--mac-package-name` and `--mac-package-identifier`
 *   (Requirement 7.6).
 * - `legal/` is added with `--app-content`: the Bundled_Runtime notices under `legal/runtime/`, the library list
 *   `third-party-licenses.properties`, and each class-path JAR's `META-INF/LICENSE*`/`NOTICE*` under
 *   `legal/third-party/<jar>/` (Requirement 5.6, layout in [LegalNotices]).
 *
 * The App_Image version is the numeric `MAJOR.MINOR.PATCH` on every host ([appImageVersion]).
 *
 * Signing ([UsesSigning], Requirement 13): with a macOS Signing_Configuration jpackage signs the `.app` with the
 * Developer ID Application identity and the hardened runtime (`--mac-sign --mac-app-image-sign-identity`); with
 * a Windows one, `signtool` signs both Launchers after jpackage. Otherwise the unsigned notice is printed once.
 *
 * Inputs come from the producing tasks' output providers, so the task depends on `prepareAppClasspath` and
 * `jlinkRuntime` without an explicit `dependsOn`. jpackage refuses an existing `<dest>/<name>`, so the action
 * deletes [outputDirectory] first.
 */
@DisableCachingByDefault(
    because = "The App_Image is large and platform specific, and jpackage rebuilds it in seconds from local inputs",
)
abstract class AppImageTask : PackagingTask(), UsesPackageMetadata, UsesSigning {

    @get:Nested
    abstract override val metadata: PackageMetadata

    /** The jpackage `--input` directory produced by `prepareAppClasspath`. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val appInputDirectory: DirectoryProperty

    /** File name of the plain JAR inside [appInputDirectory]; jpackage `--main-jar`. */
    @get:Input
    abstract val mainJarName: Property<String>

    /** Fully qualified main class; convention: [DEFAULT_MAIN_CLASS]. */
    @get:Input
    abstract val mainClass: Property<String>

    /** The Bundled_Runtime produced by `jlinkRuntime`; jpackage `--runtime-image`. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val runtimeImage: DirectoryProperty

    /** App_Icon_Set icon of the Host_Platform (`.ico`, `.icns`, or `.png`) from `packaging.iconDirectory`. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val icon: RegularFileProperty

    /** The library list shown by the About_Dialog, copied to `legal/third-party-licenses.properties`. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val libraryList: RegularFileProperty

    /** File name of the splash image inside [appInputDirectory]; the Launcher shows it through `-splash`. Convention: [SplashImage.FILE_NAME]. */
    @get:Input
    @get:Optional
    abstract val splashImageName: Property<String>

    /** Name of the Windows console launcher; convention: [CONSOLE_LAUNCHER_NAME]. */
    @get:Input
    abstract val consoleLauncherName: Property<String>

    /** jpackage `--dest`; convention `build/jpackage`. */
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    /** The App_Image root: `<outputDirectory>/<appName>` (`<appName>.app` on macOS). */
    @get:Internal
    val appImageDirectory: Provider<Directory>
        get() {
            val name = metadata.appName.zip(hostOsName.zip(hostOsArch) { osName, osArch -> listOfNotNull(hostOs(osName, osArch)) }) {
                appName, os -> appImageDirectoryName(appName, os.firstOrNull())
            }
            return outputDirectory.zip(name) { dest, directoryName -> dest.dir(directoryName) }
        }

    @get:Inject
    abstract val fileSystemOperations: FileSystemOperations

    override fun packagingAction(context: PackagingContext) {
        val os = context.hostPlatform.os
        val signing = resolveSigning(os)
        val output = outputDirectory.get().asFile
        val work = temporaryDir
        fileSystemOperations.delete { delete(output, work.resolve(APP_CONTENT_DIRECTORY)) }

        val inputDirectory = appInputDirectory.get().asFile
        val jars = inputDirectory.listFiles { file -> file.isFile && file.name.endsWith(".jar") }.orEmpty().sortedBy { it.name }
        val mainJar = mainJarName.get()
        if (jars.none { it.name == mainJar }) {
            throw GradleException("The main JAR '$mainJar' is missing from $inputDirectory; run prepareAppClasspath first.")
        }
        val splashImage = splashImageName.orNull
        if (splashImage != null && !inputDirectory.resolve(splashImage).isFile) {
            throw GradleException("The splash image '$splashImage' is missing from $inputDirectory; run prepareAppClasspath first.")
        }
        val legal = work.resolve(APP_CONTENT_DIRECTORY).resolve(LegalNotices.DIRECTORY)
        val noticeJars = stageLegalNotices(runtimeImage.get().asFile, libraryList.get().asFile, jars, legal)

        val consoleProperties = work.resolve("${consoleLauncherName.get()}.properties")
        if (os == OsFamily.WINDOWS) consoleProperties.writeText(consoleLauncherProperties())

        val spec = AppImageSpec(
            os = os,
            appName = metadata.appName.get(),
            appVersion = appImageVersion(context.mappedVersion, os),
            inputDirectory = inputDirectory,
            mainJar = mainJar,
            mainClass = mainClass.get(),
            runtimeImage = runtimeImage.get().asFile,
            javaOptions = metadata.javaOptions.get(),
            splashImage = splashImage,
            icon = icon.get().asFile,
            vendor = metadata.vendor.get(),
            copyright = metadata.copyright.get(),
            description = metadata.description.get(),
            macBundleId = metadata.macBundleId.get(),
            appContent = listOf(legal),
            consoleLauncherName = consoleLauncherName.get(),
            consoleLauncherProperties = consoleProperties,
            destination = output,
            macSigning = if (os == OsFamily.MACOS) SigningCommands.macJpackageSigning(signing.mac, null) else null,
        )
        runJpackage(context.tools.jpackage, jpackageArguments(spec))
        if (os == OsFamily.WINDOWS && signing.windows != null) {
            val image = output.resolve(appImageDirectoryName(spec.appName, os))
            CodeSigner(signing, logger).signWindows(SigningCommands.windowsLaunchers(image, spec.appName, spec.consoleLauncherName))
        }
        logger.lifecycle(
            "appImage: packaged {} JARs ({} with license notices) with {} into {}",
            jars.size, noticeJars, context.tools.jpackage, output.resolve(appImageDirectoryName(spec.appName, os)),
        )
    }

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
            throw GradleException("jpackage failed with exit code ${result.exitValue}:\n$details")
        }
        stdout.toString(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }?.let { logger.info(it) }
    }

    /** The values of one `jpackage --type app-image` invocation; [jpackageArguments] turns them into arguments. */
    data class AppImageSpec(
        val os: OsFamily,
        val appName: String,
        val appVersion: String,
        val inputDirectory: File,
        val mainJar: String,
        val mainClass: String,
        val runtimeImage: File,
        val javaOptions: List<String>,
        val icon: File,
        val vendor: String,
        val copyright: String,
        val description: String,
        val macBundleId: String,
        val appContent: List<File>,
        val consoleLauncherName: String,
        val consoleLauncherProperties: File,
        val destination: File,
        /** macOS jpackage signing options; `null` builds an unsigned App_Image. */
        val macSigning: SigningCommands.MacJpackageSigning? = null,
        /** Splash image file name inside [inputDirectory]; `null` adds no `-splash` option. */
        val splashImage: String? = null,
    )

    companion object {
        const val TASK_NAME = "appImage"
        const val OUTPUT_DIRECTORY = "jpackage"
        const val DEFAULT_MAIN_CLASS = "com.sk.devutils.app.MainKt"
        const val CONSOLE_LAUNCHER_NAME = "dev-utils-console"

        /** The library list in the consuming project's resources (read by `ThirdPartyLicenses`). */
        const val LIBRARY_LIST_RESOURCE = "src/main/resources/about/${LegalNotices.LIBRARY_LIST_FILE}"

        /** Staging directory under the task's temporary directory whose children are passed to `--app-content`. */
        private const val APP_CONTENT_DIRECTORY = "app-content"

        /**
         * The jpackage command-line arguments for [spec]. Each Java option is a separate `--java-options` value,
         * so options are never re-split by jpackage. Windows adds the console launcher, macOS the bundle name and
         * identifier; Linux needs nothing extra.
         */
        fun jpackageArguments(spec: AppImageSpec): List<String> = buildList {
            add("--type"); add("app-image")
            add("--name"); add(spec.appName)
            add("--app-version"); add(spec.appVersion)
            add("--input"); add(spec.inputDirectory.absolutePath)
            add("--main-jar"); add(spec.mainJar)
            add("--main-class"); add(spec.mainClass)
            add("--runtime-image"); add(spec.runtimeImage.absolutePath)
            spec.javaOptions.forEach { add("--java-options"); add(it) }
            spec.splashImage?.let { add("--java-options"); add(SplashImage.javaOption(it)) }
            add("--icon"); add(spec.icon.absolutePath)
            add("--vendor"); add(spec.vendor)
            add("--copyright"); add(spec.copyright)
            add("--description"); add(spec.description)
            if (spec.appContent.isNotEmpty()) {
                add("--app-content"); add(spec.appContent.joinToString(",") { it.absolutePath })
            }
            add("--dest"); add(spec.destination.absolutePath)
            when (spec.os) {
                OsFamily.WINDOWS -> {
                    add("--add-launcher")
                    add("${spec.consoleLauncherName}=${spec.consoleLauncherProperties.absolutePath}")
                }
                OsFamily.MACOS -> {
                    add("--mac-package-name"); add(spec.appName)
                    add("--mac-package-identifier"); add(spec.macBundleId)
                    spec.macSigning?.let { addAll(it.arguments()) }
                }
                OsFamily.LINUX -> Unit
            }
        }

        /**
         * Properties file of the Windows console launcher. Other launcher settings (main class, Java options,
         * icon) are inherited from the primary launcher.
         */
        fun consoleLauncherProperties(): String = "win-console=true\n"

        /**
         * The App_Image `--app-version`: the numeric `MAJOR.MINOR.PATCH`. Windows and macOS take their installer
         * mapping (MSI, DMG), which jpackage requires to be numeric. Linux also uses the numeric form: jpackage
         * only records the app-image version in the image metadata, the DEB/RPM tasks pass their own mapped
         * `--app-version`, and the numeric form passes every jpackage version check. The application reports the
         * full App_Version (with any pre-release suffix) itself through `--version` and the About_Dialog.
         */
        fun appImageVersion(mapped: VersionMapper.Outcome.Mapped, os: OsFamily): String = when (os) {
            OsFamily.WINDOWS -> mapped.byFormat.getValue(InstallerFormat.MSI)
            OsFamily.MACOS -> mapped.byFormat.getValue(InstallerFormat.DMG)
            OsFamily.LINUX -> mapped.version.numericString()
        }

        /** App_Icon_Set file for [os]; the PNG when the host is unsupported (the task then fails on the host). */
        fun iconFileName(os: OsFamily?): String = when (os) {
            OsFamily.WINDOWS -> GenerateIconSetTask.ICO_FILE
            OsFamily.MACOS -> GenerateIconSetTask.ICNS_FILE
            OsFamily.LINUX, null -> GenerateIconSetTask.PNG_FILE
        }

        /** Directory jpackage creates under `--dest`: `<appName>.app` on macOS, `<appName>` elsewhere. */
        fun appImageDirectoryName(appName: String, os: OsFamily?): String =
            if (os == OsFamily.MACOS) "$appName.app" else appName

        /**
         * Writes the `legal/` tree into [legalDirectory] (which must not exist yet): the `legal/` tree of
         * [runtimeImage], [libraryList], and the license notices of each JAR in [jars]. Returns the number of
         * JARs that carried at least one notice.
         */
        fun stageLegalNotices(runtimeImage: File, libraryList: File, jars: List<File>, legalDirectory: File): Int {
            val runtimeLegal = runtimeImage.resolve(LegalNotices.DIRECTORY)
            if (!runtimeLegal.isDirectory) {
                throw GradleException("The Bundled_Runtime at $runtimeImage has no ${LegalNotices.DIRECTORY}/ directory; run jlinkRuntime again.")
            }
            // copyRecursively follows symbolic links (jlink links duplicate notices on Linux and macOS) and
            // writes plain, writable files.
            runtimeLegal.copyRecursively(legalDirectory.resolve(LegalNotices.RUNTIME_DIRECTORY))
            libraryList.copyTo(legalDirectory.resolve(LegalNotices.LIBRARY_LIST_FILE))

            val thirdParty = legalDirectory.resolve(LegalNotices.THIRD_PARTY_DIRECTORY)
            return jars.count { jar -> extractNotices(jar, thirdParty.resolve(LegalNotices.jarDirectoryName(jar.name))) > 0 }
        }

        private fun extractNotices(jar: File, target: File): Int = ZipFile(jar).use { zip ->
            val entries = zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name }.toList()
            val notices = LegalNotices.noticeFiles(entries)
            notices.forEach { (entryName, fileName) ->
                target.mkdirs()
                zip.getInputStream(zip.getEntry(entryName)).use { input ->
                    target.resolve(fileName).outputStream().use { input.copyTo(it) }
                }
            }
            notices.size
        }

        private fun hostOs(osName: String, osArch: String): OsFamily? = TargetPlatform.detect(osName, osArch)?.os

        /** Registers [TASK_NAME] in [project] over the outputs of [appClasspath] and [jlinkRuntime]. */
        fun register(
            project: Project,
            appClasspath: TaskProvider<AppClasspathTask>,
            jlinkRuntime: TaskProvider<JlinkRuntimeTask>,
            extension: PackagingExtension,
        ): TaskProvider<AppImageTask> =
            PackagingPlugin.registerPackagingTask(project, TASK_NAME, AppImageTask::class.java) {
                description = "Builds the App_Image in build/$OUTPUT_DIRECTORY with the toolchain jpackage from " +
                    "the prepareAppClasspath output and the jlinkRuntime image."
                appInputDirectory.convention(appClasspath.flatMap { it.outputDirectory })
                mainJarName.convention(appClasspath.flatMap { it.mainJarName })
                mainClass.convention(DEFAULT_MAIN_CLASS)
                runtimeImage.convention(jlinkRuntime.flatMap { it.outputDirectory })
                icon.convention(
                    extension.iconDirectory.flatMap { directory ->
                        hostOsName.zip(hostOsArch) { osName, osArch -> directory.file(iconFileName(hostOs(osName, osArch))) }
                    },
                )
                libraryList.convention(project.layout.projectDirectory.file(LIBRARY_LIST_RESOURCE))
                splashImageName.convention(SplashImage.FILE_NAME)
                consoleLauncherName.convention(CONSOLE_LAUNCHER_NAME)
                outputDirectory.convention(project.layout.buildDirectory.dir(OUTPUT_DIRECTORY))
            }
    }
}
