package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.TargetPlatform
import com.sk.devutils.packaging.model.VersionMapper

/**
 * Checks every packaging task performs before doing any work (Requirements 1.6, 6.1–6.4).
 * Gradle-free so the messages are unit tested directly; [PackagingTask] turns failures into Gradle errors.
 */
object PackagingPreconditions {

    /** The Host_Platform for the JVM `os.name` / `os.arch` values, or a failure with the unsupported-host message. */
    fun hostPlatform(osName: String, osArch: String): Result<TargetPlatform> =
        TargetPlatform.detect(osName, osArch)?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException(TargetPlatform.unsupportedHostMessage(osName, osArch)))

    /** The App_Version mapped for every installer format, or a failure with the `VersionMapper` rejection message. */
    fun mappedVersion(appVersion: String): Result<VersionMapper.Outcome.Mapped> =
        when (val outcome = VersionMapper.map(appVersion)) {
            is VersionMapper.Outcome.Mapped -> Result.success(outcome)
            is VersionMapper.Outcome.Rejected -> Result.failure(IllegalStateException(outcome.message))
        }
}
