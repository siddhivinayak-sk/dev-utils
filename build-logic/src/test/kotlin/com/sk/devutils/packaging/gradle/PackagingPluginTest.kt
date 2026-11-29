package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.RequiredModules
import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PackagingPluginTest {

    private fun project(dir: File): Project = ProjectBuilder.builder().withProjectDir(dir).build().also {
        it.pluginManager.apply("devutils.packaging")
    }

    private fun Project.checkTask(): CheckPackagingEnvironmentTask =
        tasks.getByName("checkPackagingEnvironment") as CheckPackagingEnvironmentTask

    @Test
    fun `plugin id creates the extension and registers the environment check`(@TempDir dir: File) {
        val project = project(dir)
        assertNotNull(project.extensions.findByType(PackagingExtension::class.java))
        assertTrue(project.plugins.hasPlugin(PackagingPlugin::class.java))
        assertEquals(PackagingPlugin.TASK_GROUP, project.checkTask().group)
    }

    @Test
    fun `packaging tasks take their conventions from the extension and the host`(@TempDir dir: File) {
        val project = project(dir)
        val extension = project.extensions.getByType(PackagingExtension::class.java)
        extension.appVersion.set("2.4.6")
        extension.metadata.vendor.set("ACME")
        extension.metadata.javaOptions.set(listOf("-Xmx1g"))

        val task = project.checkTask()
        assertEquals("2.4.6", task.appVersion.get())
        assertEquals(System.getProperty("os.name"), task.hostOsName.get())
        assertEquals(System.getProperty("os.arch"), task.hostOsArch.get())
        assertEquals("ACME", task.metadata.vendor.get())
        assertEquals(listOf("-Xmx1g"), task.metadata.javaOptions.get())
    }

    @Test
    fun `execution fails with the unsupported-host message`(@TempDir dir: File) {
        val task = project(dir).checkTask().apply {
            appVersion.set("1.0.0")
            hostOsName.set("FreeBSD")
            hostOsArch.set("amd64")
        }
        val message = executionFailure(task)
        assertTrue("FreeBSD" in message && "linux-arm64" in message, message)
    }

    @Test
    fun `execution fails with the VersionMapper rejection message`(@TempDir dir: File) {
        val task = project(dir).checkTask().apply {
            appVersion.set("1.0")
            hostOsName.set("Linux")
            hostOsArch.set("amd64")
        }
        val message = executionFailure(task)
        assertTrue("'1.0'" in message && "MAJOR.MINOR.PATCH" in message, message)
    }

    @Test
    fun `jlinkRuntime links the Required_Module_Set into build runtime with the stripping options`(@TempDir dir: File) {
        val project = project(dir)
        val task = project.tasks.getByName(JlinkRuntimeTask.TASK_NAME) as JlinkRuntimeTask

        assertEquals(PackagingPlugin.TASK_GROUP, task.group)
        assertEquals(RequiredModules.load(), task.requiredModules.get())
        assertEquals(
            listOf("--strip-debug", "--no-header-files", "--no-man-pages", "--strip-native-commands"),
            task.jlinkOptions.get(),
        )
        assertEquals(project.layout.buildDirectory.dir("runtime").get().asFile, task.outputDirectory.get().asFile)
    }

    @Test
    fun `jlink arguments join the modules and end with the output directory`(@TempDir dir: File) {
        val output = dir.resolve("runtime")
        assertEquals(
            listOf("--add-modules", "java.desktop,jdk.jfr", "--strip-debug", "--output", output.absolutePath),
            JlinkRuntimeTask.jlinkArguments(listOf("java.desktop", "jdk.jfr"), listOf("--strip-debug"), output),
        )
    }

    @Test
    fun `generateIconSet reads the source and writes the icon set in the icon directory`(@TempDir dir: File) {
        val project = project(dir)
        project.pluginManager.apply("java")
        val task = project.tasks.getByName(GenerateIconSetTask.TASK_NAME) as GenerateIconSetTask
        val icons = project.layout.settingsDirectory.dir(PackagingPlugin.ICON_DIRECTORY).asFile

        assertEquals(PackagingPlugin.TASK_GROUP, task.group)
        assertEquals(icons.resolve("devutils-source.png"), task.sourceImage.get().asFile)
        assertEquals(icons.resolve("devutils.ico"), task.icoFile.get().asFile)
        assertEquals(icons.resolve("devutils.icns"), task.icnsFile.get().asFile)
        assertEquals(icons.resolve("devutils.png"), task.pngFile.get().asFile)
        assertEquals(
            project.file("src/main/resources/icons/app/devutils.png"),
            task.windowIconResource.get().asFile,
        )
        val processResources = project.tasks.getByName("processResources")
        assertTrue(task in processResources.mustRunAfter.getDependencies(processResources))
        assertTrue(task !in processResources.taskDependencies.getDependencies(processResources))
    }

    @Test
    fun `java options are split on whitespace`() {
        assertEquals(
            listOf("--enable-native-access=ALL-UNNAMED", "-Xmx512m"),
            PackagingPlugin.splitJavaOptions("  --enable-native-access=ALL-UNNAMED \t -Xmx512m "),
        )
        assertEquals(emptyList<String>(), PackagingPlugin.splitJavaOptions("   "))
    }

    /** Runs the task actions directly and returns the message of the failure (searching the cause chain). */
    private fun executionFailure(task: PackagingTask): String {
        val failure = assertThrows(Throwable::class.java) { task.actions.forEach { it.execute(task) } }
        return generateSequence(failure) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
    }
}
