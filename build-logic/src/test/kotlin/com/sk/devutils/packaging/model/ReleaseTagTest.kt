package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ReleaseTagTest {

    private val appVersion = SemanticVersion.parse("1.1.0").getOrThrow()

    @Test
    fun `parse accepts the bare tag and the full ref`(): Unit {
        assertEquals(SemanticVersion(1, 2, 0), ReleaseTag.parse("dev-utils-v1.2.0").getOrThrow())
        assertEquals(SemanticVersion(1, 2, 0, "rc.1"), ReleaseTag.parse("refs/tags/dev-utils-v1.2.0-rc.1").getOrThrow())
        assertTrue(ReleaseTag.parse("v1.2.0").isFailure)
        assertTrue(ReleaseTag.parse("dev-utils-v1.2").isFailure)
    }

    @Test
    fun `check shows both versions on mismatch`(): Unit {
        assertEquals(appVersion, ReleaseTag.check("dev-utils-v1.1.0", appVersion).getOrThrow())
        val message = ReleaseTag.check("dev-utils-v1.2.0", appVersion).exceptionOrNull()!!.message!!
        assertTrue(message.startsWith("Release tag dev-utils-v1.2.0 has version 1.2.0 but appVersion is 1.1.0"), message)
        assertTrue(ReleaseTag.check(null, appVersion).isFailure)
    }

    @Test
    fun `name and parse round-trip release and pre-release versions`(): Unit {
        val release = SemanticVersion(1, 0, 0)
        val preRelease = SemanticVersion(1, 2, 0, "rc.1")
        assertEquals("dev-utils-v1.0.0", ReleaseTag.name(release))
        assertEquals("dev-utils-v1.2.0-rc.1", ReleaseTag.name(preRelease))
        assertEquals(release, ReleaseTag.parse(ReleaseTag.name(release)).getOrThrow())
        assertEquals(preRelease, ReleaseTag.parse(ReleaseTag.name(preRelease)).getOrThrow())
    }

    @Test
    fun `check accepts a matching tag given as ref name, full ref, or with surrounding whitespace`(): Unit {
        val release = SemanticVersion.parse("1.0.0").getOrThrow()
        assertEquals(release, ReleaseTag.check("dev-utils-v1.0.0", release).getOrThrow())
        assertEquals(release, ReleaseTag.check("refs/tags/dev-utils-v1.0.0", release).getOrThrow())
        assertEquals(release, ReleaseTag.check("  dev-utils-v1.0.0\n", release).getOrThrow())

        val preRelease = SemanticVersion.parse("1.2.0-rc.1").getOrThrow()
        assertEquals(preRelease, ReleaseTag.check("dev-utils-v1.2.0-rc.1", preRelease).getOrThrow())
    }

    @Test
    fun `check rejects a tag whose pre-release suffix differs from appVersion`(): Unit {
        val message = ReleaseTag.check(" refs/tags/dev-utils-v1.1.0-rc.1 ", appVersion).exceptionOrNull()!!.message!!
        assertTrue("1.1.0-rc.1" in message && "appVersion is 1.1.0" in message, message)
        // The message names the tag to create for the current appVersion and the appVersion to set for the tag.
        assertTrue("dev-utils-v1.1.0." in message && "appVersion=1.1.0-rc.1" in message, message)

        val reverse = ReleaseTag.check("dev-utils-v1.1.0", SemanticVersion(1, 1, 0, "rc.1")).exceptionOrNull()!!.message!!
        assertTrue("has version 1.1.0 but appVersion is 1.1.0-rc.1" in reverse, reverse)
    }

    @ParameterizedTest
    @ValueSource(strings = ["v1.0.0", "dev-utils-1.0.0", "devutils-v1.0.0", "refs/tags/refs/tags/dev-utils-v1.0.0", "", "   "])
    fun `parse rejects tags without the dev-utils-v prefix`(tag: String): Unit {
        val error = ReleaseTag.parse(tag).exceptionOrNull()
        assertTrue(error is IllegalArgumentException, error.toString())
        val message = error!!.message!!
        assertTrue("Release tag '$tag' is malformed" in message, message)
        assertTrue("expected dev-utils-vMAJOR.MINOR.PATCH[-PRERELEASE]" in message, message)
        assertTrue("does not start with 'dev-utils-v'" in message, message)
    }

    @ParameterizedTest
    @ValueSource(strings = ["dev-utils-v1.0", "dev-utils-v", "dev-utils-v1.0.0-", "dev-utils-v01.0.0", "dev-utils-v1.0.0 extra"])
    fun `parse rejects tags whose version is invalid and shows the version text`(tag: String): Unit {
        val message = ReleaseTag.parse(tag).exceptionOrNull()!!.message!!
        assertTrue("Release tag '$tag' is malformed" in message, message)
        assertTrue("'${tag.removePrefix("dev-utils-v")}' is not a valid version" in message, message)
    }

    @Test
    fun `check reports a malformed tag before comparing versions`(): Unit {
        val message = ReleaseTag.check("v1.1.0", appVersion).exceptionOrNull()!!.message!!
        assertTrue("Release tag 'v1.1.0' is malformed" in message, message)
        assertTrue("appVersion is" !in message, message)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", " ", "\n"])
    fun `check rejects a missing or blank tag and shows how to pass it`(tag: String): Unit {
        for (rawTag in listOf(tag, null)) {
            val message = ReleaseTag.check(rawTag, appVersion).exceptionOrNull()!!.message!!
            assertTrue(message.startsWith("No release tag given"), message)
            assertTrue("-PreleaseTag=dev-utils-v1.1.0" in message, message)
        }
    }
}
