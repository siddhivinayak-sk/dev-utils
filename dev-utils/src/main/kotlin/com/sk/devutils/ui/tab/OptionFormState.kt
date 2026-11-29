package com.sk.devutils.ui.tab

import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption

class OptionFormState(val options: List<UtilityOption>, initial: Map<String, String> = emptyMap()) {
    private val declaredKeys: Set<String> = options.mapTo(LinkedHashSet()) { it.key }
    private val currentValues = LinkedHashMap(OptionValidator.resolve(options, initial))
    private val localFindings = LinkedHashMap<String, UtilityFinding>()
    private val utilityFindings = LinkedHashMap<String, UtilityFinding>()
    private val unmatchedFindings = ArrayList<UtilityFinding>()
    private val derivedValues = LinkedHashMap<String, String>()
    private var generation = 0L

    init {
        options.forEach(::recheck)
    }

    val values: Map<String, String>
        get() = LinkedHashMap(currentValues)

    val derived: Map<String, String>
        get() = LinkedHashMap(derivedValues)

    val visibilityContext: Map<String, String>
        get() = OptionValidator.visibilityContext(currentValues, derivedValues)

    val requestValues: Map<String, String>
        get() = OptionValidator.requestValues(options, currentValues, derivedValues)

    val validationGeneration: Long
        get() = generation

    val runBlocked: Boolean
        get() = blockingFindings().isNotEmpty()

    val generalFindings: List<UtilityFinding>
        get() = unmatchedFindings.toList()

    fun value(key: String): String? = currentValues[key]

    fun findingFor(key: String): UtilityFinding? = localFindings[key] ?: utilityFindings[key]

    fun visibleKeys(): Set<String> = OptionValidator.visibleKeys(options, visibilityContext)

    fun isVisible(key: String): Boolean = key in declaredKeys && key in visibleKeys()

    fun blockingFindings(): List<UtilityFinding> {
        val visible = visibleKeys()
        return options.filter { it.key in visible }.mapNotNull { findingFor(it.key) }
    }

    fun setDerived(values: Map<String, String>): Boolean {
        val updated = values.filterKeys { it !in declaredKeys }
        if (updated == derivedValues) return false
        derivedValues.clear()
        derivedValues.putAll(updated)
        generation++
        return true
    }

    fun update(key: String, value: String): Boolean {
        val option = options.firstOrNull { it.key == key } ?: return false
        if (currentValues[key] == value) return false
        currentValues[key] = value
        utilityFindings.remove(key)
        unmatchedFindings.clear()
        generation++
        recheck(option)
        return true
    }

    fun replaceAll(stored: Map<String, String>) {
        currentValues.clear()
        currentValues.putAll(OptionValidator.resolve(options, stored))
        utilityFindings.clear()
        unmatchedFindings.clear()
        generation++
        localFindings.clear()
        options.forEach(::recheck)
    }

    fun beginValidation(): Long {
        generation++
        return generation
    }

    fun applyUtilityFindings(validationGeneration: Long, findings: List<UtilityFinding>): Boolean {
        if (validationGeneration != generation) return false
        utilityFindings.clear()
        unmatchedFindings.clear()
        for (finding in findings) {
            val key = finding.optionKey
            when {
                key != null && key in declaredKeys -> utilityFindings.putIfAbsent(key, finding)
                key != null -> unmatchedFindings.add(finding)
            }
        }
        return true
    }

    private fun recheck(option: UtilityOption) {
        val finding = OptionValidator.check(option, currentValues[option.key])
        if (finding == null) localFindings.remove(option.key) else localFindings[option.key] = finding
    }
}
