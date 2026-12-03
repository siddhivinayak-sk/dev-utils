package com.sk.devutils.packaging.gradle

import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AppClasspathTaskTest {

    private fun project(dir: File, withJava: Boolean = true): Project =
        ProjectBuilder.builder().withProjectDir(dir).build().also {
            if (withJava) it.pluginManager.apply("java")
            it.pluginManager.apply("devutils.packaging")
            it.extensions.getByType(PackagingExtension::class.java).jdkToolchainVersion.set(Runtime.version().feature())
        }

    private fun Project.classpathTask(): AppClasspathTask = tasks.getByName(AppClasspathTask.TASK_NAME) as AppClasspathTask

    private fun jar(dir: File, name: String, vararg entries: String): File = dir.resolve(name).also { file ->
        file.parentFile.mkdirs()
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { zip.putNextEntry(ZipEntry(it)); zip.closeEntry() }
        }
    }

    /** A task on a Windows x64 host with every input replaced by real JAR files under [dir]/in. */
    private fun configuredTask(dir: File, duckdbJar: Boolean = true, webpEntry: String = "native/Windows/x86_64/webp-imageio.dll") =
        project(dir.resolve("project")).classpathTask().apply {
            val input = dir.resolve("in")
            appVersion.set("1.0.0")
            hostOsName.set("Windows 11")
            hostOsArch.set("amd64")
            applicationJar.set(jar(input, "dev-utils-1.0.0-plain.jar", "com/sk/devutils/app/MainKt.class"))
            val webp = jar(input, "webp-imageio-0.9.0.jar", "native/Windows/x86/webp-imageio.dll", webpEntry)
            dependencyJars.setFrom(jar(input, "crypto-core-1.0.0.jar", "a.class"), webp)
            excludedDuckdbCoordinates.set(listOf("org.duckdb:duckdb_jdbc:2.0.1.0"))
            duckdbVersion.set("2.0.1.0")
            duckdbPlatformJar.setFrom(
                if (duckdbJar) listOf(jar(input, "duckdb_jdbc-2.0.1.0-windows_amd64.jar", "libduckdb_java.so_windows_amd64")) else emptyList(),
            )
            webpImageioJar.setFrom(webp)
            webpImageioCoordinates.set(listOf("com.github.usefulness:webp-imageio:0.9.0"))
        }

    private fun AppClasspathTask.run() = actions.forEach { it.execute(this) }

    private fun executionFailure(task: AppClasspathTask): String {
        val failure = assertThrows(Throwable::class.java) { task.run() }
        return generateSequence(failure) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
    }

    @Test
    fun `task is registered with the java plugin and writes to build jpackage-input`(@TempDir dir: File) {
        val project = project(dir)
        val task = project.classpathTask()
        assertEquals(PackagingPlugin.TASK_GROUP, task.group)
        assertEquals(project.layout.buildDirectory.dir("jpackage-input").get().asFile, task.outputDirectory.get().asFile)
        assertEquals("${project.name}.jar", task.mainJarName.get())
    }

    @Test
    fun `task is not registered without the java plugin`(@TempDir dir: File) {
        assertNull(project(dir, withJava = false).tasks.findByName(AppClasspathTask.TASK_NAME))
    }

    @Test
    fun `copies the plain jar, dependencies, and platform jar and removes stale files`(@TempDir dir: File) {
        val task = configuredTask(dir)
        val output = task.outputDirectory.get().asFile.apply { mkdirs() }
        output.resolve("duckdb_jdbc-2.0.1.0.jar").writeText("stale")

        task.run()

        assertEquals(
            setOf(
                "dev-utils-1.0.0-plain.jar", "crypto-core-1.0.0.jar", "webp-imageio-0.9.0.jar",
                "duckdb_jdbc-2.0.1.0-windows_amd64.jar",
            ),
            output.list()!!.toSet(),
        )
    }

    @Test
    fun `copies the splash images next to the jars`(@TempDir dir: File) {
        val splash = dir.resolve("splash").apply { mkdirs() }
        splash.resolve("splash.png").writeText("png")
        splash.resolve("splash@2x.png").writeText("png2x")
        val task = configuredTask(dir).apply { splashImageDirectory.set(splash) }

        task.run()

        val output = task.outputDirectory.get().asFile
        assertEquals("png", output.resolve("splash.png").readText())
        assertEquals("png2x", output.resolve("splash@2x.png").readText())
    }

    @Test
    fun `fails naming duckdb, its version, and the target when the platform jar is missing`(@TempDir dir: File) {
        val message = executionFailure(configuredTask(dir, duckdbJar = false))
        listOf("org.duckdb:duckdb_jdbc", "2.0.1.0", "windows-x64", "windows_amd64").forEach { assertTrue(it in message, message) }
    }

    @Test
    fun `fails naming webp-imageio, its version, and the target when the host native entry is missing`(@TempDir dir: File) {
        val message = executionFailure(configuredTask(dir, webpEntry = "native/Linux/x86_64/libwebp-imageio.so"))
        listOf("com.github.usefulness:webp-imageio", "0.9.0", "windows-x64", "native/Windows/x86_64/")
            .forEach { assertTrue(it in message, message) }
    }

    @Test
    fun `fails when the runtime driver version differs from duckdbVersion`(@TempDir dir: File) {
        val task = configuredTask(dir).apply { excludedDuckdbCoordinates.set(listOf("org.duckdb:duckdb_jdbc:1.4.0")) }
        val message = executionFailure(task)
        assertTrue("1.4.0" in message && "duckdbVersion=2.0.1.0" in message, message)
    }
}
