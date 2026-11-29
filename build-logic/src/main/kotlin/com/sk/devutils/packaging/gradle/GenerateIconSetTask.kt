package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.IconSetGenerator
import com.sk.devutils.packaging.model.PlaceholderIcon
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.work.DisableCachingByDefault
import javax.imageio.ImageIO

/**
 * `generateIconSet`: derives the App_Icon_Set from `packaging/icons/devutils-source.png` with
 * [IconSetGenerator] and writes `devutils.ico`, `devutils.icns`, and `devutils.png` next to it, plus the
 * main-window icon resource `src/main/resources/icons/app/devutils.png` (Requirements 5.3, 5.5).
 *
 * The outputs are committed, so the task is run by hand after the source image changes and is not part of
 * `build`. It needs no Host_Platform, App_Version, or toolchain, so it is a plain [DefaultTask].
 */
@DisableCachingByDefault(because = "Writes committed source files; regenerating them takes about a second")
abstract class GenerateIconSetTask : DefaultTask() {

    /** The square source image, at least 1024×1024. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceImage: RegularFileProperty

    @get:OutputFile
    abstract val icoFile: RegularFileProperty

    @get:OutputFile
    abstract val icnsFile: RegularFileProperty

    @get:OutputFile
    abstract val pngFile: RegularFileProperty

    /** Copy of [pngFile] loaded by the application for the window and task-bar icon; skipped when unset. */
    @get:OutputFile
    @get:Optional
    abstract val windowIconResource: RegularFileProperty

    init {
        group = PackagingPlugin.TASK_GROUP
    }

    @TaskAction
    fun generate() {
        val source = sourceImage.get().asFile
        val png = pngFile.get().asFile
        try {
            IconSetGenerator.generate(source, icoFile.get().asFile, icnsFile.get().asFile, png)
        } catch (failure: IllegalArgumentException) {
            throw GradleException(failure.message ?: failure.toString(), failure)
        }
        windowIconResource.orNull?.asFile?.let { resource ->
            resource.parentFile.mkdirs()
            png.copyTo(resource, overwrite = true)
        }
        logger.lifecycle(
            "generateIconSet: wrote {}, {}, and {} ({} px) from {}",
            icoFile.get().asFile, icnsFile.get().asFile, png, IconSetGenerator.LINUX_PNG_SIZE, source,
        )
    }

    companion object {
        const val TASK_NAME = "generateIconSet"
        const val SOURCE_FILE = "devutils-source.png"
        const val ICO_FILE = "devutils.ico"
        const val ICNS_FILE = "devutils.icns"
        const val PNG_FILE = "devutils.png"
        const val WINDOW_ICON_RESOURCE = "src/main/resources/icons/app/devutils.png"

        /** Registers [TASK_NAME] in [project] with the files of `packaging.iconDirectory`. */
        fun register(project: Project, extension: PackagingExtension): TaskProvider<GenerateIconSetTask> =
            project.tasks.register(TASK_NAME, GenerateIconSetTask::class.java) {
                description = "Generates $ICO_FILE, $ICNS_FILE, and $PNG_FILE from $SOURCE_FILE in the icon " +
                    "directory and copies the PNG to $WINDOW_ICON_RESOURCE."
                sourceImage.convention(extension.iconDirectory.file(SOURCE_FILE))
                icoFile.convention(extension.iconDirectory.file(ICO_FILE))
                icnsFile.convention(extension.iconDirectory.file(ICNS_FILE))
                pngFile.convention(extension.iconDirectory.file(PNG_FILE))
            }
    }
}

/**
 * `renderPlaceholderIcon`: renders the [PlaceholderIcon] design to `build/icons/devutils-source.png`.
 *
 * This reproduces the committed placeholder source image. It writes into the build directory so it can never
 * overwrite real artwork in `packaging/icons`; copy the result there and run `generateIconSet` to use it.
 */
@DisableCachingByDefault(because = "Renders one image in well under a second")
abstract class RenderPlaceholderIconTask : DefaultTask() {

    @get:Input
    abstract val size: Property<Int>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    init {
        group = PackagingPlugin.TASK_GROUP
    }

    @TaskAction
    fun render() {
        val output = outputFile.get().asFile
        output.parentFile.mkdirs()
        check(ImageIO.write(PlaceholderIcon.render(size.get()), "png", output)) { "No ImageIO PNG writer is available" }
        logger.lifecycle("renderPlaceholderIcon: wrote {} ({} px)", output, size.get())
    }

    companion object {
        const val TASK_NAME = "renderPlaceholderIcon"
        const val OUTPUT_PATH = "icons/${GenerateIconSetTask.SOURCE_FILE}"

        fun register(project: Project): TaskProvider<RenderPlaceholderIconTask> =
            project.tasks.register(TASK_NAME, RenderPlaceholderIconTask::class.java) {
                description = "Renders the placeholder App_Icon_Set source image to build/$OUTPUT_PATH."
                size.convention(PlaceholderIcon.DEFAULT_SIZE)
                outputFile.convention(project.layout.buildDirectory.file(OUTPUT_PATH))
            }
    }
}
