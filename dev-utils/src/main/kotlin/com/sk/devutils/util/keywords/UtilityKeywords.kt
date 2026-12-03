package com.sk.devutils.util.keywords

object UtilityKeywords {

    private val byUtility: Map<String, List<String>> by lazy {
        TextToolKeywords.all + SecurityToolKeywords.all + CryptoToolKeywords.all + ExpansionToolKeywords.all
    }

    fun forUtility(utilityId: String): List<String> = byUtility[utilityId].orEmpty()

    val ids: Set<String> get() = byUtility.keys
}
