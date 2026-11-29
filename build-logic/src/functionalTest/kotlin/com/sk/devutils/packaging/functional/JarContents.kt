package com.sk.devutils.packaging.functional

import java.io.File
import java.util.zip.ZipFile

/** One file entry of [jar]: its name, CRC-32, and size. Service files also carry their provider lines. */
data class JarEntryInfo(val jar: File, val name: String, val crc: Long, val size: Long, val serviceProviders: Set<String>?)

object JarContents {

    private const val SERVICES_PREFIX = "META-INF/services/"

    /** Every file entry of [jar] in archive order (directories are skipped). */
    fun read(jar: File): List<JarEntryInfo> = ZipFile(jar).use { zip ->
        zip.entries().asSequence().filterNot { it.isDirectory }.map { entry ->
            val providers = if (isServiceFile(entry.name)) {
                zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { providerLines(it.readText()) }
            } else {
                null
            }
            JarEntryInfo(jar, entry.name, entry.crc, entry.size, providers)
        }.toList()
    }

    /** The bytes of [entry]. */
    fun bytes(entry: JarEntryInfo): ByteArray = ZipFile(entry.jar).use { zip ->
        zip.getInputStream(zip.getEntry(entry.name)).use { it.readBytes() }
    }

    /** `name -> (crc, size)` for [jar], for byte-level comparison of two JARs. */
    fun fingerprint(jar: File): Map<String, Pair<Long, Long>> =
        read(jar).associate { it.name to (it.crc to it.size) }

    fun isServiceFile(name: String): Boolean =
        name.startsWith(SERVICES_PREFIX) && name.length > SERVICES_PREFIX.length && '/' !in name.removePrefix(SERVICES_PREFIX)

    /** Provider class names of a `META-INF/services` file, without comments and blank lines. */
    private fun providerLines(text: String): Set<String> =
        text.lineSequence().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.toSet()
}

/**
 * Compares the jpackage input JARs (`build/jpackage-input`) with the shaded JAR (Requirement 1.5): both must hold the
 * same classes and resources, except the DuckDB Native_Library entries `libduckdb_java.so_*`, which the shaded JAR
 * carries for every platform and the jpackage input for the Host_Platform only.
 *
 * Entries that differ by construction and are therefore not compared:
 * - `META-INF/MANIFEST.MF`: every JAR has its own manifest; the shaded JAR has one with `Main-Class`.
 * - `META-INF/INDEX.LIST`, signature files (`META-INF/<name>.SF`, `.DSA`, `.RSA`, `.EC`), and `module-info.class` (also under
 *   `META-INF/versions/<n>/`): the Shadow plugin drops them from the shaded JAR by default, and they only describe
 *   the JAR they came from.
 *
 * `META-INF/services/<service>` files are compared as sets of provider lines, because `shadowJar` merges the
 * files of every JAR (`mergeServiceFiles()`), while the jpackage input keeps one file per JAR.
 *
 * Every other entry name must be present on both sides. Where several input JARs contain the same name (licence
 * files, multi-release duplicates), the shaded JAR keeps one of them (the `shadowJar` duplicate strategy is
 * first-wins), so its CRC must equal the CRC of at least one input entry.
 *
 * When the CRCs differ, the entries still count as equal if their bytes are equal after removing every `\r`.
 * This covers `META-INF/native-image/org.duckdb/duckdb_jdbc/reachability-metadata.json`: the DuckDB
 * `windows_amd64` classifier JAR is built on Windows and stores the file with CRLF line endings, while the default
 * DuckDB JAR (in the shaded JAR) stores the same text with LF.
 */
object ClasspathParity {

    private val DUCKDB_NATIVE = Regex("""libduckdb_java\.so_[A-Za-z0-9_]+""")
    private val SIGNATURE = Regex("""META-INF/[^/]+\.(SF|DSA|RSA|EC)""")
    private val MODULE_INFO = Regex("""(META-INF/versions/\d+/)?module-info\.class""")

    fun isDuckdbNative(name: String): Boolean = DUCKDB_NATIVE.matches(name)

    fun isExcluded(name: String): Boolean =
        name == "META-INF/MANIFEST.MF" || name == "META-INF/INDEX.LIST" ||
            SIGNATURE.matches(name) || MODULE_INFO.matches(name) || isDuckdbNative(name)

    /** The differences between [inputJars] and [shadedJar]; empty when they hold the same classes and resources. */
    fun differences(inputJars: List<File>, shadedJar: File): List<String> {
        val input = inputJars.flatMap(JarContents::read)
        val shaded = JarContents.read(shadedJar)
        return buildList {
            addAll(entryDifferences(input, shaded))
            addAll(serviceDifferences(input, shaded))
            val inputNatives = input.map { it.name }.filter(::isDuckdbNative).distinct()
            if (inputNatives.size != 1) {
                add("expected exactly one DuckDB Native_Library in the jpackage input, found $inputNatives")
            }
        }
    }

    private fun entryDifferences(input: List<JarEntryInfo>, shaded: List<JarEntryInfo>): List<String> {
        fun comparable(entries: List<JarEntryInfo>) =
            entries.filter { !isExcluded(it.name) && !JarContents.isServiceFile(it.name) }.groupBy { it.name }

        val inputByName = comparable(input)
        val shadedByName = comparable(shaded)
        val onlyInInput = (inputByName.keys - shadedByName.keys).sorted()
        val onlyInShaded = (shadedByName.keys - inputByName.keys).sorted()
        val contentMismatch = (inputByName.keys intersect shadedByName.keys).sorted().filter { name ->
            val inputEntries = inputByName.getValue(name)
            val inputCrcs = inputEntries.map { it.crc }.toSet()
            shadedByName.getValue(name).any { shadedEntry ->
                shadedEntry.crc !in inputCrcs && inputEntries.none { sameIgnoringCarriageReturns(it, shadedEntry) }
            }
        }
        return buildList {
            if (onlyInInput.isNotEmpty()) add("${onlyInInput.size} entries only in the jpackage input: ${onlyInInput.preview()}")
            if (onlyInShaded.isNotEmpty()) add("${onlyInShaded.size} entries only in the shaded JAR: ${onlyInShaded.preview()}")
            if (contentMismatch.isNotEmpty()) add("${contentMismatch.size} entries with different content: ${contentMismatch.preview()}")
        }
    }

    private fun serviceDifferences(input: List<JarEntryInfo>, shaded: List<JarEntryInfo>): List<String> {
        fun merged(entries: List<JarEntryInfo>): Map<String, Set<String>> =
            entries.filter { JarContents.isServiceFile(it.name) }
                .groupBy({ it.name }, { it.serviceProviders.orEmpty() })
                .mapValues { (_, sets) -> sets.flatten().toSet() }

        val inputServices = merged(input)
        val shadedServices = merged(shaded)
        return (inputServices.keys + shadedServices.keys).sorted().mapNotNull { name ->
            val expected = inputServices[name].orEmpty()
            val actual = shadedServices[name].orEmpty()
            if (expected == actual) {
                null
            } else {
                "service file $name differs: only in input ${(expected - actual).sorted()}, " +
                    "only in shaded ${(actual - expected).sorted()}"
            }
        }
    }

    private fun sameIgnoringCarriageReturns(a: JarEntryInfo, b: JarEntryInfo): Boolean {
        fun normalized(entry: JarEntryInfo) = JarContents.bytes(entry).filter { it != '\r'.code.toByte() }
        return normalized(a) == normalized(b)
    }

    private fun List<String>.preview(): String = take(20).joinToString(", ") + if (size > 20) ", ..." else ""
}
