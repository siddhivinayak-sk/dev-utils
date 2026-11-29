package com.sk.devutils.packaging.model

/**
 * Comparison of the modules `jdeps --print-module-deps` detects on the app class path with the
 * Required_Module_Set (Requirement 2.3).
 *
 * @property detected modules jdeps reports, in jdeps order.
 * @property required the Required_Module_Set, in declaration order.
 * @property missingFromRequired detected modules absent from [required], except `java.base`, which jlink always
 * links; the Bundled_Runtime would lack them, so the app can fail at run time with `NoClassDefFoundError`.
 * @property notDetected required modules jdeps does not report; usually expected for modules loaded through
 * service providers, security providers, or reflection (see [ModuleSuggestions.undetectedReason]).
 */
data class ModuleSuggestion(
    val detected: List<String>,
    val required: List<String>,
) {
    val missingFromRequired: List<String> = (required.toSet() + ModuleSuggestions.BASE_MODULE)
        .let { known -> detected.filterNot(known::contains) }
    val notDetected: List<String> = required.filterNot(detected.toSet()::contains)

    /** True when every detected module is in the Required_Module_Set. */
    val isCovered: Boolean get() = missingFromRequired.isEmpty()
}

/** Pure helpers behind the `suggestModules` task. */
object ModuleSuggestions {

    /** Linked into every runtime image, so it never needs to be in the Required_Module_Set. */
    const val BASE_MODULE: String = "java.base"

    private val MODULE_LIST = Regex("""^[A-Za-z_][\w.]*(\s*,\s*[A-Za-z_][\w.]*)*$""")

    /**
     * Extracts the module list from `jdeps --print-module-deps` standard output.
     *
     * jdeps prints one comma-separated line; warnings it may print first are skipped by taking the last line
     * that looks like a module list.
     *
     * @throws IllegalArgumentException when no line of [stdout] is a module list.
     */
    fun parseJdepsOutput(stdout: String): List<String> {
        val line = stdout.lineSequence().map(String::trim).lastOrNull { MODULE_LIST.matches(it) }
        require(line != null) { "jdeps printed no module list. Output was:\n${stdout.trim()}" }
        return line.split(',').map(String::trim).distinct()
    }

    fun compare(detected: List<String>, required: List<String>): ModuleSuggestion = ModuleSuggestion(detected, required)

    /**
     * Why jdeps cannot see [module] even though the app may need it, or `null` when no specific reason is known.
     * jdeps only follows static class references, so modules used through `ServiceLoader`, the
     * `java.security` provider list, or reflection never appear in its output.
     */
    fun undetectedReason(module: String): String? = when {
        module == "jdk.localedata" -> "locale data for non-English locales, loaded as a LocaleDataProvider service"
        module == "jdk.charsets" -> "extended character sets (e.g. EUC, ISO-2022, IBM code pages), loaded as a CharsetProvider service"
        module == "jdk.crypto.ec" -> "legacy EC provider module (EC moved into java.base in JDK 22); kept for compatibility"
        module == "jdk.crypto.cryptoki" -> "SunPKCS11 security provider, registered in java.security and loaded by name"
        module == "jdk.zipfs" -> "zip/jar FileSystemProvider, loaded through FileSystems.newFileSystem"
        module == "jdk.security.auth" -> "JAAS login modules and principals, loaded reflectively from configuration"
        module == "java.security.jgss" -> "Kerberos/GSS-API security providers, loaded through the provider list"
        module == "java.naming" -> "JNDI (e.g. DNS or LDAP lookups), often reached reflectively by libraries"
        module.startsWith("jdk.crypto.") -> "security provider module, loaded through the java.security provider list"
        else -> null
    }

    /** The report printed by `suggestModules` and written to its report file. */
    fun report(suggestion: ModuleSuggestion): List<String> = buildList {
        add("Modules detected by jdeps (${suggestion.detected.size}):")
        add("  " + suggestion.detected.joinToString(","))
        add("")
        if (suggestion.isCovered) {
            add("Every detected module is in ${RequiredModules.RESOURCE}.")
        } else {
            add("WARNING: detected but missing from ${RequiredModules.RESOURCE} (${suggestion.missingFromRequired.size}).")
            add("The Bundled_Runtime would lack these modules and the app could fail at run time; add them:")
            suggestion.missingFromRequired.forEach { add("  + $it") }
        }
        add("")
        if (suggestion.notDetected.isEmpty()) {
            add("Every module in ${RequiredModules.RESOURCE} was detected.")
        } else {
            add("In ${RequiredModules.RESOURCE} but not detected (${suggestion.notDetected.size}).")
            add("jdeps only sees static references; keep a module if it is loaded through a service, provider, or reflection:")
            suggestion.notDetected.forEach { module ->
                add("  = $module" + (undetectedReason(module)?.let { " - $it" } ?: ""))
            }
        }
    }
}
