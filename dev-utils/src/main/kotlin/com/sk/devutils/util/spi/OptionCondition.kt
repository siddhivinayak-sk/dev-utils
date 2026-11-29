package com.sk.devutils.util.spi

sealed interface OptionCondition {

    val referencedKeys: Set<String>

    fun evaluate(values: Map<String, String>): Boolean

    data class Equals(val key: String, val values: Set<String>) : OptionCondition {
        constructor(key: String, vararg values: String) : this(key, values.toSet())

        override val referencedKeys: Set<String>
            get() = setOf(key)

        override fun evaluate(values: Map<String, String>): Boolean = values[key]?.let { it in this.values } ?: false
    }

    data class Contains(val key: String, val values: Set<String>) : OptionCondition {
        constructor(key: String, vararg values: String) : this(key, values.toSet())

        override val referencedKeys: Set<String>
            get() = setOf(key)

        override fun evaluate(values: Map<String, String>): Boolean {
            val entries = values[key]?.split(UtilityOption.MultiChoice.SEPARATOR)?.map { it.trim() } ?: return false
            return entries.any { entry -> entry.isNotEmpty() && this.values.any { it.equals(entry, ignoreCase = true) } }
        }
    }

    data class IsTrue(val key: String) : OptionCondition {
        override val referencedKeys: Set<String>
            get() = setOf(key)

        override fun evaluate(values: Map<String, String>): Boolean = values[key]?.trim().equals(TRUE, ignoreCase = true)
    }

    data class All(val conditions: List<OptionCondition>) : OptionCondition {
        constructor(vararg conditions: OptionCondition) : this(conditions.toList())

        override val referencedKeys: Set<String>
            get() = conditions.flatMapTo(LinkedHashSet()) { it.referencedKeys }

        override fun evaluate(values: Map<String, String>): Boolean = conditions.all { it.evaluate(values) }
    }

    data class Any(val conditions: List<OptionCondition>) : OptionCondition {
        constructor(vararg conditions: OptionCondition) : this(conditions.toList())

        override val referencedKeys: Set<String>
            get() = conditions.flatMapTo(LinkedHashSet()) { it.referencedKeys }

        override fun evaluate(values: Map<String, String>): Boolean = conditions.any { it.evaluate(values) }
    }

    data class Not(val condition: OptionCondition) : OptionCondition {
        override val referencedKeys: Set<String>
            get() = condition.referencedKeys

        override fun evaluate(values: Map<String, String>): Boolean = !condition.evaluate(values)
    }

    companion object {
        const val INPUT_FORMAT = "\$inputFormat"
        private const val TRUE = "true"
    }
}

fun OptionCondition?.isSatisfiedBy(values: Map<String, String>): Boolean = this?.evaluate(values) ?: true
