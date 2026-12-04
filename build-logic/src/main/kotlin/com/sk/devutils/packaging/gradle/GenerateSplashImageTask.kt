package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.SplashImage
import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.work.DisableCachingByDefault
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

@DisableCachingByDefault(because = "Renders two small images in well under a second")
abstract class GenerateSplashImageTask : DefaultTask() {

    @get:Input
    abstract val appName: Property<String>

    @get:Input
    abstract val appVersion: Property<String>

    /** Logo drawn at the right side of the splash; skipped when unset or the file is missing. */
    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val logoImage: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    init {
        group = PackagingPlugin.TASK_GROUP
    }

    @TaskAction
    fun generate() {
        val directory = outputDirectory.get().asFile.apply { mkdirs() }
        val name = appName.get()
        val version = appVersion.get()
        val logo = logoImage.orNull?.asFile?.takeIf { it.isFile }?.let { ImageIO.read(it) }
        write(SplashImage.render(name, version, logo = logo), directory.resolve(SplashImage.FILE_NAME))
        write(SplashImage.renderHighDpi(name, version, logo), directory.resolve(SplashImage.HIGH_DPI_FILE_NAME))
        logger.lifecycle("generateSplashImage: wrote {} and {} to {}", SplashImage.FILE_NAME, SplashImage.HIGH_DPI_FILE_NAME, directory)
    }

    private fun write(image: BufferedImage, file: File) {
        check(ImageIO.write(image, "png", file)) { "No ImageIO PNG writer is available" }
    }

    companion object {
        const val TASK_NAME = "generateSplashImage"
        const val OUTPUT_DIRECTORY = "generated/splash"

        fun register(project: Project, extension: PackagingExtension): TaskProvider<GenerateSplashImageTask> =
            project.tasks.register(TASK_NAME, GenerateSplashImageTask::class.java) {
                description = "Renders ${SplashImage.FILE_NAME} and ${SplashImage.HIGH_DPI_FILE_NAME} with the application " +
                    "name and version to build/$OUTPUT_DIRECTORY."
                appName.convention(extension.metadata.appName)
                appVersion.convention(extension.appVersion)
                logoImage.convention(extension.iconDirectory.file(GenerateIconSetTask.SOURCE_FILE))
                outputDirectory.convention(project.layout.buildDirectory.dir(OUTPUT_DIRECTORY))
            }
    }
}
