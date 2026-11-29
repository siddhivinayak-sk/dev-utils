package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.editor.EditorCharsets
import com.sk.devutils.util.LegacyInputMigration
import com.sk.devutils.util.MigratedInputs
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.isSatisfiedBy
import java.nio.charset.Charset
import java.nio.charset.IllegalCharsetNameException

object OptionValidator {
    const val TRUE_VALUE = "true"
    const val FALSE_VALUE = "false"

    fun defaultValue(option: UtilityOption): String = when (option) {
        is UtilityOption.Choice -> option.default
        is UtilityOption.MultiChoice -> option.normalize(option.defaultValue)
        is UtilityOption.Toggle -> option.default.toString()
        is UtilityOption.IntRange -> option.default.toString()
        is UtilityOption.TextField -> option.default
        is UtilityOption.Charset -> option.default
    }

    fun defaults(options: List<UtilityOption>): Map<String, String> =
        options.associateTo(LinkedHashMap()) { it.key to defaultValue(it) }

    fun resolve(options: List<UtilityOption>, stored: Map<String, String>): Map<String, String> =
        options.associateTo(LinkedHashMap()) { it.key to resolvedValue(it, stored[it.key]) }

    fun resolve(
        utilityId: String,
        options: List<UtilityOption>,
        stored: Map<String, String>,
        secondaryText: String?
    ): MigratedInputs {
        val migrated = LegacyInputMigration.apply(utilityId, stored, secondaryText)
        return migrated.copy(options = resolve(options, migrated.options))
    }

    fun visibilityContext(values: Map<String, String>, derived: Map<String, String>): Map<String, String> =
        LinkedHashMap(derived).apply { putAll(values) }

    fun visibleKeys(options: List<UtilityOption>, context: Map<String, String>): Set<String> {
        val byKey = options.associateBy { it.key }
        val resolved = HashMap<String, Boolean>()
        val pending = HashSet<String>()
        fun visible(key: String): Boolean {
            resolved[key]?.let { return it }
            val condition = byKey.getValue(key).visibleWhen ?: return true
            if (!pending.add(key)) return true
            val hidden = condition.referencedKeys.filterTo(HashSet()) { it != key && it in byKey && !visible(it) }
            val result = condition.isSatisfiedBy(context - hidden)
            pending.remove(key)
            resolved[key] = result
            return result
        }
        return options.filter { visible(it.key) }.mapTo(LinkedHashSet()) { it.key }
    }

    fun requestValues(
        options: List<UtilityOption>,
        stored: Map<String, String>,
        derived: Map<String, String> = emptyMap()
    ): Map<String, String> {
        val resolved = resolve(options, stored)
        val visible = visibleKeys(options, visibilityContext(resolved, derived))
        return options.associateTo(LinkedHashMap()) { option ->
            val value = resolved.getValue(option.key)
            val usable = option.key in visible || check(option, value) == null
            option.key to if (usable) value else defaultValue(option)
        }
    }

    private fun resolvedValue(option: UtilityOption, stored: String?): String = when {
        stored == null -> defaultValue(option)
        option is UtilityOption.MultiChoice -> option.normalize(stored)
        else -> stored
    }

    fun allowedValues(option: UtilityOption): List<String> = when (option) {
        is UtilityOption.Choice -> option.values
        is UtilityOption.MultiChoice -> option.values
        is UtilityOption.Toggle -> listOf(TRUE_VALUE, FALSE_VALUE)
        is UtilityOption.IntRange -> listOf(Messages.text("option.allowed.range", option.min.toString(), option.max.toString()))
        is UtilityOption.TextField -> emptyList()
        is UtilityOption.Charset -> EditorCharsets.selectable.map { it.name() }
    }

    fun check(option: UtilityOption, value: String?): UtilityFinding? {
        val reason = reasonFor(option, value) ?: return null
        return UtilityFinding(option.key, reason, allowedValues(option), null)
    }

    fun findings(options: List<UtilityOption>, values: Map<String, String>): List<UtilityFinding> =
        options.mapNotNull { check(it, values[it.key]) }

    private fun reasonFor(option: UtilityOption, value: String?): String? = when (option) {
        is UtilityOption.Choice ->
            if (value != null && value in option.values) null else Messages.text("option.invalid.choice")
        is UtilityOption.MultiChoice -> multiChoiceReason(option, value)
        is UtilityOption.Toggle ->
            if (value == TRUE_VALUE || value == FALSE_VALUE) null else Messages.text("option.invalid.toggle")
        is UtilityOption.IntRange -> integerReason(option, value)
        is UtilityOption.TextField ->
            if (option.required && value.isNullOrBlank()) Messages.text("option.invalid.required") else null
        is UtilityOption.Charset -> charsetReason(value)
    }

    private fun multiChoiceReason(option: UtilityOption.MultiChoice, value: String?): String? {
        val unknown = option.unknownEntries(value)
        return if (unknown.isEmpty()) null else Messages.text("option.invalid.multiChoice", unknown.joinToString(", "))
    }

    private fun integerReason(option: UtilityOption.IntRange, value: String?): String? {
        val number = value?.trim()?.toIntOrNull()
        return if (number != null && number in option.min..option.max) {
            null
        } else {
            Messages.text("option.invalid.integer", option.min.toString(), option.max.toString())
        }
    }

    private fun charsetReason(value: String?): String? {
        val name = value?.trim().orEmpty()
        if (name.isEmpty()) return Messages.text("option.invalid.required")
        val supported = try {
            Charset.isSupported(name)
        } catch (illegal: IllegalCharsetNameException) {
            false
        }
        return if (supported) null else Messages.text("option.invalid.charset", name)
    }
}
