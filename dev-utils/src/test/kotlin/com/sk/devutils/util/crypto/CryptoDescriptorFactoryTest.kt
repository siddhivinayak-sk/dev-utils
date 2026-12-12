package com.sk.devutils.util.crypto
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.jose.JwtProvider
import com.sk.devutils.ui.tab.OptionFormBuilder
import com.sk.devutils.ui.tab.OptionFormState
import com.sk.devutils.ui.tab.OptionLabels
import com.sk.devutils.ui.tab.OptionValidator
import com.sk.devutils.util.spi.FileLoad
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import java.util.Locale
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JPasswordField
import javax.swing.SwingUtilities
import org.junit.jupiter.api.AfterAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
class CryptoDescriptorFactoryTest {
    private val utilities = CryptoUtilityCatalog.utilities(registry, engine)
    @Test
    fun `traditional private key format choice keeps stored values`() {
        SwingUtilities.invokeAndWait {
            val descriptor = utility(OperationCategory.JWK).descriptor
            val key = CryptoOptionKeys.parameterKey("privateFormat")
            val state = OptionFormState(descriptor.options, mapOf(CryptoOptionKeys.ALGORITHM to "jwk-convert"))
            val form = OptionFormBuilder.build(state, descriptor.id)
            val choice = assertIs<JComboBox<*>>(form.componentFor(key))
            assertEquals("AUTO", choice.selectedItem)
            choice.selectedItem = "SEC1"
            assertEquals("SEC1", state.value(key))
            val option = descriptor.options.single { it.key == key }
            assertEquals("Traditional EC (SEC1)", OptionLabels.choice(descriptor.id, option, "SEC1", Locale.ENGLISH))
            choice.selectedItem = "DSA_TRADITIONAL"
            assertEquals("DSA_TRADITIONAL", state.value(key))
            assertEquals("Traditional DSA", OptionLabels.choice(descriptor.id, option, "DSA_TRADITIONAL", Locale.ENGLISH))
            form.setValues(mapOf(CryptoOptionKeys.ALGORITHM to "jwk-thumbprint"))
            assertFalse(state.isVisible(key))
        }
    }

    @Test
    fun `nested JWT content type checkbox updates the create form`() {
        SwingUtilities.invokeAndWait {
            val utility = utility(OperationCategory.JWT)
            val key = CryptoOptionKeys.parameterKey(JwtProvider.INCLUDE_NESTED_CONTENT_TYPE)
            val state = OptionFormState(utility.descriptor.options, mapOf(CryptoOptionKeys.DIRECTION to "FORWARD"))
            val form = OptionFormBuilder.build(state, utility.descriptor.id)
            val checkbox = form.componentFor(key) as JCheckBox
            assertTrue(state.isVisible(key))
            assertFalse(checkbox.isSelected)
            checkbox.doClick()
            assertEquals("true", state.requestValues[key])
            form.setValues(mapOf(CryptoOptionKeys.DIRECTION to "REVERSE"))
            assertFalse(state.isVisible(key))
        }
    }
    @Test
    fun `each option is visible exactly for the algorithms that use it`() {
        val problems = utilities.flatMap { utility ->
            val options = utility.descriptor.options
            utility.algorithms.flatMap { algorithm ->
                val visible = OptionFormState(options, mapOf(CryptoOptionKeys.ALGORITHM to algorithm.id)).visibleKeys()
                options.mapNotNull { option ->
                    val expected = expectedVisible(option.key, algorithm) ?: return@mapNotNull null
                    "${utility.descriptor.id}.${option.key} for ${algorithm.id}: expected $expected"
                        .takeIf { expected != option.key in visible }
                }
            }
        }
        assertEquals(emptyList(), problems)
    }
    @Test
    fun `direction scoped parameters are shown only for their direction`() {
        val scoped = utilities.flatMap { utility ->
            utility.algorithms.flatMap { algorithm ->
                algorithm.parameterSchema.definitions.filter { it.direction != null }.map { Triple(utility, algorithm, it) }
            }
        }
        assertEquals(
            setOf("crypto.jwe", "crypto.jwt"),
            scoped.map { it.first.descriptor.id }.toSet()
        )
        scoped.forEach { (utility, algorithm, definition) ->
            val key = CryptoOptionKeys.parameterKey(definition.name)
            OperationDirection.entries.forEach { direction ->
                val values = mapOf(CryptoOptionKeys.ALGORITHM to algorithm.id, CryptoOptionKeys.DIRECTION to direction.name)
                val visible = key in OptionFormState(utility.descriptor.options, values).visibleKeys()
                assertEquals(direction == definition.direction, visible, "${utility.descriptor.id}.$key for $direction")
            }
        }
    }
    @Test
    fun `key options exist only when an algorithm of the tool uses them`() {
        utilities.forEach { utility ->
            val keys = utility.descriptor.options.map { it.key }.toSet()
            val id = utility.descriptor.id
            assertEquals(utility.algorithms.any(CryptoDescriptorFactory::usesKey), CryptoOptionKeys.KEY in keys, id)
            assertEquals(utility.algorithms.any(CryptoDescriptorFactory::usesKey), CryptoOptionKeys.KEY_ENCODING in keys, id)
            assertEquals(utility.algorithms.any(CryptoDescriptorFactory::usesKeyPassword), CryptoOptionKeys.KEY_PASSWORD in keys, id)
            assertEquals(utility.algorithms.any { it.supportsDirection }, CryptoOptionKeys.DIRECTION in keys, id)
        }
    }
    @Test
    fun `conditions are left out when every algorithm shows the option`() {
        val problems = utilities.flatMap { utility ->
            val options = utility.descriptor.options
            val allIds = utility.algorithms.map { it.id }.toSet()
            options.mapNotNull { option ->
                val shownFor = utility.algorithms.filter { algorithm ->
                    option.key in OptionFormState(options, mapOf(CryptoOptionKeys.ALGORITHM to algorithm.id)).visibleKeys()
                }
                val directionScoped = utility.algorithms.any { algorithm ->
                    algorithm.parameterSchema.definition(option.key.removePrefix(CryptoOptionKeys.PARAMETER_PREFIX))?.direction != null
                }
                val listsAll = algorithmEquals(option.visibleWhen).any { it.values == allIds }
                when {
                    shownFor.size == allIds.size && option.visibleWhen != null && !directionScoped ->
                        "${utility.descriptor.id}.${option.key} has a condition"
                    listsAll -> "${utility.descriptor.id}.${option.key} lists every algorithm"
                    else -> null
                }
            }
        }
        assertEquals(emptyList(), problems)
        assertTrue(utilities.any { utility -> utility.descriptor.options.any { it.visibleWhen != null } })
    }
    @Test
    fun `keys are multi line secrets loaded as keys and key passwords are masked`() {
        val keyed = utilities.filter { utility -> utility.descriptor.options.any { it.key == CryptoOptionKeys.KEY } }
        assertTrue(keyed.isNotEmpty())
        keyed.forEach { utility ->
            val options = utility.descriptor.options.associateBy { it.key }
            val key = assertIs<UtilityOption.TextField>(options.getValue(CryptoOptionKeys.KEY))
            assertTrue(key.secret, utility.descriptor.id)
            assertEquals(CryptoDescriptorFactory.KEY_ROWS, key.rows)
            assertEquals(FileLoad.KEY, key.fileLoad)
            options[CryptoOptionKeys.KEY_PASSWORD]?.let { option ->
                val password = assertIs<UtilityOption.TextField>(option)
                assertTrue(password.secret, utility.descriptor.id)
                assertEquals(1, password.rows)
            }
        }
        assertTrue(keyed.any { utility -> utility.descriptor.options.any { it.key == CryptoOptionKeys.KEY_PASSWORD } })
    }
    @Test
    fun `password inputs are sensitive and the keystore password is a secret`() {
        val sensitive = utilities.filter { it.descriptor.sensitiveInput }.map { it.descriptor.id }.toSet()
        assertEquals(setOf("crypto.password-hash", "crypto.kdf"), sensitive)
        val viewer = utility(OperationCategory.CERTIFICATE).descriptor.options.associateBy { it.key }
        val password = assertIs<UtilityOption.TextField>(viewer.getValue(CryptoOptionKeys.parameterKey("password")))
        assertTrue(password.secret)
        assertEquals(1, password.rows)
        val jwk = utility(OperationCategory.JWK).descriptor.options.associateBy { it.key }
        val outputPassword = assertIs<UtilityOption.TextField>(jwk.getValue(CryptoOptionKeys.parameterKey("outputPassword")))
        assertTrue(outputPassword.secret)
        assertEquals(1, outputPassword.rows)
        SwingUtilities.invokeAndWait {
            val descriptor = utility(OperationCategory.JWK).descriptor
            val state = OptionFormState(descriptor.options, mapOf(CryptoOptionKeys.ALGORITHM to "jwk-convert"))
            val form = OptionFormBuilder.build(state, descriptor.id)
            assertIs<JPasswordField>(form.componentFor(outputPassword.key))
            val persisted = com.sk.devutils.util.spi.SecretOptions.persistable(
                descriptor, mapOf(outputPassword.key to "secret"), ""
            )
            assertFalse(outputPassword.key in persisted)
        }
    }
    @Test
    fun `direction labels follow the tool category and keep the stored values`() {
        val expected = mapOf(
            OperationCategory.SYMMETRIC_CIPHER to ("Encrypt" to "Decrypt"),
            OperationCategory.ASYMMETRIC_CIPHER to ("Encrypt" to "Decrypt"),
            OperationCategory.JWE to ("Encrypt" to "Decrypt"),
            OperationCategory.SIGNATURE to ("Sign" to "Verify"),
            OperationCategory.JWS to ("Sign" to "Verify"),
            OperationCategory.MAC to ("Generate" to "Verify"),
            OperationCategory.PASSWORD_HASH to ("Hash" to "Verify"),
            OperationCategory.KEY_ENCAPSULATION to ("Encapsulate" to "Decapsulate"),
            OperationCategory.ENCODING to ("Encode" to "Decode"),
            OperationCategory.JWT to ("Create" to "Decode and validate")
        )
        OperationCategory.entries.forEach { category ->
            val (forward, reverse) = expected[category] ?: ("Forward" to "Reverse")
            val labels = CryptoDirectionLabels.forCategory(category, Locale.ROOT)
            assertEquals(mapOf(OperationDirection.FORWARD to forward, OperationDirection.REVERSE to reverse), labels, category.name)
        }
        utilities.forEach { utility ->
            val direction = utility.descriptor.options.firstOrNull { it.key == CryptoOptionKeys.DIRECTION } ?: return@forEach
            val choice = assertIs<UtilityOption.Choice>(direction)
            assertEquals(OperationDirection.entries.map { it.name }, choice.values)
            val labels = CryptoDirectionLabels.forCategory(utility.tool.category, Locale.ROOT)
            OperationDirection.entries.forEach { value ->
                assertEquals(labels.getValue(value), OptionLabels.choice(utility.descriptor.id, choice, value.name, Locale.ROOT))
            }
        }
        val symmetric = utility(OperationCategory.SYMMETRIC_CIPHER).descriptor.options.single { it.key == CryptoOptionKeys.DIRECTION }
        assertEquals("Decrypt", OptionLabels.choice("crypto.symmetric", symmetric, "REVERSE", Locale.ROOT))
    }
    @Test
    fun `encoding choices show readable labels`() {
        val expected = mapOf(
            "AUTO" to "Automatic",
            "RAW" to "Raw",
            "HEX" to "Hex",
            "BASE64" to "Base64",
            "BASE64URL" to "Base64 URL-safe",
            "BASE32" to "Base32"
        )
        assertEquals(CryptoTextEncoding.names.toSet(), expected.keys)
        val encodingChoices = utilities.flatMap { utility ->
            utility.descriptor.options.filterIsInstance<UtilityOption.Choice>()
                .filter { it.valueLabelPrefix == CryptoDescriptorFactory.ENCODING_LABEL_PREFIX }
                .map { utility.descriptor.id to it }
        }
        assertTrue(encodingChoices.any { it.second.key == CryptoOptionKeys.OUTPUT_ENCODING })
        encodingChoices.forEach { (id, choice) ->
            choice.values.forEach { value ->
                assertEquals(expected.getValue(value), OptionLabels.choice(id, choice, value, Locale.ROOT), "$id.${choice.key}")
            }
        }
    }
    @Test
    fun `hidden invalid parameters do not block run and are sent as defaults`() {
        var checked = 0
        utilities.forEach { utility ->
            val options = utility.descriptor.options
            utility.algorithms.forEach { algorithm ->
                val selected = mapOf(CryptoOptionKeys.ALGORITHM to algorithm.id)
                val hidden = options.map { it.key }.toSet() - OptionFormState(options, selected).visibleKeys()
                val invalid = options.filter { it.key in hidden && invalidValue(it) != null }
                    .associate { it.key to invalidValue(it)!! }
                if (invalid.isEmpty()) return@forEach
                val state = OptionFormState(options, selected + invalid)
                assertTrue(invalid.keys.any { state.findingFor(it) != null }, utility.descriptor.id)
                assertTrue(state.blockingFindings().none { it.optionKey in invalid.keys }, "${utility.descriptor.id} ${algorithm.id}")
                val sent = state.requestValues
                options.filter { it.key in invalid.keys }.forEach { option ->
                    assertEquals(OptionValidator.defaultValue(option), sent[option.key], "${utility.descriptor.id}.${option.key}")
                }
                checked++
            }
        }
        assertTrue(checked > 0)
    }
    @Test
    fun `a hash algorithm without parameters runs while another algorithm parameter is invalid`() {
        val hash = utility(OperationCategory.HASH)
        val outputLength = CryptoOptionKeys.parameterKey("outputLength")
        val state = OptionFormState(
            hash.descriptor.options,
            mapOf(CryptoOptionKeys.ALGORITHM to "SHA-256", outputLength to "-5")
        )
        assertFalse(state.isVisible(outputLength))
        assertFalse(state.runBlocked)
        val request = UtilityRequest(
            "abc".toByteArray(Charsets.UTF_8), null, state.requestValues, Charsets.UTF_8,
            CancellationToken.NEVER, ProgressSink.IGNORED
        )
        assertEquals(emptyList(), hash.validate(request))
        assertEquals(SHA256_ABC, String(hash.run(request).output, Charsets.UTF_8))
        state.update(CryptoOptionKeys.ALGORITHM, "SHAKE256")
        assertTrue(state.isVisible(outputLength))
    }
    @Test
    fun `byte parameter encoding is shown when the selected algorithm has a byte parameter`() {
        val withBytes = utilities.filter { utility -> utility.descriptor.options.any { it.key == CryptoOptionKeys.BYTES_ENCODING } }
        assertTrue(withBytes.isNotEmpty())
        withBytes.forEach { utility ->
            val option = utility.descriptor.options.single { it.key == CryptoOptionKeys.BYTES_ENCODING }
            val anyBytes = utility.algorithms.filter { algorithm ->
                algorithm.parameterSchema.definitions.any { it.kind == ParameterKind.BYTES }
            }
            if (anyBytes.size == utility.algorithms.size) {
                assertNull(option.visibleWhen, utility.descriptor.id)
            } else {
                assertNotNull(option.visibleWhen, utility.descriptor.id)
            }
        }
    }
    private fun expectedVisible(key: String, algorithm: AlgorithmDescriptor): Boolean? = when {
        key.startsWith(CryptoOptionKeys.PARAMETER_PREFIX) ->
            algorithm.parameterSchema.definition(key.removePrefix(CryptoOptionKeys.PARAMETER_PREFIX))
                ?.let { it.direction == null || it.direction == OperationDirection.FORWARD } ?: false
        key == CryptoOptionKeys.KEY || key == CryptoOptionKeys.KEY_ENCODING -> takesKey(algorithm)
        key == CryptoOptionKeys.KEY_PASSWORD -> takesKey(algorithm) && algorithm.keyRequirement.keyKind !in PASSWORDLESS_KINDS
        key == CryptoOptionKeys.DIRECTION -> algorithm.supportsDirection
        key == CryptoOptionKeys.BYTES_ENCODING -> algorithm.parameterSchema.definitions.any { it.kind == ParameterKind.BYTES }
        else -> null
    }
    private fun takesKey(algorithm: AlgorithmDescriptor): Boolean =
        algorithm.keyRequirement.keyKind != KeyKind.NONE || algorithm.keyRequirement.keyRequired
    private fun algorithmEquals(condition: OptionCondition?): List<OptionCondition.Equals> = when (condition) {
        null -> emptyList()
        is OptionCondition.Equals -> listOf(condition).filter { it.key == CryptoOptionKeys.ALGORITHM }
        is OptionCondition.Any -> condition.conditions.flatMap(::algorithmEquals)
        is OptionCondition.All -> condition.conditions.flatMap(::algorithmEquals)
        is OptionCondition.Not -> algorithmEquals(condition.condition)
        else -> emptyList()
    }
    private fun invalidValue(option: UtilityOption): String? = when (option) {
        is UtilityOption.Choice, is UtilityOption.MultiChoice, is UtilityOption.Toggle -> "not-a-listed-value"
        is UtilityOption.IntRange -> (option.max.toLong() + 1).toString()
        else -> null
    }
    private fun utility(category: OperationCategory): CryptoOperationUtility = utilities.single { it.tool.category == category }
    companion object {
        private const val SHA256_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        private val PASSWORDLESS_KINDS = setOf(KeyKind.SYMMETRIC, KeyKind.PASSWORD)
        private val registry: OperationRegistry = OperationRegistry.createDefault()
        private val engine: ExecutionEngine = ExecutionEngine(registry, 1)
        @JvmStatic
        @AfterAll
        fun closeEngine() {
            engine.close()
        }
    }
}
