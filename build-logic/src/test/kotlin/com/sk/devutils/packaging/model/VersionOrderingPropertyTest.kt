package com.sk.devutils.packaging.model

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * **Validates: Requirements 6.7**
 */
@DisplayName(
    "Feature: desktop-packaging, Property 5: For all pairs of valid App_Versions without pre-release suffixes, " +
        "the numeric ordering of the two App_Versions equals the ordering of their mapped installer version " +
        "strings for every InstallerFormat (Validates: Requirements 6.7)",
)
class VersionOrderingPropertyTest {

    private data class NumericVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<NumericVersion> {
        override fun compareTo(other: NumericVersion): Int =
            compareValuesBy(this, other, NumericVersion::major, NumericVersion::minor, NumericVersion::patch)

        override fun toString(): String = "$major.$minor.$patch"
    }

    private val majorArb = Arb.int(1..VersionMapper.WINDOWS_MAJOR_LIMIT)
    private val minorArb = Arb.int(0..VersionMapper.WINDOWS_MINOR_LIMIT)
    private val patchArb = Arb.int(0..VersionMapper.WINDOWS_PATCH_LIMIT)

    private val versionArb: Arb<NumericVersion> = Arb.bind(majorArb, minorArb, patchArb, ::NumericVersion)

    /** Pairs that are independent, share MAJOR, share MAJOR and MINOR, or are equal, so ties are exercised. */
    private val pairArb: Arb<Pair<NumericVersion, NumericVersion>> = Arb.choice(
        Arb.bind(versionArb, versionArb) { a, b -> a to b },
        Arb.bind(versionArb, minorArb, patchArb) { a, minor, patch -> a to NumericVersion(a.major, minor, patch) },
        Arb.bind(versionArb, patchArb) { a, patch -> a to NumericVersion(a.major, a.minor, patch) },
        versionArb.map { it to it },
        // Small components so equal values and boundary neighbours (e.g. 9 vs 10, 99 vs 100) appear often.
        Arb.bind(smallVersionArb(), smallVersionArb()) { a, b -> a to b },
    )

    private fun smallVersionArb(): Arb<NumericVersion> =
        Arb.bind(Arb.int(1..12), Arb.int(0..12), Arb.int(0..12), ::NumericVersion)

    @Test
    @OptIn(ExperimentalKotest::class)
    fun mappedInstallerVersionsPreserveNumericOrdering(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 500), pairArb) { (a, b) ->
            val mappedA = mapped(a)
            val mappedB = mapped(b)
            val expected = a.compareTo(b).sign()
            for (format in InstallerFormat.entries) {
                val actual = compareNumerically(mappedA.getValue(format), mappedB.getValue(format)).sign()
                assertEquals(expected, actual, "ordering of $a vs $b differs for $format")
            }
        }
    }

    private fun mapped(version: NumericVersion): Map<InstallerFormat, String> {
        val outcome = VersionMapper.map(version.toString())
        val mapped = assertInstanceOf(VersionMapper.Outcome.Mapped::class.java, outcome, "outcome for $version")
        return mapped.byFormat
    }

    /** Compares two dot-separated version strings component-wise as numbers. */
    private fun compareNumerically(left: String, right: String): Int {
        val l = left.split('.').map { it.toInt() }
        val r = right.split('.').map { it.toInt() }
        for (i in 0 until maxOf(l.size, r.size)) {
            val cmp = l.getOrElse(i) { 0 }.compareTo(r.getOrElse(i) { 0 })
            if (cmp != 0) return cmp
        }
        return 0
    }

    private fun Int.sign(): Int = Integer.signum(this)
}
