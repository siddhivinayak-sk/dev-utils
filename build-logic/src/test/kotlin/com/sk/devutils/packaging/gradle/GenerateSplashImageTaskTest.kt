package com.sk.devutils.packaging.gradle

import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import javax.imageio.ImageIO

class GenerateSplashImageTaskTest {

    private fun project(dir: File): Project = ProjectBuilder.builder().withProjectDir(dir).build().also {
        it.pluginManager.apply("java")
        it.pluginManager.apply("devutils.packaging")
    }

    private fun Project.splashTask(): GenerateSplashImageTask =
        tasks.getByName(GenerateSplashImageTask.TASK_NAME) as GenerateSplashImageTask

    @Test
    fun `task writes to build generated splash and feeds the class path task`(@TempDir dir: File) {
        val project = project(dir)
        val task = project.splashTask()
        val classpath = project.tasks.getByName(AppClasspathTask.TASK_NAME) as AppClasspathTask

        assertEquals(project.layout.buildDirectory.dir("generated/splash").get().asFile, task.outputDirectory.get().asFile)
        assertEquals(task.outputDirectory.get().asFile, classpath.splashImageDirectory.get().asFile)
    }

    @Test
    fun `task renders the standard and the high dpi image`(@TempDir dir: File) {
        val task = project(dir).splashTask().apply {
            appName.set("Dev Utils")
            appVersion.set("1.1.0")
        }

        task.actions.forEach { it.execute(task) }

        val output = task.outputDirectory.get().asFile
        assertEquals(setOf("splash.png", "splash@2x.png"), output.list()!!.toSet())
        assertEquals(480 to 270, ImageIO.read(output.resolve("splash.png")).let { it.width to it.height })
        assertEquals(960 to 540, ImageIO.read(output.resolve("splash@2x.png")).let { it.width to it.height })
    }
}
