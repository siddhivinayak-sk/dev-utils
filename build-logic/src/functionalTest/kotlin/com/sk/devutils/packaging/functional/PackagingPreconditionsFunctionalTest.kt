package com.sk.devutils.packaging.functional

import com.sk.devutils.packaging.gradle.HostPlatformProperties
import com.sk.devutils.packaging.model.TargetPlatform
import com.sk.devutils.packaging.model.VersionMapper
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * Requirements 1.6 and 6.2 through a real Gradle build: an unsupported Host_Platform (simulated with the
 * [HostPlatformProperties] Gradle properties) and an invalid App_Version (`-PappVersion=...`) fail the packaging
 * task with the unsupported-host message and the `VersionMapper` message.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PackagingPreconditionsFunctionalTest {

    private lateinit var fixture: FixtureProject

    @BeforeAll
    fun createFixture() {
        fixture = FixtureProject.create("packaging-preconditions")
    }

    @ParameterizedTest(name = "{0} on {1} / {2}")
    @CsvSource(
        "checkPackagingEnvironment, FreeBSD, amd64",
        "jlinkRuntime, FreeBSD, amd64",
        "checkPackagingEnvironment, Windows 11, aarch64",
    )
    fun `an unsupported host fails with the supported target list`(task: String, osName: String, osArch: String) {
        val result = fixture.runner(
            task,
            "-P${HostPlatformProperties.OS_NAME_PROPERTY}=$osName",
            "-P${HostPlatformProperties.OS_ARCH_PROPERTY}=$osArch",
        ).buildAndFail()

        assertEquals(TaskOutcome.FAILED, result.task(":$task")?.outcome, result.output)
        val output = result.normalizedOutput
        assertTrue(TargetPlatform.unsupportedHostMessage(osName, osArch) in output, result.output)
        TargetPlatform.entries.forEach { assertTrue(it.token in output, "missing ${it.token}:\n${result.output}") }
    }

    @ParameterizedTest(name = "appVersion={0}")
    @ValueSource(strings = ["1.0", "1.0.0-", "256.0.0", "0.9.0"])
    fun `an invalid appVersion fails with the VersionMapper message`(appVersion: String) {
        val expected = VersionMapper.map(appVersion) as VersionMapper.Outcome.Rejected

        val result = fixture.runner("checkPackagingEnvironment", "-PappVersion=$appVersion").buildAndFail()

        assertEquals(TaskOutcome.FAILED, result.task(":checkPackagingEnvironment")?.outcome, result.output)
        assertTrue(expected.message in result.normalizedOutput, result.output)
    }
}
