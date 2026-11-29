package com.sk.devutils.packaging.model

/**
 * Content checks of the Packaging_Verifier over one App_Image (Requirements 14.1, 14.2).
 *
 * The App_Image is described by the set of its regular files (paths relative to the App_Image root, `/`-separated)
 * and a function that returns the text of a file, so every check is pure and runs on in-memory fixtures in tests.
 * Paths come from [AppImageLayout]. [contentProblems] returns every problem found, so one run reports them all:
 *
 * - **Bundled_Runtime modules**: the `MODULES` line of `<runtime>/release` lists every Required_Module_Set module.
 *   jlink writes this file; the runtime is built with `--strip-native-commands`, so there is no `bin/java` to run
 *   `--list-modules` with.
 * - **Launchers**: the primary Launcher and, on Windows, the console Launcher exist.
 * - **App_Icon_Set icon**: `Contents/Resources/<app>.icns` on macOS, `lib/<app>.png` on Linux. On Windows jpackage
 *   embeds the `.ico` images into the Launcher executables instead; [missingIconImages] checks that separately.
 * - **License notices**: `legal/runtime/` and `legal/third-party/` contain files and
 *   `legal/third-party-licenses.properties` exists (under `lib/` on Linux, `Contents/` on macOS).
 * - **DuckDB**: exactly one `duckdb_jdbc-<version>-<classifier>.jar` for the Host_Platform, no default (all
 *   platforms) DuckDB JAR, and no Platform_Native_Jar of another platform ([duckdbProblems]).
 * - **Class path**: each Launcher `.cfg` exists, names the main class, lists the main JAR, lists only JARs that
 *   exist under `$APPDIR`, and lists every JAR in the `app` directory ([classpathProblems]).
 */
object AppImageVerifier {

    /** jpackage's placeholder for the `app` directory in `.cfg` class-path entries. */
    const val APPDIR: String = "\$APPDIR"

    private const val DUCKDB_JAR_PREFIX = "duckdb_jdbc-"
    private const val JAR_SUFFIX = ".jar"

    /** What the App_Image of the Host_Platform must contain. */
    data class Expectations(
        val os: OsFamily,
        val appName: String,
        val consoleLauncherName: String,
        val mainJarName: String,
        val mainClass: String,
        val requiredModules: List<String>,
        /** DuckDB classifier of the Host_Platform ([TargetPlatform.duckdbClassifier]). */
        val duckdbClassifier: String,
    )

    /** The `[Application]` section of a Launcher `.cfg` file. */
    data class LauncherConfig(val classpath: List<String>, val mainClass: String?)

    /**
     * Module names from the `MODULES="a b c"` line of a runtime `release` file, or `null` when the file has no
     * `MODULES` line.
     */
    fun parseReleaseModules(releaseText: String): List<String>? {
        val line = releaseText.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("MODULES=") } ?: return null
        return line.removePrefix("MODULES=").trim().removeSurrounding("\"").split(Regex("""\s+""")).filter { it.isNotEmpty() }
    }

    /** The modules of [required] that are not in [present], in [required] order. */
    fun missingModules(required: List<String>, present: Collection<String>): List<String> {
        val available = present.toSet()
        return required.filter { it !in available }
    }

    /**
     * Parses the `[Application]` section of a jpackage Launcher `.cfg` file: every `app.classpath=` value in order,
     * and the `app.mainclass=` value. Other sections (`[JavaOptions]`, `[ArgOptions]`) are ignored.
     */
    fun parseLauncherConfig(text: String): LauncherConfig {
        val classpath = mutableListOf<String>()
        var mainClass: String? = null
        var section = ""
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length - 1)
                return@forEach
            }
            if (section != "Application") return@forEach
            val key = line.substringBefore('=', missingDelimiterValue = "").trim()
            val value = line.substringAfter('=', missingDelimiterValue = "").trim()
            when (key) {
                "app.classpath" -> if (value.isNotEmpty()) classpath += value
                "app.mainclass" -> mainClass = value
            }
        }
        return LauncherConfig(classpath, mainClass)
    }

    /**
     * The path relative to the `app` directory (`/`-separated) of the class-path entry [entry]
     * (`$APPDIR\x.jar` or `$APPDIR/x.jar`), or `null` when the entry is not inside `$APPDIR`.
     */
    fun classpathRelativePath(entry: String): String? {
        if (!entry.startsWith(APPDIR)) return null
        val rest = entry.substring(APPDIR.length)
        if (rest.isEmpty() || (rest[0] != '/' && rest[0] != '\\')) return null
        return rest.substring(1).replace('\\', '/').trimStart('/').takeIf { it.isNotEmpty() }
    }

    /**
     * DuckDB problems among [jarNames] (file names directly in the `app` directory) for [classifier]: anything
     * other than exactly one `duckdb_jdbc-<version>-<classifier>.jar`, the default `duckdb_jdbc-<version>.jar`, or
     * the Platform_Native_Jar of another [TargetPlatform].
     */
    fun duckdbProblems(jarNames: Collection<String>, classifier: String, appDirectory: String = "app"): List<String> {
        val duckdb = jarNames.filter { it.startsWith(DUCKDB_JAR_PREFIX) && it.endsWith(JAR_SUFFIX) }.sorted()
        val knownClassifiers = TargetPlatform.duckdbClassifier.values.toSet() + "windows_arm64"
        val platformJars = duckdb.filter { duckdbClassifierOf(it) == classifier }
        val foreignJars = duckdb.filter { duckdbClassifierOf(it).let { found -> found != null && found != classifier && found in knownClassifiers } }
        val defaultJars = duckdb - platformJars.toSet() - foreignJars.toSet()
        return buildList {
            if (platformJars.size != 1) {
                add(
                    "Expected exactly one DuckDB Platform_Native_Jar '$DUCKDB_JAR_PREFIX<version>-$classifier$JAR_SUFFIX' in " +
                        "$appDirectory/, found ${platformJars.size}${platformJars.joinToString(prefix = ": ").takeIf { platformJars.isNotEmpty() }.orEmpty()}.",
                )
            }
            defaultJars.forEach {
                add("The default DuckDB JAR '$it' must not be in $appDirectory/ (it carries the Native_Libraries of every platform).")
            }
            foreignJars.forEach { add("The DuckDB JAR '$it' of another platform must not be in $appDirectory/.") }
        }
    }

    /** The classifier of `duckdb_jdbc-<version>-<classifier>.jar`, or `null` for `duckdb_jdbc-<version>.jar`. */
    private fun duckdbClassifierOf(jarName: String): String? {
        val middle = jarName.removePrefix(DUCKDB_JAR_PREFIX).removeSuffix(JAR_SUFFIX)
        return middle.substringAfterLast('-', missingDelimiterValue = "").takeIf { it.isNotEmpty() && it.any(Char::isLetter) }
    }

    /**
     * Class-path problems of the Launcher configuration at [configPath] with content [config], given the
     * `app`-relative paths of the files in the `app` directory ([appFiles]).
     */
    fun classpathProblems(configPath: String, config: LauncherConfig, appFiles: Set<String>, expectations: Expectations): List<String> =
        buildList {
            val appDirectory = AppImageLayout.appDirectory(expectations.os)
            if (config.mainClass != expectations.mainClass) {
                add("'$configPath' names main class '${config.mainClass ?: "(none)"}', expected '${expectations.mainClass}'.")
            }
            if (config.classpath.isEmpty()) {
                add("'$configPath' lists no class-path entries.")
                return@buildList
            }
            val listed = mutableSetOf<String>()
            config.classpath.forEach { entry ->
                val relative = classpathRelativePath(entry)
                when {
                    relative == null -> add("'$configPath' class-path entry '$entry' is not inside $APPDIR ($appDirectory/).")
                    relative !in appFiles -> add("'$configPath' lists '$entry' on the class path, but $appDirectory/$relative is missing.")
                    else -> listed += relative
                }
            }
            if (expectations.mainJarName !in listed) {
                add("'$configPath' does not list the main JAR '${expectations.mainJarName}' on the class path.")
            }
            appFiles.filter { '/' !in it && it.endsWith(JAR_SUFFIX) && it !in listed }.sorted().forEach {
                add("'$configPath' does not list $appDirectory/$it on the class path.")
            }
        }

    /**
     * Every content problem of the App_Image whose regular files are [files] (relative, `/`-separated);
     * [readText] returns the text of a file in [files] (or `null` when it cannot be read). Empty when the
     * App_Image satisfies the contract, apart from the Windows embedded icon ([missingIconImages]).
     */
    fun contentProblems(expectations: Expectations, files: Set<String>, readText: (String) -> String?): List<String> =
        buildList {
            val os = expectations.os
            addAll(moduleProblems(expectations, files, readText))

            AppImageLayout.launcherNames(expectations.appName, expectations.consoleLauncherName, os)
                .map { AppImageLayout.launcherPath(it, os) }
                .filterNot { it in files }
                .forEach { add("Launcher '$it' is missing.") }

            AppImageLayout.iconPath(expectations.appName, os)?.takeIf { it !in files }?.let {
                add("App_Icon_Set icon '$it' is missing.")
            }

            val legal = AppImageLayout.legalDirectory(os)
            listOf(LegalNotices.RUNTIME_DIRECTORY, LegalNotices.THIRD_PARTY_DIRECTORY)
                .map { "$legal/$it" }
                .filterNot { directory -> files.any { it.startsWith("$directory/") } }
                .forEach { add("License notices '$it/' are missing or empty.") }
            "$legal/${LegalNotices.LIBRARY_LIST_FILE}".takeIf { it !in files }?.let { add("License notice list '$it' is missing.") }

            val appDirectory = AppImageLayout.appDirectory(os)
            val appFiles = files.filter { it.startsWith("$appDirectory/") }.map { it.removePrefix("$appDirectory/") }.toSet()
            val jarNames = appFiles.filter { '/' !in it && it.endsWith(JAR_SUFFIX) }
            addAll(duckdbProblems(jarNames, expectations.duckdbClassifier, appDirectory))

            AppImageLayout.launcherNames(expectations.appName, expectations.consoleLauncherName, os).forEach { launcher ->
                val configPath = AppImageLayout.launcherConfigPath(launcher, os)
                val text = configPath.takeIf { it in files }?.let(readText)
                if (text == null) {
                    add("Launcher configuration '$configPath' is missing.")
                } else {
                    addAll(classpathProblems(configPath, parseLauncherConfig(text), appFiles, expectations))
                }
            }
        }

    private fun moduleProblems(expectations: Expectations, files: Set<String>, readText: (String) -> String?): List<String> {
        val release = AppImageLayout.runtimeReleasePath(expectations.os)
        val text = release.takeIf { it in files }?.let(readText)
            ?: return listOf("Bundled_Runtime file '$release' is missing; cannot list the runtime modules.")
        val modules = parseReleaseModules(text)
            ?: return listOf("Bundled_Runtime file '$release' has no MODULES line; cannot list the runtime modules.")
        val missing = missingModules(expectations.requiredModules, modules)
        if (missing.isEmpty()) return emptyList()
        return listOf(
            "The Bundled_Runtime is missing Required_Module_Set module(s): ${missing.joinToString(", ")} " +
                "('$release' lists ${modules.size} modules). Rebuild it with jlinkRuntime and appImage.",
        )
    }

    /** Failure text listing [problems] of the App_Image at [appImage]. */
    fun failureMessage(appImage: String, problems: List<String>): String = buildString {
        append("Packaging verification failed for the App_Image at $appImage:")
        problems.forEach { append("\n- ").append(it) }
    }

    /**
     * The image data blocks of the `.ico` file [ico] (one per icon size), in directory order.
     *
     * @throws IllegalArgumentException when [ico] is not an ICO file or an entry points outside it.
     */
    fun icoImages(ico: ByteArray): List<ByteArray> {
        require(ico.size >= 6 && u16(ico, 0) == 0 && u16(ico, 2) == 1) { "Not an ICO file (bad header)." }
        val count = u16(ico, 4)
        require(count > 0 && ico.size >= 6 + 16 * count) { "Not an ICO file (truncated directory of $count entries)." }
        return (0 until count).map { index ->
            val entry = 6 + 16 * index
            val size = u32(ico, entry + 8)
            val offset = u32(ico, entry + 12)
            require(size > 0 && offset >= 0 && offset.toLong() + size <= ico.size) { "ICO entry $index points outside the file." }
            ico.copyOfRange(offset, offset + size)
        }
    }

    /**
     * The 0-based indexes of the [icoImages] that do not occur byte for byte in [executable]. Windows stores each
     * ICO image unchanged as an `RT_ICON` resource of the Launcher, so an empty result shows the Launcher carries
     * the App_Icon_Set icon (and not jpackage's default Java icon).
     */
    fun missingIconImages(executable: ByteArray, images: List<ByteArray>): List<Int> =
        images.indices.filter { indexOf(executable, images[it]) < 0 }

    /** First index of [needle] in [haystack], or -1. */
    fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty()) return 0
        val first = needle[0]
        val last = haystack.size - needle.size
        var i = 0
        while (i <= last) {
            if (haystack[i] == first) {
                var j = 1
                while (j < needle.size && haystack[i + j] == needle[j]) j++
                if (j == needle.size) return i
            }
            i++
        }
        return -1
    }

    private fun u16(bytes: ByteArray, at: Int): Int = (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

    private fun u32(bytes: ByteArray, at: Int): Int = u16(bytes, at) or (u16(bytes, at + 2) shl 16)
}
