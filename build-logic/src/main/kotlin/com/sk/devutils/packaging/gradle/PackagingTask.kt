package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.SemanticVersion
import com.sk.devutils.packaging.model.TargetPlatform
import com.sk.devutils.packaging.model.VersionMapper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.TaskAction
import org.gradle.jvm.toolchain.JavaLauncher
import org.gradle.process.ExecOperations
import javax.inject.Inject

/** Values every packaging step needs, resolved and validated when the task executes. */
class PackagingContext(
    /** The detected Host_Platform; packages are always built for the host. */
    val hostPlatform: TargetPlatform,
    /** The validated App_Version and its per-format mapping. */
    val mappedVersion: VersionMapper.Outcome.Mapped,
    /** `jlink`, `jpackage`, and `jdeps` from the Java 25 toolchain. */
    val tools: ToolchainTools,
) {
    val appVersion: SemanticVersion get() = mappedVersion.version

    /** The App_Version string accepted by [format]. */
    fun versionFor(format: InstallerFormat): String = mappedVersion.byFormat.getValue(format)
}

/**
 * Base class of every packaging task registered by [PackagingPlugin].
 *
 * Before [packagingAction] runs, the task detects the Host_Platform (failing with the unsupported-host message,
 * Requirement 1.6), validates [appVersion] with `VersionMapper` (failing with its rejection message,
 * Requirements 6.1–6.4), and locates the toolchain tools (Requirement 10.3). All inputs are typed properties and
 * no `Project` is touched at execution time, so subclasses stay configuration-cache compatible as long as they
 * follow the same rule.
 */
abstract class PackagingTask : DefaultTask() {

    /** App_Version; convention: `packaging.appVersion`. */
    @get:Input
    abstract val appVersion: Property<String>

    /** JVM `os.name` of the host; an input so packages are rebuilt on a different host. */
    @get:Input
    abstract val hostOsName: Property<String>

    /** JVM `os.arch` of the host. */
    @get:Input
    abstract val hostOsArch: Property<String>

    /** Java toolchain launcher; convention: `packaging.javaLauncher`. */
    @get:Nested
    abstract val javaLauncher: Property<JavaLauncher>

    /** Injected service for running the toolchain tools from subclasses. */
    @get:Inject
    abstract val execOperations: ExecOperations

    init {
        group = PackagingPlugin.TASK_GROUP
    }

    @TaskAction
    fun runPackagingTask() {
        packagingAction(resolveContext())
    }

    /** The task's work, called with the validated [PackagingContext]. */
    protected abstract fun packagingAction(context: PackagingContext)

    private fun resolveContext(): PackagingContext {
        val platform = PackagingPreconditions.hostPlatform(hostOsName.get(), hostOsArch.get()).orFail()
        val mapped = PackagingPreconditions.mappedVersion(appVersion.get()).orFail()
        val javaHome = javaLauncher.get().metadata.installationPath.asFile
        return PackagingContext(platform, mapped, ToolchainTools(javaHome, platform.os))
    }

    private fun <T> Result<T>.orFail(): T = getOrElse { throw GradleException(it.message ?: it.toString()) }
}
