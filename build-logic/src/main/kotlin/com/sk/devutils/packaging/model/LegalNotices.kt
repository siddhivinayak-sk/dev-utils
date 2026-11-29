package com.sk.devutils.packaging.model

/**
 * Layout of the `legal/` directory of the App_Image (Requirement 5.6).
 *
 * ```
 * legal/
 * ├── runtime/                          copy of the Bundled_Runtime's legal/ tree (one directory per module)
 * ├── third-party-licenses.properties   the library list the About_Dialog shows
 * └── third-party/<jar>/                META-INF/LICENSE* and META-INF/NOTICE* of each class-path JAR
 * ```
 *
 * Pure value logic: no Gradle and no I/O.
 */
object LegalNotices {
    const val DIRECTORY = "legal"
    const val RUNTIME_DIRECTORY = "runtime"
    const val THIRD_PARTY_DIRECTORY = "third-party"
    const val LIBRARY_LIST_FILE = "third-party-licenses.properties"

    private const val META_INF = "META-INF/"
    private val NOTICE_PREFIXES = listOf("LICENSE", "NOTICE")

    /**
     * File name under `legal/third-party/<jar>/` for the JAR entry [entryName], or `null` when the entry is not
     * a license notice. Notices are files directly inside `META-INF/` whose name starts with `LICENSE` or
     * `NOTICE` (any case), for example `META-INF/LICENSE`, `META-INF/NOTICE.txt`, `META-INF/LICENSE-LGPL-3.txt`.
     * Nested entries are ignored, so a returned name never contains a path separator.
     */
    fun noticeFileName(entryName: String): String? {
        if (!entryName.startsWith(META_INF, ignoreCase = true)) return null
        val name = entryName.substring(META_INF.length)
        if (name.isEmpty() || '/' in name || '\\' in name) return null
        return name.takeIf { candidate -> NOTICE_PREFIXES.any { candidate.startsWith(it, ignoreCase = true) } }
    }

    /**
     * Maps the entries of one JAR to the notice file names to extract, keyed by entry name, in entry order.
     * Names that differ only in case keep the first occurrence, so the result can be written on
     * case-insensitive file systems (Windows, macOS).
     */
    fun noticeFiles(entryNames: List<String>): Map<String, String> {
        val seen = mutableSetOf<String>()
        val result = linkedMapOf<String, String>()
        entryNames.forEach { entry ->
            val name = noticeFileName(entry) ?: return@forEach
            if (seen.add(name.lowercase())) result[entry] = name
        }
        return result
    }

    /** Directory name under `legal/third-party/` for the JAR file [jarFileName]: the name without `.jar`. */
    fun jarDirectoryName(jarFileName: String): String = jarFileName.removeSuffix(".jar")
}
