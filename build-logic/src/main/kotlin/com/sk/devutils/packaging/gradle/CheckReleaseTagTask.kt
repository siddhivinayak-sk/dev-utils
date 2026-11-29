package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.ReleaseTag
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.work.DisableCachingByDefault

/**
 * `checkReleaseTag`: fails unless `-PreleaseTag` is the Release_Tag `dev-utils-v<App_Version>` of the current
 * App_Version (Requirement 12.5). The mismatch message shows both versions.
 *
 * The App_Version is validated with [PackagingPreconditions.mappedVersion] first, so a tag cannot publish a
 * version the installers would reject. The tag may be given as `github.ref_name` (`dev-utils-v1.2.0`) or as
 * `github.ref` (`refs/tags/dev-utils-v1.2.0`); see [ReleaseTag.parse]. The task needs no Host_Platform and no
 * toolchain, so it runs on any runner. It declares no outputs and therefore runs every time; both inputs are
 * providers, so it is configuration-cache compatible.
 */
@DisableCachingByDefault(because = "Validation task without outputs")
abstract class CheckReleaseTagTask : DefaultTask() {

    /** App_Version; convention: `packaging.appVersion`. */
    @get:Input
    abstract val appVersion: Property<String>

    /** Release_Tag; convention: the `releaseTag` Gradle property. Missing values fail at execution. */
    @get:Input
    @get:Optional
    abstract val releaseTag: Property<String>

    init {
        group = PackagingPlugin.TASK_GROUP
    }

    @TaskAction
    fun checkTag() {
        val version = PackagingPreconditions.mappedVersion(appVersion.get())
            .getOrElse { throw GradleException(it.message ?: it.toString()) }
            .version
        val tagVersion = ReleaseTag.check(releaseTag.orNull, version)
            .getOrElse { throw GradleException(it.message ?: it.toString()) }
        logger.lifecycle("{}: release tag {} matches appVersion {}", name, ReleaseTag.name(tagVersion), version)
    }

    companion object {
        const val TASK_NAME = "checkReleaseTag"

        /** Gradle property holding the Release_Tag (`-PreleaseTag=dev-utils-v1.2.0`). */
        const val RELEASE_TAG_PROPERTY = "releaseTag"

        fun register(project: Project, extension: PackagingExtension): TaskProvider<CheckReleaseTagTask> =
            project.tasks.register(TASK_NAME, CheckReleaseTagTask::class.java) {
                description = "Checks that -P$RELEASE_TAG_PROPERTY=${ReleaseTag.PREFIX}<version> matches appVersion."
                appVersion.convention(extension.appVersion)
                releaseTag.convention(project.providers.gradleProperty(RELEASE_TAG_PROPERTY))
            }
    }
}
