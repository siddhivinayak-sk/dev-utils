package com.sk.devutils.packaging.model

import com.sk.devutils.packaging.model.ArtifactNamer.ArtifactCoordinates
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * **Validates: Requirements 11.1, 11.2, 11.3**
 */
@DisplayName(
    "Feature: desktop-packaging, Property 6: For all combinations of valid App_Version, Target_Platform, and " +
        "artifact format, ArtifactNamer.name produces a name matching dev-utils-<version>-<platform>.<extension> " +
        "from which ArtifactNamer.parse recovers the App_Version, Target_Platform, and format unchanged " +
        "(Validates: Requirements 11.1, 11.2, 11.3)",
)
class ArtifactNameRoundTripPropertyTest {

    @Test
    @OptIn(ExperimentalKotest::class)
    fun nameHasExpectedShapeAndParsesBackToTheSameCoordinates(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 1000), coordinatesArb) { coords ->
            val name = ArtifactNamer.name(coords.version, coords.platform, coords.format)
            val extension = ArtifactNamer.extension(coords.format)

            assertTrue(extension in REQUIRED_EXTENSIONS, extension)
            assertEquals("dev-utils-${coords.version}-${coords.platform.token}.$extension", name)
            assertEquals(coords, ArtifactNamer.parse(name), name)
        }
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    fun distinctCoordinatesGiveDistinctNames(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 300), Arb.list(coordinatesArb, 2..20)) { list ->
            val names = list.map { ArtifactNamer.name(it.version, it.platform, it.format) }
            assertEquals(list.toSet().size, names.toSet().size, names.joinToString("\n"))
        }
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    fun changingOnlyPlatformOrFormatChangesTheName(): Unit = runBlocking {
        checkAll(
            PropTestConfig(iterations = 500),
            coordinatesArb,
            Arb.enum<TargetPlatform>(),
            Arb.enum<InstallerFormat>(),
        ) { coords, otherPlatform, otherFormat ->
            val other = coords.copy(platform = otherPlatform, format = otherFormat)
            val a = ArtifactNamer.name(coords.version, coords.platform, coords.format)
            val b = ArtifactNamer.name(other.version, other.platform, other.format)
            assertEquals(coords == other, a == b, "$a vs $b")
        }
    }

    companion object {
        /** Extensions listed in Requirement 11.1. */
        private val REQUIRED_EXTENSIONS = setOf("zip", "tar.gz", "msi", "exe", "dmg", "pkg", "deb", "rpm")

        private const val PRE_RELEASE_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz.-"

        /** Non-negative Int components; edge cases include 0 and Int.MAX_VALUE. */
        private val component = Arb.int(0..Int.MAX_VALUE)

        /**
         * Fragments that look like the tail of an Artifact_Name: platform tokens, extensions, separators.
         * [SemanticVersion]'s suffix pattern `[0-9A-Za-z.-]+` allows leading, trailing, and repeated `.` and `-`,
         * so any non-empty concatenation of these fragments is a valid pre-release suffix.
         */
        private val trickyFragment: Arb<String> = Arb.element(
            TargetPlatform.entries.flatMap { listOf(it.token, "-${it.token}", "${it.token}-") } +
                REQUIRED_EXTENSIONS.flatMap { listOf(it, ".$it") } +
                listOf(
                    "-", ".", "--", "..", "-.", ".-", "rc.1", "beta-2", "x64", "-x64", "arm64", "-arm64",
                    "tar", ".tar", "gz", ".gz", "sha256", "-linux-x64.tar.gz", "-windows-x64.msi", "dev-utils-",
                ),
        )

        private val randomFragment: Arb<String> =
            Arb.list(Arb.element(PRE_RELEASE_ALPHABET.toList()), 1..6).map { it.joinToString("") }

        private val preRelease: Arb<String> =
            Arb.list(Arb.choice(trickyFragment, randomFragment), 1..5).map { it.joinToString("") }

        private val versionArb: Arb<SemanticVersion> =
            Arb.bind(component, component, component, preRelease.orNull(0.25)) { ma, mi, pa, pre ->
                SemanticVersion(ma, mi, pa, pre)
            }

        private val coordinatesArb: Arb<ArtifactCoordinates> = Arb.bind(
            versionArb,
            Arb.enum<TargetPlatform>(),
            Arb.enum<InstallerFormat>(),
        ) { version, platform, format -> ArtifactCoordinates(version, platform, format) }
    }
}
