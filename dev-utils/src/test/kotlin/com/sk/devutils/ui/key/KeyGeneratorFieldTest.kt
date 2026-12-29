package com.sk.devutils.ui.key

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.devutils.ui.tab.OptionBackground
import com.sk.devutils.ui.tab.OptionFieldSupport
import com.sk.devutils.ui.tab.OptionFormBuilder
import com.sk.devutils.ui.tab.OptionFormState
import com.sk.devutils.ui.tab.SecretBlockField
import com.sk.devutils.util.crypto.CryptoOptionKeys
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import com.sk.devutils.util.crypto.KeyFieldContext
import com.sk.devutils.util.crypto.KeyGeneratorTool
import com.sk.devutils.util.crypto.KeyGeneratorTool.KeyType
import com.sk.devutils.util.crypto.KeyHalf
import com.sk.devutils.util.spi.FileLoad
import com.sk.devutils.util.spi.UtilityOption
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeAll

class KeyGeneratorFieldTest {
    private val registry = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(registry, 1)

    @AfterTest
    fun close() {
        engine.close()
    }

    private val edwards = KeyFieldContext(listOf(KeyType.ED25519, KeyType.ED448), KeyHalf.PRIVATE, "Ed25519")

    @Test
    fun controllerRestrictsTheKeyGeneratorOptions() {
        val controller = KeyGeneratorController(edwards)
        val keyType = assertIs<UtilityOption.Choice>(controller.options.first { it.key == KeyGeneratorTool.OPTION_KEY_TYPE })
        assertEquals(listOf("ED25519", "ED448"), keyType.values)
        assertEquals("ED25519", keyType.default)
        val format = assertIs<UtilityOption.Choice>(controller.options.first { it.key == KeyGeneratorTool.OPTION_FORMAT })
        assertEquals(listOf("PEM", "JWK"), format.values)
        assertTrue(controller.options.none { it.key == KeyGeneratorTool.OPTION_PRIVATE_KEY_PASSWORD })
        assertTrue(controller.options.none { it.key in setOf(
            KeyGeneratorTool.OPTION_DOCUMENT, KeyGeneratorTool.OPTION_SUBJECT, KeyGeneratorTool.OPTION_VALIDITY_DAYS
        ) })
        assertEquals(KeyType.ED25519, controller.keyTypeOf(mapOf(KeyGeneratorTool.OPTION_KEY_TYPE to "RSA_4096")))
    }

    @Test
    fun documentFieldsFollowTheStandaloneGeneratorChoice() {
        val form = OptionFormBuilder.build(OptionFormState(KeyGeneratorTool().descriptor.options), KeyGeneratorTool.ID)
        val subject = assertNotNull(form.componentFor(KeyGeneratorTool.OPTION_SUBJECT))
        val validity = assertNotNull(form.componentFor(KeyGeneratorTool.OPTION_VALIDITY_DAYS))
        assertFalse(subject.isVisible)
        assertFalse(validity.isVisible)
        form.setValues(mapOf(KeyGeneratorTool.OPTION_KEY_TYPE to "ED25519", KeyGeneratorTool.OPTION_DOCUMENT to "CSR"))
        assertTrue(subject.isVisible)
        assertFalse(validity.isVisible)
        form.setValues(mapOf(KeyGeneratorTool.OPTION_DOCUMENT to "SELF_SIGNED"))
        assertTrue(subject.isVisible)
        assertTrue(validity.isVisible)
        form.setValues(mapOf(KeyGeneratorTool.OPTION_DOCUMENT to "NONE"))
        assertFalse(subject.isVisible)
        assertFalse(validity.isVisible)
    }

    @Test
    fun generatedKeysFillTheHalfTheDirectionNeeds() {
        val key = KeyGeneratorController(edwards).generate(mapOf(
            KeyGeneratorTool.OPTION_KEY_TYPE to "ED25519", KeyGeneratorTool.OPTION_DOCUMENT to "CSR"
        ))
        assertTrue(key.privateText.startsWith("-----BEGIN PRIVATE KEY-----"))
        assertTrue(key.privateText.trimEnd().endsWith("-----END PRIVATE KEY-----"))
        val publicText = assertNotNull(key.publicText)
        assertTrue(publicText.startsWith("-----BEGIN PUBLIC KEY-----"))
        assertEquals(key.privateText, key.fieldText(KeyHalf.PRIVATE))
        assertEquals(publicText, key.fieldText(KeyHalf.PUBLIC))
        assertEquals(publicText, key.otherHalf(KeyHalf.PRIVATE))
        assertEquals(key.privateText, key.otherHalf(KeyHalf.PUBLIC))
        assertFalse(key.toString().contains("PRIVATE KEY"))

        val aes = KeyGeneratorController(KeyFieldContext(listOf(KeyType.AES_256), KeyHalf.PUBLIC))
            .generate(mapOf(KeyGeneratorTool.OPTION_SYMMETRIC_FORMAT to "HEX"))
        assertNull(aes.publicText)
        assertTrue(Regex("[0-9a-f]{64}\n").matches(aes.fieldText(KeyHalf.PUBLIC)))
        assertNull(aes.otherHalf(KeyHalf.PUBLIC))
    }

    @Test
    fun panelGeneratesCopiesAndReportsFindings() {
        val copies = ArrayList<String>()
        val panel = KeyGeneratorPanel(
            KeyGeneratorController(edwards.copy(half = KeyHalf.PUBLIC)),
            OptionBackground.Immediate
        ) { copies += it }
        assertNull(panel.fieldText)
        assertFalse(panel.copyPublicButton.isEnabled)
        panel.generateButton.doClick(0)
        val key = assertNotNull(panel.generated)
        assertEquals(key.publicText, panel.fieldText)
        assertEquals(key.publicText, panel.publicArea.text)
        assertFalse(panel.statusLabel.text.contains("BEGIN"))
        panel.copyPublicButton.doClick(0)
        panel.copyPrivateButton.doClick(0)
        assertEquals(listOf(key.publicText, key.privateText), copies)

        val pq = KeyGeneratorPanel(
            KeyGeneratorController(KeyFieldContext(listOf(KeyType.ML_KEM_768), KeyHalf.PUBLIC)),
            OptionBackground.Immediate
        ) { copies += it }
        pq.form.setValues(mapOf(KeyGeneratorTool.OPTION_FORMAT to "JWK"))
        pq.generate()
        assertNull(pq.generated)
        assertTrue(pq.statusLabel.text.contains("JWK export is not available"))
    }

    @Test
    fun keyFieldsOfferGenerateWithTheSelectedAlgorithm() {
        val signature = CryptoUtilityCatalog.utilities(registry, engine).first { it.tool.category == OperationCategory.SIGNATURE }
        var seen: KeyFieldContext? = null
        val actions = KeyFieldActions(signature) { _, context ->
            seen = context
            "-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PUBLIC KEY-----\n"
        }
        val values = mapOf(CryptoOptionKeys.ALGORITHM to "Ed25519", CryptoOptionKeys.DIRECTION to OperationDirection.REVERSE.name)
        val form = OptionFormBuilder.build(
            OptionFormState(signature.descriptor.options, values),
            signature.descriptor.id,
            OptionFieldSupport(clipboard = { null }, secretActions = actions)
        )
        val field = assertIs<SecretBlockField>(form.componentFor(CryptoOptionKeys.KEY))
        val generate = field.extraButtons.single()
        assertEquals("", generate.text)
        assertNotNull(generate.icon)
        assertEquals("Generate Key", generate.accessibleContext.accessibleName)
        generate.doClick(0)
        val context = assertNotNull(seen)
        assertEquals(KeyHalf.PUBLIC, context.half)
        assertEquals(listOf(KeyType.ED25519), context.keyTypes)
        assertTrue(form.state.value(CryptoOptionKeys.KEY).orEmpty().startsWith("-----BEGIN PUBLIC KEY-----"))

        val textBlock = UtilityOption.TextField("words", "Words", "", required = false, secret = true, rows = 4, fileLoad = FileLoad.TEXT)
        val plain = OptionFormBuilder.build(OptionFormState(listOf(textBlock)), null, OptionFieldSupport(secretActions = actions))
        assertTrue(assertIs<SecretBlockField>(plain.componentFor("words")).extraButtons.isEmpty())
        val generic = KeyFieldActions(null) { _, _ -> null }
        assertEquals(KeyFieldContext.ANY, generic.contextFor(field))
    }

    companion object {
        @JvmStatic
        @BeforeAll
        fun useHeadlessToolkit() {
            if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        }
    }
}
