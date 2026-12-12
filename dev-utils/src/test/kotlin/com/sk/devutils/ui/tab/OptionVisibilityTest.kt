package com.sk.devutils.ui.tab

import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.inspect.CertificateDecoderTool
import javax.swing.JComboBox
import javax.swing.JCheckBox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeAll

class OptionVisibilityTest {
    private val mode = UtilityOption.Choice("mode", "Mode", listOf("encode", "decode"), "encode")
    private val width = UtilityOption.IntRange("width", "Width", 1, 120, 76, OptionCondition.Equals("mode", "decode"))
    private val wrap = UtilityOption.Toggle("wrap", "Wrap", false)
    private val columns = UtilityOption.IntRange("columns", "Columns", 1, 200, 80, OptionCondition.IsTrue("wrap"))
    private val quality = UtilityOption.IntRange(
        "quality",
        "Quality",
        1,
        100,
        85,
        OptionCondition.Equals(OptionCondition.INPUT_FORMAT, "JPG", "JPEG")
    )
    private val options = listOf(mode, width, wrap, columns, quality)

    @Test
    fun visibilityUsesDefaultsAndFollowsValueChanges() {
        val state = OptionFormState(options)
        assertTrue(state.isVisible("mode"))
        assertFalse(state.isVisible("width"))
        assertFalse(state.isVisible("columns"))
        assertFalse(state.isVisible("missing"))
        assertTrue(state.update("mode", "decode"))
        assertTrue(state.isVisible("width"))
        state.update("wrap", "true")
        assertEquals(setOf("mode", "width", "wrap", "columns"), state.visibleKeys())
        assertTrue(OptionFormState(options, mapOf("wrap" to "true")).isVisible("columns"))
    }

    @Test
    fun hiddenInvalidOptionsKeepTheirValueWithoutBlockingRun() {
        val state = OptionFormState(options, mapOf("width" to "999", "columns" to "40"))
        assertEquals("999", state.value("width"))
        assertNotNull(state.findingFor("width"))
        assertTrue(state.blockingFindings().isEmpty())
        assertFalse(state.runBlocked)
        assertEquals("76", state.requestValues["width"])
        assertEquals("40", state.requestValues["columns"])
        assertEquals("999", state.values["width"])
        state.update("mode", "decode")
        assertEquals(listOf("width"), state.blockingFindings().map { it.optionKey })
        assertTrue(state.runBlocked)
        assertEquals("999", state.requestValues["width"])
        state.update("mode", "encode")
        assertFalse(state.runBlocked)
        assertEquals("999", state.value("width"))
    }

    @Test
    fun derivedValuesDriveVisibilityButStayOutOfOptionValues() {
        val state = OptionFormState(options)
        assertFalse(state.isVisible("quality"))
        val before = state.validationGeneration
        assertTrue(state.setDerived(mapOf(OptionCondition.INPUT_FORMAT to "JPG")))
        assertTrue(state.validationGeneration > before)
        assertTrue(state.isVisible("quality"))
        assertEquals("JPG", state.visibilityContext[OptionCondition.INPUT_FORMAT])
        assertEquals(mapOf(OptionCondition.INPUT_FORMAT to "JPG"), state.derived)
        assertFalse(OptionCondition.INPUT_FORMAT in state.values)
        assertFalse(OptionCondition.INPUT_FORMAT in state.requestValues)
        assertFalse(state.setDerived(mapOf(OptionCondition.INPUT_FORMAT to "JPG")))
        state.setDerived(mapOf(OptionCondition.INPUT_FORMAT to "PNG", "mode" to "decode"))
        assertFalse(state.isVisible("quality"))
        assertEquals("encode", state.visibilityContext["mode"])
        state.setDerived(emptyMap())
        assertFalse(state.isVisible("quality"))
    }

    @Test
    fun requestValuesForPipelinesReplaceHiddenInvalidValuesWithDefaults() {
        val sent = OptionValidator.requestValues(options, mapOf("quality" to "0", "columns" to "7"))
        assertEquals("85", sent["quality"])
        assertEquals("7", sent["columns"])
        val jpeg = OptionValidator.requestValues(options, mapOf("quality" to "0"), mapOf(OptionCondition.INPUT_FORMAT to "JPEG"))
        assertEquals("0", jpeg["quality"])
        assertEquals(options.map { it.key }.toSet(), jpeg.keys)
    }

    @Test
    fun formHidesRowsAndShowsThemWhenTheControllingOptionChanges() {
        val form = OptionFormBuilder.build(OptionFormState(options))
        form.setValues(mapOf("width" to "999"))
        assertRow(form, "mode", shown = true)
        assertRow(form, "width", shown = false)
        assertFalse(assertNotNull(form.errorLabelFor("width")).isVisible)
        assertRow(form, "columns", shown = false)
        assertRow(form, "quality", shown = false)

        @Suppress("UNCHECKED_CAST")
        val modeBox = form.componentFor("mode") as JComboBox<String>
        modeBox.selectedItem = "decode"
        assertRow(form, "width", shown = true)
        assertTrue(assertNotNull(form.errorLabelFor("width")).isVisible)
        assertTrue(form.state.runBlocked)

        (form.componentFor("wrap") as JCheckBox).isSelected = true
        assertRow(form, "columns", shown = true)
        assertEquals("999", form.state.value("width"))

        modeBox.selectedItem = "encode"
        assertRow(form, "width", shown = false)
        assertFalse(assertNotNull(form.errorLabelFor("width")).isVisible)
        assertFalse(form.state.runBlocked)
        assertEquals("999", form.state.value("width"))

        assertTrue(form.setDerived(mapOf(OptionCondition.INPUT_FORMAT to "JPEG")))
        assertRow(form, "quality", shown = true)
        assertFalse(form.setDerived(mapOf(OptionCondition.INPUT_FORMAT to "JPEG")))
        assertTrue(form.setDerived(emptyMap()))
        assertRow(form, "quality", shown = false)
    }

    @Test
    fun pkcs7CrlOutputAppearsOnlyForItsDocumentType() {
        val form = OptionFormBuilder.build(OptionFormState(CertificateDecoderTool().descriptor.options))
        assertRow(form, CertificateDecoderTool.PKCS7_CRL_OUTPUT, shown = false)
        form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.PKCS7_CRLS))
        assertRow(form, CertificateDecoderTool.PKCS7_CRL_OUTPUT, shown = true)
        assertRow(form, CertificateDecoderTool.OUTPUT, shown = false)
        form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CRL))
        assertRow(form, CertificateDecoderTool.PKCS7_CRL_OUTPUT, shown = false)
        assertRow(form, CertificateDecoderTool.CRL_OUTPUT, shown = true)
        assertRow(form, CertificateDecoderTool.CRL_CERTIFICATES, shown = false)
        form.setValues(mapOf(
            CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CRL,
            CertificateDecoderTool.CRL_OUTPUT to CertificateDecoderTool.PKCS7_PEM
        ))
        assertRow(form, CertificateDecoderTool.CRL_CERTIFICATES, shown = true)
        form.setValues(mapOf(
            CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CRL,
            CertificateDecoderTool.CRL_OUTPUT to CertificateDecoderTool.HASH_DIRECTORY_ZIP
        ))
        assertRow(form, CertificateDecoderTool.CRL_CERTIFICATES, shown = true)
    }

    @Test
    fun csrSigningShowsProtectedKeyAndExplicitConfirmation() {
        val form = OptionFormBuilder.build(OptionFormState(CertificateDecoderTool().descriptor.options))
        assertRow(form, CertificateDecoderTool.CA_PRIVATE_KEY, shown = false)
        form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.SIGN_CSR))
        assertRow(form, CertificateDecoderTool.CA_PRIVATE_KEY, shown = true)
        assertTrue(form.componentFor(CertificateDecoderTool.CA_PRIVATE_KEY) is SecretBlockField)
        assertRow(form, CertificateDecoderTool.CA_KEY_PASSWORD, shown = true)
        assertRow(form, CertificateDecoderTool.CONFIRM_SIGN, shown = true)
        assertFalse((form.componentFor(CertificateDecoderTool.CONFIRM_SIGN) as JCheckBox).isSelected)
        assertRow(form, CertificateDecoderTool.OUTPUT, shown = false)
    }

    @Test
    fun ocspQueryShowsOptionsOnlyForExplicitQuery() {
        val form = OptionFormBuilder.build(OptionFormState(CertificateDecoderTool().descriptor.options))
        val keys = listOf(CertificateDecoderTool.OCSP_ISSUER, CertificateDecoderTool.OCSP_URL,
            CertificateDecoderTool.OCSP_VERIFY_ISSUER, CertificateDecoderTool.OCSP_CONFIRM)
        keys.forEach { assertRow(form, it, shown = false) }
        form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.OCSP_QUERY))
        keys.forEach { assertRow(form, it, shown = true) }
        assertFalse((form.componentFor(CertificateDecoderTool.OCSP_CONFIRM) as JCheckBox).isSelected)
        assertFalse((form.componentFor(CertificateDecoderTool.OCSP_VERIFY_ISSUER) as JCheckBox).isSelected)
        assertRow(form, CertificateDecoderTool.OCSP_ALLOW_DELEGATED, shown = false)
        form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.OCSP_QUERY,
            CertificateDecoderTool.OCSP_VERIFY_ISSUER to "true"))
        assertRow(form, CertificateDecoderTool.OCSP_ALLOW_DELEGATED, shown = true)
        assertFalse((form.componentFor(CertificateDecoderTool.OCSP_ALLOW_DELEGATED) as JCheckBox).isSelected)
        assertRow(form, CertificateDecoderTool.OUTPUT, shown = false)
    }

    @Test
    fun sniffedInputFormatNamesJpegAsJpg() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertEquals("JPG", ImageInputPreview.sniffedFormat(jpeg))
        assertEquals(null, ImageInputPreview.sniffedFormat("plain text".toByteArray()))
    }

    private fun assertRow(form: OptionForm, key: String, shown: Boolean) {
        assertEquals(shown, assertNotNull(form.labelFor(key)).isVisible, "label $key")
        assertEquals(shown, assertNotNull(form.componentFor(key)).isVisible, "component $key")
        if (!shown) assertFalse(assertNotNull(form.errorLabelFor(key)).isVisible, "error $key")
    }

    companion object {
        @JvmStatic
        @BeforeAll
        fun useHeadlessToolkit() {
            if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        }
    }
}
