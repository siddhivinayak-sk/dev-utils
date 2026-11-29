package com.sk.devutils.packaging.model

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * **Validates: Requirements 6.4**
 */
@OptIn(ExperimentalKotest::class)
@DisplayName(
    "Feature: desktop-packaging, Property 3: For all valid-pattern versions whose MAJOR component is 0, " +
        "VersionMapper.map returns a MACOS_MAJOR_ZERO rejection stating that macOS bundle versions require " +
        "a MAJOR component of at least 1",
)
class VersionMacOsMajorPropertyTest {

    @Test
    fun majorZeroVersionsAreRejectedWithMacOsMessage(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 200), majorZeroVersions) { raw ->
            assertTrue(SemanticVersion.PATTERN.matches(raw), "generator produced an invalid-pattern version: $raw")

            val outcome = VersionMapper.map(raw)

            val rejected = assertInstanceOf(VersionMapper.Outcome.Rejected::class.java, outcome, "for '$raw'")
            assertEquals(VersionMapper.VersionRejection.MACOS_MAJOR_ZERO, rejected.reason, "for '$raw'")
            assertTrue(
                rejected.message.contains(MACOS_MESSAGE),
                "message for '$raw' should state the macOS requirement: ${rejected.message}",
            )
        }
    }

    private companion object {
        const val MACOS_MESSAGE = "macOS bundle versions require a MAJOR component of at least 1"

        private val preReleaseChars: List<Char> = ('0'..'9') + ('A'..'Z') + ('a'..'z') + listOf('.', '-')

        /** Pre-release suffixes made of `[0-9A-Za-z.-]+`, or no suffix at all. */
        private val preRelease: Arb<String?> =
            Arb.list(Arb.element(preReleaseChars), 1..12).map { it.joinToString("") }.orNull(nullProbability = 0.3)

        /** MAJOR 0 with MINOR and PATCH inside the Windows limits, so the Windows check cannot preempt. */
        val majorZeroVersions: Arb<String> = Arb.bind(
            Arb.int(0..VersionMapper.WINDOWS_MINOR_LIMIT),
            Arb.int(0..VersionMapper.WINDOWS_PATCH_LIMIT),
            preRelease,
        ) { minor, patch, suffix ->
            if (suffix == null) "0.$minor.$patch" else "0.$minor.$patch-$suffix"
        }
    }
}
