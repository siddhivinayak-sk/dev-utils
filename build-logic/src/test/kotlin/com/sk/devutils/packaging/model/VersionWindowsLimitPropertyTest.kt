package com.sk.devutils.packaging.model

import com.sk.devutils.packaging.model.VersionMapper.Outcome
import com.sk.devutils.packaging.model.VersionMapper.VersionRejection
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.flatMap
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * Property 2: for every valid-pattern version whose MAJOR or MINOR exceeds 255 or whose PATCH exceeds 65535,
 * [VersionMapper.map] returns a `WINDOWS_LIMIT` rejection naming each exceeded component and its limit.
 *
 * **Validates: Requirements 6.3**
 */
@OptIn(ExperimentalKotest::class)
@DisplayName(
    "Feature: desktop-packaging, Property 2: Windows installer version limit rejection " +
        "(Validates: Requirements 6.3)",
)
class VersionWindowsLimitPropertyTest {

    private val config = PropTestConfig(iterations = 200)

    /** A component value and whether it exceeds its Windows limit. */
    private data class Component(val name: String, val value: Int, val limit: Int) {
        val exceeds: Boolean get() = value > limit
    }

    /** In-limit values biased towards 0 and the limit itself. */
    private fun withinLimit(limit: Int): Arb<Int> =
        Arb.choice(Arb.element(0, 1, limit - 1, limit), Arb.int(0..limit))

    /** Over-limit values biased towards limit + 1 and the largest value the pattern accepts. */
    private fun aboveLimit(limit: Int): Arb<Int> =
        Arb.choice(Arb.element(limit + 1, limit + 2, Int.MAX_VALUE), Arb.int(limit + 1..Int.MAX_VALUE))

    private val preRelease: Arb<String?> =
        Arb.string(1..12, "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz.-").orNull(0.5)

    private fun component(name: String, limit: Int, exceeds: Boolean): Arb<Component> =
        (if (exceeds) aboveLimit(limit) else withinLimit(limit)).map { Component(name, it, limit) }

    /** MAJOR, MINOR, PATCH where a non-empty subset (chosen by a 3-bit mask) exceeds its limit. */
    private val overLimitComponents: Arb<List<Component>> = Arb.int(1..7).flatMap { mask ->
        Arb.bind(
            component("MAJOR", VersionMapper.WINDOWS_MAJOR_LIMIT, mask and 1 != 0),
            component("MINOR", VersionMapper.WINDOWS_MINOR_LIMIT, mask and 2 != 0),
            component("PATCH", VersionMapper.WINDOWS_PATCH_LIMIT, mask and 4 != 0),
        ) { major, minor, patch -> listOf(major, minor, patch) }
    }

    private fun raw(major: Int, minor: Int, patch: Int, suffix: String?): String =
        "$major.$minor.$patch" + (suffix?.let { "-$it" } ?: "")

    private fun violation(component: Component): String =
        "${component.name} is ${component.value} but the limit for ${component.name} is ${component.limit}"

    @Test
    fun `versions exceeding a Windows limit are rejected naming every exceeded component and its limit`() {
        runBlocking {
            checkAll(config, overLimitComponents, preRelease) { components, suffix ->
                val version = raw(components[0].value, components[1].value, components[2].value, suffix)

                val outcome = VersionMapper.map(version)

                val rejected = assertInstanceOf(Outcome.Rejected::class.java, outcome, version)
                assertEquals(VersionRejection.WINDOWS_LIMIT, rejected.reason, version)
                assertTrue("'$version'" in rejected.message, rejected.message)
                components.forEach { component ->
                    if (component.exceeds) {
                        assertTrue(violation(component) in rejected.message, rejected.message)
                    } else {
                        assertFalse("limit for ${component.name}" in rejected.message, rejected.message)
                    }
                }
            }
        }
    }

    @Test
    fun `single-component boundary values just above the limit are rejected`() {
        runBlocking { checkBoundaryRejections() }
    }

    private suspend fun checkBoundaryRejections() {
        val cases = Arb.element(
            Triple(256, 0, 0) to "MAJOR is 256 but the limit for MAJOR is 255",
            Triple(1, 256, 0) to "MINOR is 256 but the limit for MINOR is 255",
            Triple(1, 0, 65536) to "PATCH is 65536 but the limit for PATCH is 65535",
            Triple(0, 256, 65535) to "MINOR is 256 but the limit for MINOR is 255",
        )
        checkAll(config, cases, preRelease) { (numbers, expected), suffix ->
            val version = raw(numbers.first, numbers.second, numbers.third, suffix)
            val rejected = assertInstanceOf(Outcome.Rejected::class.java, VersionMapper.map(version), version)
            assertEquals(VersionRejection.WINDOWS_LIMIT, rejected.reason, version)
            assertTrue(expected in rejected.message, rejected.message)
        }
    }

    @Test
    fun `versions at or below every Windows limit are not rejected for Windows limits`() {
        runBlocking { checkInLimitVersions() }
    }

    private suspend fun checkInLimitVersions() {
        checkAll(config, withinLimit(255), withinLimit(255), withinLimit(65535), preRelease, Arb.boolean()) {
                major, minor, patch, suffix, useMaxima ->
            val version = if (useMaxima) raw(255, 255, 65535, suffix) else raw(major, minor, patch, suffix)
            val outcome = VersionMapper.map(version)
            if (outcome is Outcome.Rejected) {
                assertNotEquals(VersionRejection.WINDOWS_LIMIT, outcome.reason, outcome.message)
            }
        }
    }
}
