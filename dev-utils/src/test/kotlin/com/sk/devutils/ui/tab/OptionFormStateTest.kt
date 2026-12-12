package com.sk.devutils.ui.tab

import com.sk.devutils.util.jose.JoseComboUtility
import com.sk.devutils.util.generate.UlidTool
import com.sk.devutils.util.generate.OpenGraphTool
import com.sk.devutils.util.convert.MeasurementTool
import com.sk.devutils.util.convert.ChmodTool
import com.sk.devutils.util.inspect.KeystoreTool
import com.sk.devutils.util.generate.ParameterExportTool
import com.sk.devutils.util.format.JsonYamlTool
import com.sk.devutils.util.inspect.CertificateDecoderTool
import com.sk.devutils.util.inspect.JvmSecurityAuditTool
import com.sk.devutils.util.format.XmlFormatterTool
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.http.BasicAuthTool
import com.sk.devutils.util.network.IpCalculatorTool
import com.sk.devutils.util.version.SemanticVersionTool
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import javax.swing.JCheckBox
import javax.swing.JPasswordField
import javax.swing.SwingUtilities

class OptionFormStateTest {
    private val mode = UtilityOption.Choice("mode", "Mode", listOf("encode", "decode"), "encode")

    @Test
    fun certificateFormDefaultsToCertificatesAndSelectsOtherDocuments() {
        SwingUtilities.invokeAndWait {
            val tool = CertificateDecoderTool()
            val state = OptionFormState(tool.descriptor.options)
            val form = OptionFormBuilder.build(state, CertificateDecoderTool.ID)
            assertEquals(CertificateDecoderTool.CERTIFICATE, state.requestValues[CertificateDecoderTool.DOCUMENT_TYPE])
            form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CSR))
            assertEquals(CertificateDecoderTool.CSR, state.requestValues[CertificateDecoderTool.DOCUMENT_TYPE])
            form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CRL))
            assertEquals(CertificateDecoderTool.CRL, state.requestValues[CertificateDecoderTool.DOCUMENT_TYPE])
            form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.OCSP_RESPONSE))
            assertEquals(CertificateDecoderTool.OCSP_RESPONSE, state.requestValues[CertificateDecoderTool.DOCUMENT_TYPE])
            assertFalse(state.isVisible(CertificateDecoderTool.CRL_OUTPUT))
        }
    }

    @Test
    fun jvmAuditFormCanIncludeSupportedAlgorithms() {
        SwingUtilities.invokeAndWait {
            val tool = JvmSecurityAuditTool()
            val state = OptionFormState(tool.descriptor.options)
            val form = OptionFormBuilder.build(state, JvmSecurityAuditTool.ID)
            assertEquals("false", state.requestValues[JvmSecurityAuditTool.INCLUDE_SUPPORTED])
            form.setValues(mapOf(JvmSecurityAuditTool.INCLUDE_SUPPORTED to "true"))
            assertEquals("true", state.requestValues[JvmSecurityAuditTool.INCLUDE_SUPPORTED])
        }
    }

    @Test
    fun xmlFormShowsXPathOptionsOnlyWhenEvaluating() {
        SwingUtilities.invokeAndWait {
            val tool = XmlFormatterTool()
            val state = OptionFormState(tool.descriptor.options)
            val form = OptionFormBuilder.build(state, XmlFormatterTool.ID)
            assertFalse(state.isVisible(XmlFormatterTool.OPTION_XPATH))
            form.setValues(mapOf(XmlFormatterTool.OPTION_MODE to XmlFormatterTool.MODE_XPATH))
            assertTrue(state.isVisible(XmlFormatterTool.OPTION_XPATH))
            assertTrue(state.isVisible(XmlFormatterTool.OPTION_NAMESPACES))
            assertTrue(state.isVisible(XmlFormatterTool.OPTION_XPATH_RESULT))
            assertFalse(state.isVisible(XmlFormatterTool.OPTION_INDENT_STYLE))
            form.setValues(mapOf(XmlFormatterTool.OPTION_MODE to XmlFormatterTool.MODE_PATHS))
            assertFalse(state.isVisible(XmlFormatterTool.OPTION_XPATH))
        }
    }

    @Test
    fun jsonFormShowsQueryFieldForQueryButNotPathGeneration() {
        SwingUtilities.invokeAndWait {
            val tool = JsonFormatterTool()
            val state = OptionFormState(tool.descriptor.options)
            val form = OptionFormBuilder.build(state, JsonFormatterTool.ID)
            form.setValues(mapOf(JsonFormatterTool.OPTION_MODE to JsonFormatterTool.MODE_JSON_PATH))
            assertTrue(state.isVisible(JsonFormatterTool.OPTION_JSON_PATH))
            form.setValues(mapOf(JsonFormatterTool.OPTION_MODE to JsonFormatterTool.MODE_GENERATE_PATHS))
            assertFalse(state.isVisible(JsonFormatterTool.OPTION_JSON_PATH))
        }
    }

    @Test
    fun basicAuthCredentialsUseMaskedFields() {
        SwingUtilities.invokeAndWait {
            val utility = BasicAuthTool()
            val form = OptionFormBuilder.build(OptionFormState(utility.descriptor.options), BasicAuthTool.ID)
            assertTrue(form.componentFor(BasicAuthTool.USERNAME) is JPasswordField)
            assertTrue(form.componentFor(BasicAuthTool.PASSWORD) is JPasswordField)
        }
    }
    private val wrap = UtilityOption.Toggle("wrap", "Wrap", false)
    private val width = UtilityOption.IntRange("width", "Width", 1, 120, 76)
    private val key = UtilityOption.TextField("key", "Key", "", required = true)
    private val note = UtilityOption.TextField("note", "Note", "", required = false)
    private val charset = UtilityOption.Charset("charset", "Charset", "UTF-8")
    private val options = listOf(mode, wrap, width, key, note, charset)

    @Test
    fun semverFormShowsOptionsForSelectedAction() {
        SwingUtilities.invokeAndWait {
            val tool = SemanticVersionTool()
            val state = OptionFormState(tool.descriptor.options)
            val form = OptionFormBuilder.build(state, SemanticVersionTool.ID)
            assertFalse(state.isVisible(SemanticVersionTool.OTHER))
            assertFalse(state.isVisible(SemanticVersionTool.COMPONENT))
            form.setValues(mapOf(SemanticVersionTool.ACTION to SemanticVersionTool.COMPARE))
            assertTrue(state.isVisible(SemanticVersionTool.OTHER))
            form.setValues(mapOf(SemanticVersionTool.ACTION to SemanticVersionTool.INCREMENT))
            assertTrue(state.isVisible(SemanticVersionTool.COMPONENT))
            assertFalse(state.isVisible(SemanticVersionTool.OTHER))
        }
    }

    @Test
    fun openGraphFormRequiresCoreFieldsAndLoadsExample() {
        SwingUtilities.invokeAndWait {
            val tool = OpenGraphTool()
            val state = OptionFormState(tool.descriptor.options)
            val form = OptionFormBuilder.build(state, OpenGraphTool.ID)
            assertTrue(state.runBlocked)
            form.setValues(tool.descriptor.examples.single().options)
            assertFalse(state.runBlocked)
            assertEquals("https://example.com/", state.requestValues[OpenGraphTool.URL])
        }
    }

    @Test
    fun chmodFormSwitchesBetweenTextAndCheckboxes() {
        SwingUtilities.invokeAndWait {
            val utility = ChmodTool()
            val state = OptionFormState(utility.descriptor.options)
            val form = OptionFormBuilder.build(state, ChmodTool.ID)
            assertTrue(state.isVisible(ChmodTool.MODE))
            assertFalse(state.isVisible("ownerRead"))
            form.setValues(mapOf(ChmodTool.SOURCE to ChmodTool.CHECKBOXES))
            assertFalse(state.isVisible(ChmodTool.MODE))
            val checkbox = form.componentFor("ownerRead") as JCheckBox
            assertTrue(checkbox.isVisible)
            assertTrue(checkbox.isSelected)
            checkbox.doClick()
            assertEquals("false", state.requestValues["ownerRead"])
        }
    }

    @Test
    fun measurementFormShowsOnlyUnitsForSelectedDimension() {
        SwingUtilities.invokeAndWait {
            val utility = MeasurementTool()
            val state = OptionFormState(utility.descriptor.options)
            val form = OptionFormBuilder.build(state, MeasurementTool.ID)
            assertTrue(state.isVisible(MeasurementTool.FROM_TEMPERATURE))
            assertFalse(state.isVisible(MeasurementTool.FROM_LENGTH))
            form.setValues(mapOf(MeasurementTool.KIND to MeasurementTool.LENGTH))
            assertFalse(state.isVisible(MeasurementTool.TEMPERATURE_MODE))
            assertTrue(state.isVisible(MeasurementTool.FROM_LENGTH))
            assertTrue(form.componentFor(MeasurementTool.TO_LENGTH)!!.isVisible)
        }
    }

    @Test
    fun xmlMappingIsAvailableOnlyForXmlDirections() {
        SwingUtilities.invokeAndWait {
            val utility = JsonYamlTool()
            val state = OptionFormState(utility.descriptor.options)
            val form = OptionFormBuilder.build(state, JsonYamlTool.ID)
            assertFalse(state.isVisible(JsonYamlTool.XML_MAPPING))
            assertFalse(state.isVisible(JsonYamlTool.PRESERVE_XML_COMMENTS))
            assertFalse(state.isVisible(JsonYamlTool.PRESERVE_XML_CDATA))
            form.setValues(mapOf(JsonYamlTool.DIRECTION to "XML_TO_JSON", JsonYamlTool.XML_MAPPING to JsonYamlTool.CONVENTIONAL_XML))
            assertTrue(state.isVisible(JsonYamlTool.XML_MAPPING))
            assertEquals(JsonYamlTool.CONVENTIONAL_XML, state.values[JsonYamlTool.XML_MAPPING])
            assertTrue(state.isVisible(JsonYamlTool.PRESERVE_XML_COMMENTS))
            assertEquals("false", state.values[JsonYamlTool.PRESERVE_XML_COMMENTS])
            assertTrue(state.isVisible(JsonYamlTool.PRESERVE_XML_CDATA))
            assertEquals("false", state.values[JsonYamlTool.PRESERVE_XML_CDATA])
            form.setValues(mapOf(JsonYamlTool.DIRECTION to "JSON_TO_XML"))
            assertFalse(state.isVisible(JsonYamlTool.PRESERVE_XML_COMMENTS))
            assertFalse(state.isVisible(JsonYamlTool.PRESERVE_XML_CDATA))
            form.setValues(mapOf(JsonYamlTool.DIRECTION to "XML_TO_JSON", JsonYamlTool.XML_MAPPING to JsonYamlTool.TYPED_XML))
            assertFalse(state.isVisible(JsonYamlTool.PRESERVE_XML_COMMENTS))
            assertFalse(state.isVisible(JsonYamlTool.PRESERVE_XML_CDATA))
        }
    }

    @Test
    fun namedParameterOptionsFollowSelectedType() {
        SwingUtilities.invokeAndWait {
            val utility = ParameterExportTool()
            val state = OptionFormState(utility.descriptor.options)
            val form = OptionFormBuilder.build(state, ParameterExportTool.ID)
            assertTrue(state.isVisible(ParameterExportTool.GROUP))
            assertFalse(state.isVisible(ParameterExportTool.CURVE))
            form.setValues(mapOf(ParameterExportTool.KIND to ParameterExportTool.EC))
            assertFalse(state.isVisible(ParameterExportTool.GROUP))
            assertTrue(state.isVisible(ParameterExportTool.CURVE))
        }
    }

    @Test
    fun keystorePasswordIsMaskedAndExportOptionsFollowAction() {
        SwingUtilities.invokeAndWait {
            val utility = KeystoreTool()
            val state = OptionFormState(utility.descriptor.options)
            val form = OptionFormBuilder.build(state, KeystoreTool.ID)
            assertTrue(form.componentFor(KeystoreTool.PASSWORD) is JPasswordField)
            assertTrue(utility.descriptor.sensitiveInput)
            assertFalse(state.isVisible(KeystoreTool.ALIAS))
            assertTrue(state.isVisible(KeystoreTool.INCLUDE_KEY_INFO))
            assertFalse(state.isVisible(KeystoreTool.SOURCE_KEY_PASSWORD))
            form.setValues(mapOf(KeystoreTool.ACTION to KeystoreTool.LIST, KeystoreTool.INCLUDE_KEY_INFO to "true"))
            assertTrue(state.isVisible(KeystoreTool.SOURCE_KEY_PASSWORD))
            assertTrue(state.isVisible(KeystoreTool.SOURCE_KEY_PASSWORDS))
            assertTrue(form.componentFor(KeystoreTool.SOURCE_KEY_PASSWORD) is JPasswordField)
            form.setValues(mapOf(KeystoreTool.ACTION to KeystoreTool.INSPECT_BAGS))
            assertTrue(state.isVisible(KeystoreTool.INCLUDE_PEM))
            assertFalse(state.isVisible(KeystoreTool.SOURCE_KEY_PASSWORD))
            assertTrue(form.componentFor(KeystoreTool.PASSWORD) is JPasswordField)
            form.setValues(mapOf(KeystoreTool.ACTION to KeystoreTool.EXPORT))
            assertTrue(state.isVisible(KeystoreTool.ALIAS))
            assertFalse(state.isVisible(KeystoreTool.INCLUDE_PEM))
            form.setValues(mapOf(KeystoreTool.ACTION to KeystoreTool.MIGRATE, KeystoreTool.SCOPE to KeystoreTool.SINGLE))
            assertTrue(state.isVisible(KeystoreTool.ALIAS))
            assertTrue(form.componentFor(KeystoreTool.SOURCE_KEY_PASSWORD) is JPasswordField)
            assertTrue(form.componentFor(KeystoreTool.SOURCE_KEY_PASSWORDS) is JPasswordField)
            assertTrue(form.componentFor(KeystoreTool.DESTINATION_PASSWORD) is JPasswordField)
            assertTrue(form.componentFor(KeystoreTool.DESTINATION_KEY_PASSWORD) is JPasswordField)
            form.setValues(mapOf(KeystoreTool.ACTION to KeystoreTool.EXTRACT_PRIVATE))
            assertTrue(state.isVisible(KeystoreTool.ALIAS))
            assertTrue(state.isVisible(KeystoreTool.CONFIRM_EXTRACT))
            assertTrue(form.componentFor(KeystoreTool.SOURCE_KEY_PASSWORD) is JPasswordField)
            assertTrue(form.componentFor(KeystoreTool.EXTRACT_PASSWORD) is JPasswordField)
            assertTrue(form.componentFor(KeystoreTool.REPEAT_EXTRACT_PASSWORD) is JPasswordField)
            assertFalse(state.isVisible(KeystoreTool.SOURCE_KEY_PASSWORDS))
            form.setValues(mapOf(KeystoreTool.ACTION to KeystoreTool.CREATE_BUNDLE))
            assertTrue(state.isVisible(KeystoreTool.BUNDLE_CHAIN))
            assertTrue(state.isVisible(KeystoreTool.CONFIRM_BUNDLE))
            assertFalse(state.isVisible(KeystoreTool.PASSWORD))
            assertTrue(form.componentFor(KeystoreTool.BUNDLE_INPUT_PASSWORD) is JPasswordField)
            assertTrue(form.componentFor(KeystoreTool.BUNDLE_PASSWORD) is JPasswordField)
            assertTrue(form.componentFor(KeystoreTool.REPEAT_BUNDLE_PASSWORD) is JPasswordField)
        }
    }

    @Test
    fun keystoreManagementRequiresVisibleConfirmationAndMasksPasswords() {
        SwingUtilities.invokeAndWait {
            val utility = KeystoreTool()
            val state = OptionFormState(utility.descriptor.options)
            val form = OptionFormBuilder.build(state, KeystoreTool.ID)
            form.setValues(mapOf(KeystoreTool.ACTION to KeystoreTool.RENAME))
            assertTrue(state.isVisible(KeystoreTool.ALIAS))
            assertTrue(state.isVisible(KeystoreTool.NEW_ALIAS))
            assertTrue(state.isVisible(KeystoreTool.CONFIRM_CHANGE))
            assertTrue(form.componentFor(KeystoreTool.SOURCE_KEY_PASSWORD) is JPasswordField)
            assertTrue(form.componentFor(KeystoreTool.SOURCE_KEY_PASSWORDS) is JPasswordField)
            form.setValues(mapOf(KeystoreTool.ACTION to KeystoreTool.DELETE))
            assertFalse(state.isVisible(KeystoreTool.NEW_ALIAS))
            assertTrue(state.isVisible(KeystoreTool.CONFIRM_CHANGE))
            form.setValues(mapOf(KeystoreTool.ACTION to KeystoreTool.CHANGE_STORE_PASSWORD))
            assertFalse(state.isVisible(KeystoreTool.ALIAS))
            assertTrue(state.isVisible(KeystoreTool.NEW_PASSWORD))
            assertTrue(state.isVisible(KeystoreTool.REPEAT_PASSWORD))
            assertTrue(form.componentFor(KeystoreTool.NEW_PASSWORD) is JPasswordField)
            assertTrue(form.componentFor(KeystoreTool.REPEAT_PASSWORD) is JPasswordField)
            form.setValues(mapOf(KeystoreTool.ACTION to KeystoreTool.CHANGE_KEY_PASSWORD))
            assertTrue(state.isVisible(KeystoreTool.ALIAS))
            assertTrue(state.isVisible(KeystoreTool.CONFIRM_CHANGE))
            form.setValues(mapOf(KeystoreTool.ACTION to KeystoreTool.IMPORT_PASSWORD))
            assertTrue(state.isVisible(KeystoreTool.IMPORT_VALUE))
            assertTrue(state.isVisible(KeystoreTool.REPEAT_IMPORT_VALUE))
            assertTrue(form.componentFor(KeystoreTool.IMPORT_VALUE) is JPasswordField)
            assertTrue(form.componentFor(KeystoreTool.REPEAT_IMPORT_VALUE) is JPasswordField)
        }
    }

    @Test
    fun ulidCountOptionRejectsInvalidInputAndAcceptsValidInput() {
        SwingUtilities.invokeAndWait {
            val utility = UlidTool()
            val state = OptionFormState(utility.descriptor.options)
            val form = OptionFormBuilder.build(state, UlidTool.ID)
            form.setValues(mapOf(UlidTool.COUNT to "1001"))
            assertTrue(state.runBlocked)
            form.setValues(mapOf(UlidTool.COUNT to "3"))
            assertFalse(state.runBlocked)
            assertEquals("3", state.requestValues[UlidTool.COUNT])
        }
    }

    @Test
    fun nestedJoseContentTypeCheckboxUpdatesTheForm() {
        SwingUtilities.invokeAndWait {
            val utility = JoseComboUtility()
            val state = OptionFormState(utility.descriptor.options, mapOf(
                JoseComboUtility.MODE to JoseComboUtility.MODE_WRAP,
                JoseComboUtility.WRAP_OUTPUT to "BOTH"
            ))
            val form = OptionFormBuilder.build(state, JoseComboUtility.ID)
            val checkbox = form.componentFor(JoseComboUtility.INCLUDE_CONTENT_TYPE) as JCheckBox
            assertTrue(state.isVisible(JoseComboUtility.INCLUDE_CONTENT_TYPE))
            assertFalse(checkbox.isSelected)
            checkbox.doClick()
            assertEquals("true", state.requestValues[JoseComboUtility.INCLUDE_CONTENT_TYPE])
        }
    }

    @Test
    fun ipCalculatorShowsFamilyOnlyForConversion() {
        SwingUtilities.invokeAndWait {
            val utility = IpCalculatorTool()
            val state = OptionFormState(utility.descriptor.options)
            val form = OptionFormBuilder.build(state, IpCalculatorTool.ID)
            assertFalse(state.isVisible(IpCalculatorTool.FAMILY))
            form.setValues(mapOf(IpCalculatorTool.ACTION to IpCalculatorTool.CONVERT))
            assertTrue(state.isVisible(IpCalculatorTool.FAMILY))
            assertTrue(form.componentFor(IpCalculatorTool.FAMILY)!!.isVisible)
        }
    }

    @Test
    fun defaultsAndStoredValuesResolveForEveryDeclaredOption() {
        assertEquals(
            mapOf("mode" to "encode", "wrap" to "false", "width" to "76", "key" to "", "note" to "", "charset" to "UTF-8"),
            OptionValidator.defaults(options)
        )
        val resolved = OptionValidator.resolve(options, mapOf("width" to "40", "unknown" to "x"))
        assertEquals("40", resolved["width"])
        assertEquals("encode", resolved["mode"])
        assertFalse("unknown" in resolved)
    }

    @Test
    fun eachControlKindRejectsInvalidValuesWithAllowedValues() {
        val choice = assertNotNull(OptionValidator.check(mode, "compress"))
        assertEquals("mode", choice.optionKey)
        assertEquals(listOf("encode", "decode"), choice.allowedValues)
        assertNotNull(OptionValidator.check(wrap, "yes"))
        assertNotNull(OptionValidator.check(width, "0"))
        assertNotNull(OptionValidator.check(width, "121"))
        assertNotNull(OptionValidator.check(width, "abc"))
        assertEquals(1, OptionValidator.check(width, "abc")?.allowedValues?.size)
        assertNotNull(OptionValidator.check(key, "  "))
        assertNotNull(OptionValidator.check(charset, "no-such-charset"))
        assertNotNull(OptionValidator.check(charset, "bad name!"))
        assertNull(OptionValidator.check(mode, "decode"))
        assertNull(OptionValidator.check(wrap, "true"))
        assertNull(OptionValidator.check(width, "120"))
        assertNull(OptionValidator.check(key, "secret"))
        assertNull(OptionValidator.check(note, ""))
        assertNull(OptionValidator.check(charset, "ISO-8859-1"))
    }

    @Test
    fun runIsBlockedWhileAnyControlIsInvalidAndEnabledOnceCorrected() {
        val state = OptionFormState(options)
        assertTrue(state.runBlocked)
        assertEquals(listOf("key"), state.blockingFindings().map { it.optionKey })
        assertTrue(state.update("key", "secret"))
        assertFalse(state.runBlocked)
        state.update("width", "500")
        state.update("charset", "nope")
        assertTrue(state.runBlocked)
        assertEquals(listOf("width", "charset"), state.blockingFindings().map { it.optionKey })
        state.update("width", "80")
        state.update("charset", "UTF-16")
        assertFalse(state.runBlocked)
        assertNull(state.findingFor("width"))
        assertEquals("80", state.values["width"])
    }

    @Test
    fun utilityFindingsApplyOnlyToTheCurrentGeneration() {
        val state = OptionFormState(options, mapOf("key" to "secret"))
        val stale = state.beginValidation()
        val current = state.beginValidation()
        val finding = UtilityFinding("key", "The key is too short", emptyList(), null)
        assertFalse(state.applyUtilityFindings(stale, listOf(finding)))
        assertFalse(state.runBlocked)
        assertTrue(state.applyUtilityFindings(current, listOf(finding)))
        assertTrue(state.runBlocked)
        assertEquals(finding, state.findingFor("key"))
        state.update("key", "a much longer secret")
        assertFalse(state.runBlocked)
    }

    @Test
    fun findingsForUndeclaredKeysAreReportedWithoutBlocking() {
        val state = OptionFormState(options, mapOf("key" to "secret"))
        val generation = state.beginValidation()
        val other = UtilityFinding("salt", "Salt is missing", emptyList(), null)
        val input = UtilityFinding(null, "Input is empty", emptyList(), null)
        state.applyUtilityFindings(generation, listOf(other, input))
        assertFalse(state.runBlocked)
        assertEquals(listOf(other), state.generalFindings)
    }

    @Test
    fun multiChoiceAcceptsListedSubsetsAndRejectsUnknownEntries() {
        val algorithms = UtilityOption.MultiChoice("algorithms", "Algorithms", listOf("MD5", "SHA-1", "SHA-256"), listOf("SHA-256", "MD5"))
        assertEquals("MD5,SHA-256", OptionValidator.defaultValue(algorithms))
        assertNull(OptionValidator.check(algorithms, "SHA-256, md5"))
        assertNull(OptionValidator.check(algorithms, ""))
        assertNull(OptionValidator.check(algorithms, null))
        val unknown = assertNotNull(OptionValidator.check(algorithms, "SHA-256,WHIRLPOOL"))
        assertEquals("algorithms", unknown.optionKey)
        assertEquals(listOf("MD5", "SHA-1", "SHA-256"), unknown.allowedValues)
        assertTrue("WHIRLPOOL" in unknown.reason)
        assertEquals(
            "MD5,SHA-256",
            OptionValidator.resolve(listOf(algorithms), mapOf("algorithms" to " sha-256 ,MD5,,SHA-256"))["algorithms"]
        )
        assertEquals("SHA-1,BAD", OptionValidator.resolve(listOf(algorithms), mapOf("algorithms" to "SHA-1,BAD"))["algorithms"])
        val state = OptionFormState(listOf(algorithms))
        assertFalse(state.runBlocked)
        state.update("algorithms", "SHA-1,nope")
        assertEquals(listOf("algorithms"), state.blockingFindings().map { it.optionKey })
    }

    @Test
    fun hiddenControllerHidesTheOptionsItControls() {
        val state = OptionFormState(chain, mapOf("a" to "X", "b" to "true", "c" to "99", "free" to "text"))
        assertEquals(setOf("a", "b", "c"), state.visibleKeys())
        assertEquals(listOf("c"), state.blockingFindings().map { it.optionKey })
        state.update("a", "Y")
        assertEquals(setOf("a", "free"), state.visibleKeys())
        assertFalse(state.isVisible("c"))
        assertFalse(state.runBlocked)
        assertNotNull(state.findingFor("c"))
        assertEquals("true", state.value("b"))
        assertEquals("99", state.value("c"))
        assertEquals("true", state.requestValues["b"])
        assertEquals("5", state.requestValues["c"])
        state.update("a", "X")
        assertEquals(setOf("a", "b", "c"), state.visibleKeys())
        assertTrue(state.runBlocked)
        assertEquals("99", state.requestValues["c"])
    }

    @Test
    fun aNegatedReferenceToAHiddenOptionTreatsItAsUnset() {
        val state = OptionFormState(chain, mapOf("a" to "X", "b" to "true"))
        assertFalse(state.isVisible("free"))
        state.update("a", "Y")
        assertTrue(state.isVisible("free"))
        state.update("a", "X")
        state.update("b", "false")
        assertTrue(state.isVisible("free"))
    }

    @Test
    fun mutuallyReferencingOptionsResolveWithoutLooping() {
        val p = UtilityOption.Toggle("p", "P", true, OptionCondition.IsTrue("q"))
        val q = UtilityOption.Toggle("q", "Q", true, OptionCondition.IsTrue("p"))
        assertEquals(setOf("p", "q"), OptionValidator.visibleKeys(listOf(p, q), mapOf("p" to "true", "q" to "true")))
        assertEquals(emptySet<String>(), OptionValidator.visibleKeys(listOf(p, q), mapOf("p" to "false", "q" to "false")))
    }

    @Test
    fun utilityFindingsForHiddenOptionsDoNotBlock() {
        val state = OptionFormState(chain, mapOf("a" to "Y", "free" to "text"))
        val finding = UtilityFinding("b", "Not supported here", emptyList(), null)
        state.applyUtilityFindings(state.beginValidation(), listOf(finding))
        assertEquals(finding, state.findingFor("b"))
        assertFalse(state.runBlocked)
        state.update("a", "X")
        assertEquals(listOf(finding), state.blockingFindings())
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: dev-utils-polish, Property 7: Hidden options never block (Validates: Requirements 11.2, 11.3)")
    fun hiddenOptionsNeverBlockAndKeepTheirValues(): Unit = runBlocking {
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), initialValues, controllerChanges) { initial, changes ->
            val state = OptionFormState(chain, initial)
            val stored = state.values
            for ((key, value) in changes) {
                state.update(key, value)
                val visible = state.visibleKeys()
                val blocking = state.blockingFindings().map { it.optionKey }
                assertEquals(chain.filter { it.key in visible && state.findingFor(it.key) != null }.map { it.key }, blocking)
                assertEquals(blocking.isNotEmpty(), state.runBlocked)
                chain.filter { it.key !in CONTROLLERS }.forEach { assertEquals(stored[it.key], state.value(it.key), it.key) }
            }
            CONTROLLERS.forEach { state.update(it, stored.getValue(it)) }
            assertEquals(stored, state.values)
            assertEquals(OptionFormState(chain, initial).visibleKeys(), state.visibleKeys())
        }
    }

    @Test
    fun replaceAllRestoresValuesAndRevalidates() {
        val state = OptionFormState(options, mapOf("key" to "secret"))
        state.replaceAll(mapOf("mode" to "decode", "width" to "999"))
        assertEquals("decode", state.values["mode"])
        assertTrue(state.runBlocked)
        assertEquals(setOf("width", "key"), state.blockingFindings().mapNotNull { it.optionKey }.toSet())
        assertFalse(state.update("missing", "x"))
    }

    private companion object {
        const val SEED = 87L
        const val ITERATIONS = 200
        val CONTROLLERS = listOf("a", "b")

        val chain = listOf(
            UtilityOption.Choice("a", "A", listOf("X", "Y"), "Y"),
            UtilityOption.Toggle("b", "B", false, OptionCondition.Equals("a", "X")),
            UtilityOption.IntRange("c", "C", 1, 10, 5, OptionCondition.IsTrue("b")),
            UtilityOption.TextField("free", "Free", "", required = true, visibleWhen = OptionCondition.Not(OptionCondition.IsTrue("b")))
        )

        val initialValues: Arb<Map<String, String>> = Arb.bind(
            Arb.element("X", "Y", "Z"),
            Arb.element("true", "false", "maybe"),
            Arb.element("1", "5", "10", "0", "99", "x"),
            Arb.element("", "text")
        ) { a, b, c, free -> mapOf("a" to a, "b" to b, "c" to c, "free" to free) }

        val controllerChanges: Arb<List<Pair<String, String>>> = Arb.list(
            Arb.bind(Arb.element(CONTROLLERS), Arb.element("X", "Y", "true", "false")) { key, value -> key to value },
            0..8
        )
    }
}
