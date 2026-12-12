package com.sk.devutils.util.spi

import com.sk.devutils.util.examples.UtilityExamples
import com.sk.devutils.util.keywords.UtilityKeywords

data class UtilityDescriptor(
    val id: String,
    val displayName: String,
    val category: UtilityCategory,
    val summary: String,
    val inputKind: InputKind,
    val options: List<UtilityOption>,
    val syntaxStyle: SyntaxStyle,
    val isSecurityTool: Boolean,
    val sensitiveInput: Boolean = false,
    val inputCaptions: InputCaptions = InputCaptions.DEFAULT,
    val keywords: List<String> = UtilityKeywords.forUtility(id),
    val examples: List<UtilityExample> = UtilityExamples.forUtility(id),
    val autoRunDefault: Boolean = false,
    val autoRunWhen: OptionCondition? = null,
    val reverse: ReverseRule? = null,
    val listed: Boolean = true,
    val secondaryInputOptional: Boolean = false,
    val actionOption: String? = null,
    val sharedOptions: List<List<String>> = emptyList(),
    val autoRunSupported: Boolean = true,
    val pipelineForbiddenWhen: OptionCondition? = null,
    val sideEffectAwareExecution: Boolean = false,
    val sideEffectAwareWhen: OptionCondition? = null,
    val inputOptionalWhen: OptionCondition? = null
)

data class InputCaptions(
    val primaryKey: String,
    val secondaryKey: String?,
    val primaryPlaceholderKey: String?,
    val secondaryPlaceholderKey: String?
) {
    companion object {
        val DEFAULT = InputCaptions("tab.input.caption", "tab.input.secondary.caption", null, null)

        fun forUtility(utilityId: String): InputCaptions =
            InputCaptions(
                "utility.$utilityId.input.caption",
                "utility.$utilityId.input.secondary.caption",
                "utility.$utilityId.input.placeholder",
                "utility.$utilityId.input.secondary.placeholder"
            )
    }
}

data class UtilityExample(
    val id: String,
    val titleKey: String,
    val input: String,
    val secondary: String?,
    val options: Map<String, String>,
    val binaryInput: ExampleBinary? = null
)

class ExampleBinary(val fileName: String, val bytes: ByteArray) {

    override fun equals(other: Any?): Boolean =
        other is ExampleBinary && other.fileName == fileName && other.bytes.contentEquals(bytes)

    override fun hashCode(): Int = 31 * fileName.hashCode() + bytes.contentHashCode()

    override fun toString(): String = "ExampleBinary($fileName, ${bytes.size} bytes)"
}

data class ReverseRule(val optionKey: String, val mapping: Map<String, String>)
