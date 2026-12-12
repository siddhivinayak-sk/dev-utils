package com.sk.devutils.util.spi

sealed interface UtilityOption {

    val key: String

    val label: String

    val visibleWhen: OptionCondition?

    data class Choice(
        override val key: String,
        override val label: String,
        val values: List<String>,
        val default: String,
        override val visibleWhen: OptionCondition? = null,
        val rawLabels: Boolean = false,
        val valueLabelPrefix: String? = null
    ) : UtilityOption

    data class MultiChoice(
        override val key: String,
        override val label: String,
        val values: List<String>,
        val defaults: List<String>,
        override val visibleWhen: OptionCondition? = null,
        val rawLabels: Boolean = false
    ) : UtilityOption {

        val defaultValue: String
            get() = format(defaults)

        fun entriesOf(value: String?): List<String> =
            value.orEmpty().split(SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }

        fun canonicalOf(entry: String): String? =
            values.firstOrNull { it == entry } ?: values.firstOrNull { it.equals(entry, ignoreCase = true) }

        fun unknownEntries(value: String?): List<String> = entriesOf(value).filter { canonicalOf(it) == null }.distinct()

        fun selectionOf(value: String?): List<String> {
            val chosen = entriesOf(value).mapNotNullTo(HashSet()) { canonicalOf(it) }
            return values.filter { it in chosen }
        }

        fun normalize(value: String?): String =
            if (unknownEntries(value).isEmpty()) format(selectionOf(value)) else value.orEmpty()

        companion object {
            const val SEPARATOR = ","

            fun format(entries: List<String>): String = entries.joinToString(SEPARATOR)
        }
    }

    data class Toggle(
        override val key: String,
        override val label: String,
        val default: Boolean,
        override val visibleWhen: OptionCondition? = null,
        val oneShot: Boolean = false
    ) : UtilityOption {
        init {
            require(!oneShot || !default)
        }
    }

    data class IntRange(
        override val key: String,
        override val label: String,
        val min: Int,
        val max: Int,
        val default: Int,
        override val visibleWhen: OptionCondition? = null
    ) : UtilityOption

    data class TextField(
        override val key: String,
        override val label: String,
        val default: String,
        val required: Boolean,
        val secret: Boolean = false,
        val rows: Int = 1,
        val fileLoad: FileLoad = FileLoad.NONE,
        override val visibleWhen: OptionCondition? = null
    ) : UtilityOption

    data class Charset(
        override val key: String,
        override val label: String,
        val default: String,
        override val visibleWhen: OptionCondition? = null
    ) : UtilityOption
}

enum class FileLoad { NONE, TEXT, KEY }

object OneShotOptions {
    fun keys(descriptor: UtilityDescriptor): Set<String> =
        descriptor.options.filterIsInstance<UtilityOption.Toggle>()
            .filter { it.oneShot }.mapTo(LinkedHashSet()) { it.key }

    fun reset(descriptor: UtilityDescriptor, values: Map<String, String>): Map<String, String> =
        values + keys(descriptor).associateWith { "false" }
}
