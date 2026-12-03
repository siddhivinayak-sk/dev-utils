package com.sk.devutils.ui.tab

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.inspect.JwtTool
import com.sk.devutils.util.jose.JoseComboCodec
import com.sk.devutils.util.jose.JoseComboUtility
import com.sk.devutils.util.spi.UtilityRequest
import java.security.KeyPairGenerator
import java.util.Base64
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SharedKeyOptionsTest {
    private val jose = JoseComboUtility()

    private fun form(descriptorOptions: com.sk.devutils.util.spi.UtilityDescriptor): OptionForm =
        OptionFormBuilder.build(OptionFormState(descriptorOptions.options, emptyMap()), descriptorOptions.id).also {
            it.sharedGroups = descriptorOptions.sharedOptions
        }

    private fun <T> onEdt(block: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    @Test
    fun `keys entered for unwrap are kept for wrap and stay in sync both ways`() = onEdt {
        val form = form(jose.descriptor)
        form.controlChanged(JoseComboUtility.DECRYPTION_KEY, "shared-cek")
        form.controlChanged(JoseComboUtility.VERIFICATION_KEY, "shared-hmac")
        form.controlChanged(JoseComboUtility.MODE, JoseComboUtility.MODE_WRAP)
        assertEquals("shared-cek", form.state.value(JoseComboUtility.ENCRYPTION_KEY))
        assertEquals("shared-hmac", form.state.value(JoseComboUtility.SIGNING_KEY))
        form.controlChanged(JoseComboUtility.ENCRYPTION_KEY, "rotated-cek")
        form.controlChanged(JoseComboUtility.MODE, JoseComboUtility.MODE_UNWRAP)
        assertEquals("rotated-cek", form.state.value(JoseComboUtility.DECRYPTION_KEY))
        assertEquals("shared-hmac", form.state.value(JoseComboUtility.VERIFICATION_KEY))
    }

    @Test
    fun `a key that was set separately for the other mode is not overwritten`() = onEdt {
        val privatePem = "-----BEGIN PRIVATE KEY-----\nMIIE\n-----END PRIVATE KEY-----"
        val publicPem = "-----BEGIN PUBLIC KEY-----\nMIIB\n-----END PUBLIC KEY-----"
        val form = form(jose.descriptor)
        form.controlChanged(JoseComboUtility.MODE, JoseComboUtility.MODE_WRAP)
        form.controlChanged(JoseComboUtility.SIGNING_KEY, privatePem)
        form.controlChanged(JoseComboUtility.MODE, JoseComboUtility.MODE_UNWRAP)
        assertEquals(privatePem, form.state.value(JoseComboUtility.VERIFICATION_KEY))
        form.controlChanged(JoseComboUtility.VERIFICATION_KEY, publicPem)
        assertEquals(privatePem, form.state.value(JoseComboUtility.SIGNING_KEY))
        form.controlChanged(JoseComboUtility.MODE, JoseComboUtility.MODE_WRAP)
        form.controlChanged(JoseComboUtility.ENCRYPTION_KEY, "separate-cek")
        form.controlChanged(JoseComboUtility.MODE, JoseComboUtility.MODE_UNWRAP)
        form.controlChanged(JoseComboUtility.DECRYPTION_KEY, "")
        form.controlChanged(JoseComboUtility.DECRYPTION_KEY, "typed-later")
        assertEquals("separate-cek", form.state.value(JoseComboUtility.ENCRYPTION_KEY))
    }

    @Test
    fun `a preset or example saved in one mode fills the keys of the other mode`() = onEdt {
        val form = form(jose.descriptor)
        form.setValues(mapOf(JoseComboUtility.MODE to JoseComboUtility.MODE_WRAP, JoseComboUtility.SIGNING_KEY to "s", JoseComboUtility.ENCRYPTION_KEY to "e"))
        assertEquals("s", form.state.value(JoseComboUtility.VERIFICATION_KEY))
        assertEquals("e", form.state.value(JoseComboUtility.DECRYPTION_KEY))
    }

    @Test
    fun `jwt build algorithm carries over to verify and back`() = onEdt {
        val registry = com.sk.cryptoutils.app.OperationRegistry.createDefault()
        val engine = com.sk.cryptoutils.app.ExecutionEngine(registry, 1)
        val tool = JwtTool(registry, engine)
        engine.close()
        val form = form(tool.descriptor)
        form.controlChanged(JwtTool.OPTION_MODE, JwtTool.MODE_BUILD)
        form.controlChanged(JwtTool.OPTION_ALGORITHM, "RS256")
        form.controlChanged(JwtTool.OPTION_MODE, JwtTool.MODE_VERIFY)
        assertEquals("RS256", form.state.value(JwtTool.OPTION_EXPECTED_ALGORITHM))
        form.controlChanged(JwtTool.OPTION_EXPECTED_ALGORITHM, JwtTool.ALGORITHM_HEADER)
        assertEquals("RS256", form.state.value(JwtTool.OPTION_ALGORITHM))
    }

    @Test
    fun `applying a preset to a tab in use keeps its mode, a fresh tab takes the preset mode`() {
        UtilityExecutor().use { executor ->
            val used = UtilityTab(1, jose, "JOSE", "eyJhbGciOiJIUzI1NiJ9.e30.x", emptyMap(), "UTF-8", LineEnding.LF)
            val fresh = UtilityTab(2, jose, "JOSE", "", emptyMap(), "UTF-8", LineEnding.LF)
            val saved = mapOf(JoseComboUtility.MODE to JoseComboUtility.MODE_WRAP, JoseComboUtility.SIGNING_KEY to "s")
            onEdt {
                val inUse = UtilityTabView(used, executor)
                inUse.presetTarget.applyFields(com.sk.devutils.app.PresetApplication(saved, null, null, null))
                assertEquals(JoseComboUtility.MODE_UNWRAP, inUse.optionForm.state.value(JoseComboUtility.MODE))
                assertEquals("s", inUse.optionForm.state.value(JoseComboUtility.VERIFICATION_KEY))
                inUse.close()
                val empty = UtilityTabView(fresh, executor)
                empty.presetTarget.applyFields(com.sk.devutils.app.PresetApplication(saved, null, null, null))
                assertEquals(JoseComboUtility.MODE_WRAP, empty.optionForm.state.value(JoseComboUtility.MODE))
                empty.close()
            }
        }
    }

    @Test
    fun `jose combo accepts an rsa key pasted without its pem header`() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val bare = Base64.getMimeEncoder().encodeToString(pair.private.encoded)
        val bod = """{"sub":"alice"}"""
        val options = mapOf(
            JoseComboUtility.MODE to JoseComboUtility.MODE_WRAP, JoseComboUtility.WRAP_OUTPUT to "JWE",
            JoseComboCodec.KEY_MANAGEMENT to "RSA-OAEP-256", JoseComboCodec.KEY_ENCRYPTION to "A256GCM",
            JoseComboUtility.ENCRYPTION_KEY to bare
        )
        val token = String(jose.run(request(bod, options)).output)
        assertEquals(4, token.count { it == '.' }, token)
        val unwrapped = jose.run(request(token, mapOf(JoseComboUtility.MODE to JoseComboUtility.MODE_UNWRAP, JoseComboUtility.DECRYPTION_KEY to bare)))
        assertTrue(String(unwrapped.output).contains("alice"), unwrapped.warnings.toString())
    }

    private fun request(text: String, options: Map<String, String>) =
        UtilityRequest(text.toByteArray(), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
}
