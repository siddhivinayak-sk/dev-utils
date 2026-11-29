package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.LauncherVerifier.LaunchResult
import com.sk.devutils.packaging.model.RequiredModules
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class VerifyPackageTaskTest {

    private val java: String = ProcessHandle.current().info().command().orElseThrow()

    @Test
    fun `verifyPackage depends on appImage and takes its expectations from appImage and jlinkRuntime`(@TempDir dir: File) {
        val project = ProjectBuilder.builder().withProjectDir(dir).build()
        project.pluginManager.apply("java")
        project.pluginManager.apply("devutils.packaging")
        project.extensions.getByType(PackagingExtension::class.java).metadata.appName.set("Dev Utils")
        val task = project.tasks.getByName(VerifyPackageTask.TASK_NAME) as VerifyPackageTask
        val appImage = project.tasks.getByName(AppImageTask.TASK_NAME) as AppImageTask

        assertTrue(appImage in task.taskDependencies.getDependencies(task))
        assertEquals(PackagingPlugin.TASK_GROUP, task.group)
        assertEquals(appImage.appImageDirectory.get().asFile, task.appImageDirectory.get().asFile)
        assertEquals(AppImageTask.CONSOLE_LAUNCHER_NAME, task.consoleLauncherName.get())
        assertEquals(AppImageTask.DEFAULT_MAIN_CLASS, task.mainClass.get())
        assertEquals(RequiredModules.load(), task.requiredModules.get())
        assertEquals(90L, task.timeoutSeconds.get())
    }

    @Test
    fun `launcher process captures the exit code and standard error`(@TempDir dir: File) {
        val program = source(dir, "Fail", """System.out.println("out-line"); System.err.println("step: x"); System.exit(3);""")
        val result = LauncherProcess.run(listOf(java, program.absolutePath), dir, mapOf("DEV_UTILS_DATA_DIR" to "d"), dir, "fail", 60)

        result as LaunchResult.Exited
        assertEquals(3, result.exitCode)
        assertEquals("out-line", result.stdout.trim())
        assertEquals("step: x", result.stderr.trim())
    }

    @Test
    fun `launcher process passes the environment and is stopped after the timeout`(@TempDir dir: File) {
        val env = source(dir, "Env", """System.out.println(System.getenv("DEV_UTILS_DATA_DIR"));""")
        val exited = LauncherProcess.run(listOf(java, env.absolutePath), dir, mapOf("DEV_UTILS_DATA_DIR" to "data-dir"), dir, "env", 60)
        assertEquals("data-dir", exited.stdout.trim())

        val sleep = source(dir, "Sleep", """System.out.println("started"); System.out.flush(); Thread.sleep(120_000);""")
        val started = System.nanoTime()
        val result = LauncherProcess.run(listOf(java, sleep.absolutePath), dir, emptyMap(), dir, "sleep", 5)
        val seconds = (System.nanoTime() - started) / 1_000_000_000.0

        assertTrue(result is LaunchResult.TimedOut, result.toString())
        assertTrue(seconds < 30, "took $seconds s")
    }

    /** A single-file Java program run by the source launcher (`java Name.java`). */
    private fun source(dir: File, name: String, body: String): File = dir.resolve("$name.java").apply {
        writeText("public class $name { public static void main(String[] args) throws Exception { $body } }")
    }
}
