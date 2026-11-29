package com.sk.cryptoutils.app

import com.sk.cryptoutils.crypto.analysis.CertificateViewerProvider
import com.sk.cryptoutils.crypto.analysis.HashIdentifierProvider
import com.sk.cryptoutils.crypto.analysis.JwtAnalyzerProvider
import com.sk.cryptoutils.crypto.analysis.RandomGeneratorProvider
import com.sk.cryptoutils.crypto.asymmetric.AsymmetricEncryptionProvider
import com.sk.cryptoutils.crypto.asymmetric.KeyAgreementProvider
import com.sk.cryptoutils.crypto.asymmetric.KeyEncapsulationProvider
import com.sk.cryptoutils.crypto.encoding.EncodingToolProvider
import com.sk.cryptoutils.crypto.hash.HashProvider
import com.sk.cryptoutils.crypto.jose.JoseDecoderProvider
import com.sk.cryptoutils.crypto.jose.JweProvider
import com.sk.cryptoutils.crypto.jose.JwkProvider
import com.sk.cryptoutils.crypto.jose.JwsProvider
import com.sk.cryptoutils.crypto.jose.JwtProvider
import com.sk.cryptoutils.crypto.kdf.KdfOperationProvider
import com.sk.cryptoutils.crypto.mac.MacOperationProvider
import com.sk.cryptoutils.crypto.password.PasswordHashOperationProvider
import com.sk.cryptoutils.crypto.signature.SignatureOperationProvider
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.symmetric.SymmetricOperationProvider

class OperationRegistry(providers: List<OperationProvider>) {

    private val providersByCategory: Map<OperationCategory, OperationProvider>
    private val providersByAlgorithm: Map<String, OperationProvider>
    private val descriptorsByAlgorithm: Map<String, AlgorithmDescriptor>
    private val descriptorsByCategory: Map<OperationCategory, List<AlgorithmDescriptor>>

    init {
        require(providers.isNotEmpty()) { "At least one provider is required" }
        providersByCategory = indexProvidersByCategory(providers)
        val providerIndex = LinkedHashMap<String, OperationProvider>()
        val descriptorIndex = LinkedHashMap<String, AlgorithmDescriptor>()
        val byCategory = LinkedHashMap<OperationCategory, MutableList<AlgorithmDescriptor>>()
        for (provider in providers) {
            for (descriptor in provider.algorithms()) {
                require(!descriptorIndex.containsKey(descriptor.id)) {
                    "Duplicate algorithm id: ${descriptor.id}"
                }
                providerIndex[descriptor.id] = provider
                descriptorIndex[descriptor.id] = descriptor
                byCategory.getOrPut(descriptor.category) { mutableListOf() }.add(descriptor)
            }
        }
        providersByAlgorithm = providerIndex
        descriptorsByAlgorithm = descriptorIndex
        descriptorsByCategory = byCategory.mapValues { it.value.toList() }
    }

    fun providers(): List<OperationProvider> = providersByCategory.values.toList()

    fun categories(): List<OperationCategory> = providersByCategory.keys.toList()

    fun provider(category: OperationCategory): OperationProvider =
        providersByCategory[category]
            ?: throw IllegalArgumentException("No provider for category: $category")

    fun providerFor(algorithmId: String): OperationProvider =
        providersByAlgorithm[algorithmId]
            ?: throw IllegalArgumentException("Unknown algorithm id: $algorithmId")

    fun algorithm(algorithmId: String): AlgorithmDescriptor =
        descriptorsByAlgorithm[algorithmId]
            ?: throw IllegalArgumentException("Unknown algorithm id: $algorithmId")

    fun algorithmsFor(category: OperationCategory): List<AlgorithmDescriptor> =
        descriptorsByCategory[category].orEmpty()

    fun allAlgorithms(): List<AlgorithmDescriptor> = descriptorsByAlgorithm.values.toList()

    private fun indexProvidersByCategory(
        providers: List<OperationProvider>
    ): Map<OperationCategory, OperationProvider> {
        val index = LinkedHashMap<OperationCategory, OperationProvider>()
        for (provider in providers) {
            require(!index.containsKey(provider.category)) {
                "Duplicate provider for category: ${provider.category}"
            }
            index[provider.category] = provider
        }
        return index
    }

    companion object {

        fun createDefault(): OperationRegistry = OperationRegistry(defaultProviders())

        fun defaultProviders(): List<OperationProvider> = listOf(
            HashProvider(),
            MacOperationProvider(),
            PasswordHashOperationProvider(),
            KdfOperationProvider(),
            SymmetricOperationProvider(),
            AsymmetricEncryptionProvider(),
            KeyAgreementProvider(),
            KeyEncapsulationProvider(),
            SignatureOperationProvider(),
            EncodingToolProvider(),
            RandomGeneratorProvider(),
            HashIdentifierProvider(),
            JwtAnalyzerProvider(),
            CertificateViewerProvider(),
            JwkProvider(),
            JweProvider(),
            JwsProvider(),
            JwtProvider(),
            JoseDecoderProvider()
        )
    }
}
