package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.OsFamily
import com.sk.devutils.packaging.model.VersionMapper
import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AppImageTaskTest {

    private fun project(dir: File): Project = ProjectBuilder.builder().withProjectDir(dir).build().also {
        it.pluginManager.apply("java")
        it.pluginManager.apply("devutils.packaging")
        it.extensions.getByType(PackagingExtension::class.java).jdkToolchainVersion.set(Runtime.version().feature())
    }

    private fun Project.appImageTask(): AppImageTask = tasks.getByName(AppImageTask.TASK_NAME) as AppImageTask

    private val dir = File("/work")

    private fun spec(os: OsFamily) = AppImageTask.AppImageSpec(
        os = os,
        appName = "Dev Utils",
        appVersion = "1.2.3",
        inputDirectory = dir.resolve("input"),
        mainJar = "dev-utils-1.2.3-plain.jar",
        mainClass = AppImageTask.DEFAULT_MAIN_CLASS,
        runtimeImage = dir.resolve("runtime"),
        javaOptions = listOf("--enable-native-access=ALL-UNNAMED", "-Xmx1g"),
        icon = dir.resolve("devutils.ico"),
        vendor = "SK",
        copyright = "Copyright 2026 SK",
        description = "Developer utilities",
        macBundleId = "com.sk.devutils",
        appContent = listOf(dir.resolve("legal")),
        consoleLauncherName = "dev-utils-console",
        consoleLauncherProperties = dir.resolve("dev-utils-console.properties"),
        destination = dir.resolve("jpackage"),
    )

    private fun commonArguments(): List<String> = listOf(
        "--type", "app-image",
        "--name", "Dev Utils",
        "--app-version", "1.2.3",
        "--input", dir.resolve("input").absolutePath,
        "--main-jar", "dev-utils-1.2.3-plain.jar",
        "--main-class", "com.sk.devutils.app.MainKt",
        "--runtime-image", dir.resolve("runtime").absolutePath,
        "--java-options", "--enable-native-access=ALL-UNNAMED",
        "--java-options", "-Xmx1g",
        "--icon", dir.resolve("devutils.ico").absolutePath,
        "--vendor", "SK",
        "--copyright", "Copyright 2026 SK",
        "--description", "Developer utilities",
        "--app-content", dir.resolve("legal").absolutePath,
        "--dest", dir.resolve("jpackage").absolutePath,
    )

    @Test
    fun `windows arguments add the console launcher`() {
        assertEquals(
            commonArguments() + listOf("--add-launcher", "dev-utils-console=" + dir.resolve("dev-utils-console.properties").absolutePath),
            AppImageTask.jpackageArguments(spec(OsFamily.WINDOWS)),
        )
        assertEquals("win-console=true\n", AppImageTask.consoleLauncherProperties())
    }

    @Test
    fun `macos arguments add the package name and identifier`() {
        assertEquals(
            commonArguments() + listOf("--mac-package-name", "Dev Utils", "--mac-package-identifier", "com.sk.devutils"),
            AppImageTask.jpackageArguments(spec(OsFamily.MACOS)),
        )
    }

    @Test
    fun `linux arguments add nothing platform specific`() {
        assertEquals(commonArguments(), AppImageTask.jpackageArguments(spec(OsFamily.LINUX)))
    }

    @Test
    fun `splash image adds one splash java option resolved from the app directory`() {
        val arguments = AppImageTask.jpackageArguments(spec(OsFamily.LINUX).copy(splashImage = "splash.png"))

        val withoutSplash = commonArguments()
        val index = withoutSplash.indexOf("-Xmx1g") + 1
        val expected = withoutSplash.take(index) + listOf("--java-options", "-splash:\$APPDIR/splash.png") + withoutSplash.drop(index)
        assertEquals(expected, arguments)
    }

    @Test
    fun `splash option is part of every platform and absent without a splash image`() {
        OsFamily.entries.forEach { os ->
            val withSplash = AppImageTask.jpackageArguments(spec(os).copy(splashImage = "splash.png"))
            val withoutSplash = AppImageTask.jpackageArguments(spec(os))
            assertEquals(1, withSplash.count { it.startsWith("-splash:") }, os.name)
            assertEquals(0, withoutSplash.count { it.startsWith("-splash:") }, os.name)
        }
    }

    @Test
    fun `splash image name defaults to the generated splash file`(@TempDir projectDir: File) {
        assertEquals("splash.png", project(projectDir).appImageTask().splashImageName.get())
    }

    @Test
    fun `app image version is numeric on every host`() {
        val mapped = VersionMapper.map("1.2.3-rc.1") as VersionMapper.Outcome.Mapped
        OsFamily.entries.forEach { assertEquals("1.2.3", AppImageTask.appImageVersion(mapped, it), it.name) }
    }

    @Test
    fun `task consumes the class path and runtime outputs and writes to build jpackage`(@TempDir projectDir: File) {
        val project = project(projectDir)
        val task = project.appImageTask()
        val build = project.layout.buildDirectory.get().asFile

        assertEquals(PackagingPlugin.TASK_GROUP, task.group)
        assertEquals(build.resolve("jpackage-input"), task.appInputDirectory.get().asFile)
        assertEquals(build.resolve("runtime"), task.runtimeImage.get().asFile)
        assertEquals(build.resolve("jpackage"), task.outputDirectory.get().asFile)
        assertEquals("${project.name}.jar", task.mainJarName.get())
        assertEquals(project.file("src/main/resources/about/third-party-licenses.properties"), task.libraryList.get().asFile)

        val dependencies = task.taskDependencies.getDependencies(task).map { it.name }
        assertTrue(AppClasspathTask.TASK_NAME in dependencies && JlinkRuntimeTask.TASK_NAME in dependencies, dependencies.toString())
    }

    @Test
    fun `icon and image directory follow the host`(@TempDir projectDir: File) {
        val project = project(projectDir)
        val task = project.appImageTask()
        val icons = project.layout.settingsDirectory.dir(PackagingPlugin.ICON_DIRECTORY).asFile
        val dest = project.layout.buildDirectory.dir("jpackage").get().asFile
        task.metadata.appName.set("Dev Utils")

        task.hostOsName.set("Windows 11"); task.hostOsArch.set("amd64")
        assertEquals(icons.resolve("devutils.ico"), task.icon.get().asFile)
        assertEquals(dest.resolve("Dev Utils"), task.appImageDirectory.get().asFile)

        task.hostOsName.set("Mac OS X"); task.hostOsArch.set("aarch64")
        assertEquals(icons.resolve("devutils.icns"), task.icon.get().asFile)
        assertEquals(dest.resolve("Dev Utils.app"), task.appImageDirectory.get().asFile)

        task.hostOsName.set("Linux"); task.hostOsArch.set("amd64")
        assertEquals(icons.resolve("devutils.png"), task.icon.get().asFile)
        assertEquals(dest.resolve("Dev Utils"), task.appImageDirectory.get().asFile)
    }

    @Test
    fun `legal staging copies runtime notices, the library list, and jar notices`(@TempDir root: File) {
        val runtime = root.resolve("runtime").apply { resolve("legal/java.base").mkdirs() }
        runtime.resolve("legal/java.base/LICENSE").writeText("GPLv2 with CPE")
        val libraryList = root.resolve("third-party-licenses.properties").apply { writeText("library.1.name=X\n") }
        val withNotices = jar(root.resolve("flatlaf-3.8.jar"), "META-INF/LICENSE" to "Apache", "META-INF/NOTICE.txt" to "notice", "a.class" to "")
        val withoutNotices = jar(root.resolve("plain.jar"), "META-INF/MANIFEST.MF" to "Manifest-Version: 1.0")
        val legal = root.resolve("out/legal")

        val count = AppImageTask.stageLegalNotices(runtime, libraryList, listOf(withNotices, withoutNotices), legal)

        assertEquals(1, count)
        assertEquals("GPLv2 with CPE", legal.resolve("runtime/java.base/LICENSE").readText())
        assertEquals("library.1.name=X\n", legal.resolve("third-party-licenses.properties").readText())
        assertEquals("Apache", legal.resolve("third-party/flatlaf-3.8/LICENSE").readText())
        assertEquals("notice", legal.resolve("third-party/flatlaf-3.8/NOTICE.txt").readText())
        assertEquals(setOf("flatlaf-3.8"), legal.resolve("third-party").list()!!.toSet())
    }

    private fun jar(file: File, vararg entries: Pair<String, String>): File = file.also {
        ZipOutputStream(it.outputStream()).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
            }
        }
    }
}
