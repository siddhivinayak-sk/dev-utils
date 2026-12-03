package com.sk.devutils.mcp

import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityOption
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode

data class UtilityMcpSchemaPlan(
    val fixedOptions: Map<String, String> = emptyMap(),
    val acceptsInput: Boolean = true,
    val inputRequired: Boolean = true,
    val requiredOptions: Set<String> = emptySet(),
    val outputPath: Boolean = false,
    val outputPathRequired: Boolean = false,
    val limits: UtilityMcpLimits = UtilityMcpLimits()
)

object UtilityMcpToolSchema {

    const val INPUT = "input"
    const val SECONDARY_INPUT = "secondaryInput"
    const val INPUT_BASE64 = "inputBase64"
    const val INPUT_PATH = "inputPath"
    const val OUTPUT_PATH = "outputPath"
    const val MAX_ARGUMENT_DESCRIPTION = 100
    const val MAX_TOOL_DESCRIPTION = 200
    const val SECRET_MARKER = " [secret]"

    private val nodes: JsonNodeFactory = JsonNodeFactory.instance

    fun build(descriptor: UtilityDescriptor, plan: UtilityMcpSchemaPlan): ObjectNode {
        val schema = nodes.objectNode()
        schema.put("type", "object")
        val properties = nodes.objectNode()
        val required = nodes.arrayNode()
        val alternatives = nodes.arrayNode()
        addInputs(descriptor, plan, properties, required, alternatives)
        for (option in descriptor.options) {
            if (option.key in plan.fixedOptions || isHidden(option, plan.fixedOptions)) continue
            properties.set(option.key, optionProperty(option))
            if (isRequired(option, plan)) required.add(nodes.stringNode(option.key))
        }
        if (plan.outputPath) {
            properties.set(OUTPUT_PATH, textProperty("Absolute path of a new result file inside the file allow-list"))
            if (plan.outputPathRequired) required.add(nodes.stringNode(OUTPUT_PATH))
        }
        schema.set("properties", properties)
        if (required.size() > 0) schema.set("required", required)
        if (alternatives.size() > 0) schema.set("anyOf", alternatives)
        schema.put("additionalProperties", false)
        return schema
    }

    fun secretArguments(descriptor: UtilityDescriptor, plan: UtilityMcpSchemaPlan): Set<String> {
        val secrets = LinkedHashSet<String>()
        if (descriptor.sensitiveInput && plan.acceptsInput) {
            secrets += INPUT
            secrets += INPUT_BASE64
            if (descriptor.inputKind == InputKind.DUAL_TEXT) secrets += SECONDARY_INPUT
        }
        descriptor.options
            .filterIsInstance<UtilityOption.TextField>()
            .filter { it.secret && it.key !in plan.fixedOptions }
            .mapTo(secrets) { it.key }
        return secrets
    }

    fun cap(text: String, max: Int): String {
        val flat = text.trim().replace(Regex("\\s+"), " ")
        if (flat.length <= max) return flat
        val room = max - ELLIPSIS.length
        val cut = flat.substring(0, room)
        val boundary = cut.lastIndexOf(' ')
        val trimmed = if (boundary > room / 2) cut.substring(0, boundary) else cut
        return trimmed.trimEnd(',', ';', ':', ' ') + ELLIPSIS
    }

    fun textProperty(description: String): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", "string")
        property.put("description", cap(description, MAX_ARGUMENT_DESCRIPTION))
        return property
    }

    fun integerProperty(description: String, min: Int, max: Int, default: Int): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", "integer")
        property.put("description", cap(description, MAX_ARGUMENT_DESCRIPTION))
        property.put("minimum", min)
        property.put("maximum", max)
        property.put("default", default)
        return property
    }

    fun enumProperty(description: String, values: List<String>, default: String?): ObjectNode {
        val property = textProperty(description)
        property.set("enum", stringArray(values))
        if (default != null) property.put("default", default)
        return property
    }

    private fun addInputs(
        descriptor: UtilityDescriptor,
        plan: UtilityMcpSchemaPlan,
        properties: ObjectNode,
        required: tools.jackson.databind.node.ArrayNode,
        alternatives: tools.jackson.databind.node.ArrayNode
    ) {
        if (!plan.acceptsInput) return
        val sensitive = descriptor.sensitiveInput
        val kind = descriptor.inputKind
        when (kind) {
            InputKind.NONE -> Unit
            InputKind.TEXT, InputKind.DUAL_TEXT -> {
                properties.set(INPUT, inputProperty("Input text", sensitive))
                if (plan.inputRequired) required.add(nodes.stringNode(INPUT))
                if (kind == InputKind.DUAL_TEXT) {
                    properties.set(SECONDARY_INPUT, inputProperty("Secondary input text", sensitive))
                    if (plan.inputRequired && !descriptor.secondaryInputOptional) {
                        required.add(nodes.stringNode(SECONDARY_INPUT))
                    }
                }
            }
            InputKind.TEXT_OR_FILE, InputKind.BINARY, InputKind.IMAGE -> {
                if (kind == InputKind.TEXT_OR_FILE) {
                    properties.set(INPUT, inputProperty("Input text", sensitive))
                }
                properties.set(INPUT_BASE64, base64Property(plan.limits, sensitive))
                properties.set(INPUT_PATH, textProperty("Absolute path of an input file inside the file allow-list"))
                if (plan.inputRequired) {
                    if (kind == InputKind.TEXT_OR_FILE) alternatives.add(requiredOne(INPUT))
                    alternatives.add(requiredOne(INPUT_BASE64))
                    alternatives.add(requiredOne(INPUT_PATH))
                }
            }
        }
    }

    private fun inputProperty(description: String, secret: Boolean): ObjectNode {
        val property = textProperty(if (secret) markSecret(description) else description)
        if (secret) property.put("x-secret", true)
        return property
    }

    private fun base64Property(limits: UtilityMcpLimits, secret: Boolean): ObjectNode {
        val label = "Base64 input bytes, at most ${limits.maxBinaryInputBytes} bytes decoded"
        val property = textProperty(if (secret) markSecret(label) else label)
        property.put("maxLength", limits.base64Length())
        if (secret) property.put("x-secret", true)
        return property
    }

    private fun requiredOne(key: String): ObjectNode {
        val node = nodes.objectNode()
        node.set("required", nodes.arrayNode().add(nodes.stringNode(key)))
        return node
    }

    private fun optionProperty(option: UtilityOption): ObjectNode =
        when (option) {
            is UtilityOption.Choice -> enumProperty(option.label, option.values, option.default.takeIf { it in option.values })
            is UtilityOption.MultiChoice -> multiChoice(option)
            is UtilityOption.Toggle -> {
                val property = nodes.objectNode()
                property.put("type", "boolean")
                property.put("description", cap(option.label, MAX_ARGUMENT_DESCRIPTION))
                property.put("default", option.default)
                property
            }
            is UtilityOption.IntRange -> integerProperty(option.label, option.min, option.max, option.default)
            is UtilityOption.TextField -> textField(option)
            is UtilityOption.Charset -> {
                val property = textProperty(option.label)
                if (option.default.isNotEmpty()) property.put("default", option.default)
                property
            }
        }

    private fun multiChoice(option: UtilityOption.MultiChoice): ObjectNode {
        val property = nodes.objectNode()
        property.put("type", "array")
        property.put("description", cap(option.label, MAX_ARGUMENT_DESCRIPTION))
        val items = nodes.objectNode()
        items.put("type", "string")
        items.set("enum", stringArray(option.values))
        property.set("items", items)
        property.put("uniqueItems", true)
        property.set("default", stringArray(option.defaults))
        return property
    }

    private fun textField(option: UtilityOption.TextField): ObjectNode {
        val property = textProperty(if (option.secret) markSecret(option.label) else option.label)
        if (option.default.isNotEmpty() && !option.secret) property.put("default", option.default)
        if (option.secret) property.put("x-secret", true)
        return property
    }

    private fun markSecret(label: String): String =
        cap(label, MAX_ARGUMENT_DESCRIPTION - SECRET_MARKER.length) + SECRET_MARKER

    private fun isHidden(option: UtilityOption, fixed: Map<String, String>): Boolean {
        val condition = option.visibleWhen ?: return false
        if (fixed.isEmpty() || !fixed.keys.containsAll(condition.referencedKeys)) return false
        return !condition.evaluate(fixed)
    }

    private fun isRequired(option: UtilityOption, plan: UtilityMcpSchemaPlan): Boolean {
        if (option.key in plan.requiredOptions) return true
        return option is UtilityOption.TextField && option.required && option.visibleWhen == null
    }

    private fun stringArray(values: List<String>): tools.jackson.databind.node.ArrayNode {
        val array = nodes.arrayNode()
        values.forEach { array.add(nodes.stringNode(it)) }
        return array
    }

    private const val ELLIPSIS = "..."
}
