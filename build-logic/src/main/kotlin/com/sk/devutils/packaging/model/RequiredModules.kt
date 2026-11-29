package com.sk.devutils.packaging.model

/**
 * The Required_Module_Set: the Java platform modules linked into the Bundled_Runtime.
 *
 * The set is declared once, in the classpath resource [RESOURCE]. Each non-blank line holds one
 * module name; text after `#` is a comment.
 */
object RequiredModules {

    const val RESOURCE: String = "required-modules.txt"

    /** Reads [RESOURCE] and returns the module names in declaration order. */
    fun load(): List<String> {
        val stream = RequiredModules::class.java.classLoader.getResourceAsStream(RESOURCE)
            ?: throw IllegalStateException("Resource '$RESOURCE' is missing from the build-logic class path")
        val text = stream.use { it.readBytes().toString(Charsets.UTF_8) }
        return parse(text, RESOURCE)
    }

    /**
     * Parses module declarations from [text]. Blank lines and `#` comments are ignored.
     *
     * @throws IllegalArgumentException if a module is declared more than once; the message names
     * the module, [source], and both 1-based line numbers.
     */
    fun parse(text: String, source: String = RESOURCE): List<String> {
        val firstLineOf = LinkedHashMap<String, Int>()
        text.lineSequence().forEachIndexed { index, rawLine ->
            val module = rawLine.substringBefore('#').trim()
            if (module.isEmpty()) return@forEachIndexed
            val lineNumber = index + 1
            val previous = firstLineOf.putIfAbsent(module, lineNumber)
            require(previous == null) {
                "Duplicate module '$module' in $source: line $lineNumber repeats line $previous"
            }
        }
        return firstLineOf.keys.toList()
    }
}
