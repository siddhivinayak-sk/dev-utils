package com.sk.devutils.util.examples

import com.sk.devutils.util.spi.ExampleBinary
import com.sk.devutils.util.spi.UtilityExample

object UtilityExamples {

    private val byUtility: Map<String, List<UtilityExample>> by lazy {
        EncodingExamples.all + FormatExamples.all + ConvertExamples.all + GenerateExamples.all +
            InspectExamples.all + SecurityExamples.all + CryptoExamples.all + ExpansionExamples.all
    }

    fun forUtility(utilityId: String): List<UtilityExample> = byUtility[utilityId].orEmpty()

    fun titleKey(utilityId: String, exampleId: String): String = "utility.$utilityId.example.$exampleId.title"
}

internal class ExampleSet(private val utilityId: String) {

    private val items = mutableListOf<UtilityExample>()

    fun add(
        id: String,
        input: String = "",
        secondary: String? = null,
        options: Map<String, String> = emptyMap(),
        binaryInput: ExampleBinary? = null
    ): ExampleSet {
        items += UtilityExample(id, UtilityExamples.titleKey(utilityId, id), input, secondary, options, binaryInput)
        return this
    }

    fun build(): Pair<String, List<UtilityExample>> = utilityId to items.toList()
}

internal fun examplesOf(utilityId: String, block: ExampleSet.() -> Unit): Pair<String, List<UtilityExample>> =
    ExampleSet(utilityId).apply(block).build()
