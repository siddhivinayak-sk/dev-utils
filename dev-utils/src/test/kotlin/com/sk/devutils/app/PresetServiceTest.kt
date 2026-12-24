package com.sk.devutils.app

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetLoad
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.PresetStore
import com.sk.devutils.persist.SessionSchema
import com.sk.devutils.persist.SettableClock
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.persist.TabContent
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.ui.tab.OptionValidator
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.CatalogConsolidation
import com.sk.devutils.util.convert.QrGeneratorTool
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.inspect.KeystoreTool
import com.sk.devutils.util.security.JwtInspectorTool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SecretOptions
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PresetServiceTest {

    private class FakeUtility(override val descriptor: UtilityDescriptor) : Utility {
        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    private class FakeTarget(
        override val descriptor: UtilityDescriptor,
        var fields: PresetFields,
        override var titleRenamed: Boolean = false
    ) : PresetTarget {
        var appliedPreset: UUID? = null
        var appliedOnEventThread = false
        val applications = ArrayList<PresetApplication>()

        override fun readFields(): PresetFields = fields

        override fun applyFields(application: PresetApplication) {
            appliedOnEventThread = SwingUtilities.isEventDispatchThread()
            applications += application
            fields = PresetFields(
                options = application.options,
                inputText = application.inputText ?: fields.inputText,
                secondaryText = if (fields.secondaryText == null) null else application.secondaryText ?: fields.secondaryText,
                charset = application.charset ?: fields.charset
            )
        }

        override fun presetApplied(presetId: UUID) {
            appliedPreset = presetId
        }
    }

    @Test
    fun captureSplitsSecretOptionsFromPlainOptions() = withService { service, _ ->
        val target = signerTarget(options = mapOf("mode" to "VERIFY", "key" to KEY_SECRET, "kid" to "k-1"))

        val capture = service.capture(target)

        assertEquals("signer", capture.utilityId)
        assertEquals(mapOf("mode" to "VERIFY", "expires" to "3600", "kid" to "k-1"), capture.options)
        assertEquals(mapOf("key" to KEY_SECRET), capture.secrets)
        assertEquals(INPUT, capture.inputText)
        assertNull(capture.secondaryText)
        assertEquals("UTF-8", capture.charset)
        assertFalse(capture.toString().contains(KEY_SECRET))
    }

    @Test
    fun oneShotConfirmationIsNeitherCapturedNorAppliedFromAPreset() = withService { service, _ ->
        val descriptor = KeystoreTool().descriptor
        val options = mapOf(KeystoreTool.ACTION to KeystoreTool.DELETE, KeystoreTool.CONFIRM_CHANGE to "true")
        val target = FakeTarget(descriptor, PresetFields(options, "", null, "UTF-8"))
        val capture = service.capture(target)
        assertFalse(KeystoreTool.CONFIRM_CHANGE in capture.options)
        assertFalse(KeystoreTool.CONFIRM_CHANGE in capture.secrets)
        val preset = preset(utilityId = descriptor.id, options = options)
        val report = service.apply(PresetLoad(preset, PresetSecrets.None), target)
        assertEquals("false", target.fields.options[KeystoreTool.CONFIRM_CHANGE])
        assertTrue(report.skipped.any { it.key == KeystoreTool.CONFIRM_CHANGE })
    }

    @Test
    fun sensitiveInputMovesIntoSecretsAndFollowsIncludeInput() = withService { service, _ ->
        val target = FakeTarget(hasher, PresetFields(mapOf("algorithm" to "BCRYPT"), PASSWORD, null, "UTF-8"))

        val capture = service.capture(target)
        val withInput = service.newPreset(capture, " Login ", " ", includeInput = true)
        val withoutInput = service.newPreset(capture, "Login", null, includeInput = false)

        assertNull(capture.inputText)
        assertEquals(mapOf(SecretOptions.INPUT_ROLE to PASSWORD), capture.secrets)
        assertEquals("Login", withInput.key)
        assertNull(withInput.description)
        assertEquals(mapOf(SecretOptions.INPUT_ROLE to PASSWORD), withInput.secrets)
        assertNull(withInput.inputText)
        assertTrue(withoutInput.secrets.isEmpty())
        assertEquals(mapOf("algorithm" to "BCRYPT"), withoutInput.options)
    }

    @Test
    fun savedPresetAppliesToAFreshTabAndRecordsTheLastUse() = withService { service, clock ->
        val source = signerTarget(options = mapOf("mode" to "VERIFY", "key" to KEY_SECRET, "expires" to "60"))
        val preset = service.newPreset(service.capture(source), "Staging", "gateway", includeInput = true)
        assertIs<PresetSaved>(service.save(preset).get(WAIT, TimeUnit.SECONDS))
        val load = assertNotNull(service.find("signer", "STAGING").get(WAIT, TimeUnit.SECONDS))
        clock.now = USED_AT
        val target = signerTarget(options = emptyMap(), input = "", charset = "ISO-8859-1")

        val report = service.apply(load, target)

        assertEquals(source.fields, target.fields)
        assertEquals(preset.id, target.appliedPreset)
        assertEquals("Signer: Staging", report.title)
        assertTrue(report.skipped.isEmpty())
        assertTrue(report.notices.isEmpty())
        assertFalse(report.secretsLocked)
        assertNull(report.replacedUtilityId)
        assertFalse(service.isModified(load.preset, target))
        val touched = service.load(preset.id).get(WAIT, TimeUnit.SECONDS)
        assertEquals(USED_AT, touched?.preset?.lastUsedAt)
    }

    @Test
    fun applyUsesDefaultsForUnknownAndInvalidValuesAndNamesThem() = withService { service, _ ->
        val preset = preset(
            utilityId = "signer",
            options = mapOf("mode" to "ENCRYPT", "expires" to "999999", "gone" to "x", "kid" to "k-2")
        )
        val target = signerTarget(options = mapOf("mode" to "VERIFY", "expires" to "10"))

        val report = service.apply(PresetLoad(preset, PresetSecrets.None), target)

        assertEquals(mapOf("mode" to "SIGN", "expires" to "3600", "key" to "", "kid" to "k-2"), target.fields.options)
        assertEquals(
            listOf(
                SkippedOption("mode", "Mode", SkipReason.INVALID_VALUE, "ENCRYPT"),
                SkippedOption("expires", "Expires in", SkipReason.INVALID_VALUE, "999999"),
                SkippedOption("gone", "gone", SkipReason.UNKNOWN_OPTION, "x")
            ),
            report.skipped
        )
        val notice = report.notices.single()
        listOf("Mode", "Expires in", "gone").forEach { assertTrue(notice.contains(it), notice) }
        assertFalse(service.isModified(preset, target))
    }

    @Test
    fun applyNamesEverySkippedOptionKindAndUsesTheirDefaults() = withService { service, _ ->
        val revealed = mapOf("key" to KEY_SECRET, "oldKey" to OLD_SECRET)
        val preset = preset(
            utilityId = "rich",
            options = linkedMapOf(
                "mode" to "ENCRYPT",
                "expires" to "abc",
                "claims" to "iss,bogus",
                "scopes" to "WRITE,read",
                "compact" to "yes",
                "charset" to "NOPE-9",
                "removed" to "x",
                "kid" to "k-9"
            )
        )
        val target = FakeTarget(rich, PresetFields(OptionValidator.resolve(rich.options, mapOf("mode" to "VERIFY")), "", null, "UTF-8"))

        val report = service.apply(PresetLoad(preset.copy(secrets = revealed), PresetSecrets.Revealed(revealed)), target)

        assertEquals(
            mapOf(
                "mode" to "SIGN",
                "expires" to "3600",
                "claims" to "iss",
                "scopes" to "read,write",
                "compact" to "false",
                "charset" to "UTF-8",
                "key" to KEY_SECRET,
                "kid" to "k-9"
            ),
            target.fields.options
        )
        assertEquals(
            listOf(
                SkippedOption("mode", "Mode", SkipReason.INVALID_VALUE, "ENCRYPT"),
                SkippedOption("expires", "Expires in", SkipReason.INVALID_VALUE, "abc"),
                SkippedOption("claims", "Claims", SkipReason.INVALID_VALUE, "iss,bogus"),
                SkippedOption("compact", "Compact", SkipReason.INVALID_VALUE, "yes"),
                SkippedOption("charset", "Charset", SkipReason.INVALID_VALUE, "NOPE-9"),
                SkippedOption("removed", "removed", SkipReason.UNKNOWN_OPTION, "x"),
                SkippedOption("oldKey", "oldKey", SkipReason.UNKNOWN_OPTION, null)
            ),
            report.skipped
        )
        val expected = Messages.text("preset.apply.skipped", "Mode, Expires in, Claims, Compact, Charset, removed, oldKey")
        assertEquals(listOf(expected), report.notices)
        assertFalse(report.notices.single().contains(OLD_SECRET))
        assertFalse(report.toString().contains(OLD_SECRET))
        assertFalse(report.toString().contains(KEY_SECRET))
        assertFalse(service.isModified(preset.copy(secrets = revealed), target))
        assertTrue(service.isModified(preset, target))
    }

    @Test
    fun replacementNoticeComesBeforeTheSkippedOptionsNotice() =
        withService(replacements = mapOf("old.signer" to "signer")) { service, _ ->
            val preset = preset(utilityId = "old.signer", options = mapOf("mode" to "ENCRYPT", "legacy" to "1"))
            val target = signerTarget(options = emptyMap())

            val report = service.apply(PresetLoad(preset, PresetSecrets.None), target)

            assertEquals(
                listOf(
                    Messages.text("preset.apply.replaced", "Old Signer", "Signer"),
                    Messages.text("preset.apply.skipped", "Mode, legacy")
                ),
                report.notices
            )
            assertEquals("Signer: Staging", report.title)
            assertEquals("SIGN", target.fields.options["mode"])
            assertFalse(service.isModified(preset, target))
        }

    @Test
    fun modifiedDetectionHandlesSecondInputsSensitiveInputAndUnknownRoles() = withService { service, _ ->
        val dual = preset(utilityId = JsonFormatterTool.ID, options = mapOf("indent" to "4")).copy(secondaryText = SCHEMA)
        val dualTarget = FakeTarget(jsonFormatter, PresetFields(mapOf("indent" to "4"), INPUT, SCHEMA, "UTF-8"))

        assertFalse(service.isModified(dual, dualTarget))
        dualTarget.fields = dualTarget.fields.copy(secondaryText = "{}")
        assertTrue(service.isModified(dual, dualTarget))
        assertFalse(service.isModified(dual.copy(secondaryText = null), dualTarget))
        dualTarget.fields = dualTarget.fields.copy(secondaryText = null)
        assertFalse(service.isModified(dual, dualTarget))
        dualTarget.fields = dualTarget.fields.copy(inputText = "changed")
        assertTrue(service.isModified(dual, dualTarget))
        assertFalse(service.isModified(dual, dualTarget, unknownRoles = setOf(SecretOptions.INPUT_ROLE)))

        val sensitive = preset(
            utilityId = "hasher",
            options = mapOf("algorithm" to "BCRYPT"),
            secrets = mapOf(SecretOptions.INPUT_ROLE to PASSWORD)
        ).copy(inputText = null)
        val hasherTarget = FakeTarget(hasher, PresetFields(mapOf("algorithm" to "BCRYPT"), PASSWORD, null, "UTF-8"))

        assertFalse(service.isModified(sensitive, hasherTarget))
        hasherTarget.fields = hasherTarget.fields.copy(inputText = "other")
        assertTrue(service.isModified(sensitive, hasherTarget))
        val locked = sensitive.copy(secrets = emptyMap())
        assertFalse(service.isModified(locked, hasherTarget, unknownRoles = setOf(SecretOptions.INPUT_ROLE)))
        assertFalse(service.isModified(locked, hasherTarget))

        val multi = preset(utilityId = "rich", options = mapOf("scopes" to "WRITE,read"))
        val richTarget = FakeTarget(rich, PresetFields(OptionValidator.resolve(rich.options, mapOf("scopes" to "write,read")), INPUT, null, "UTF-8"))
        assertFalse(service.isModified(multi, richTarget))
        richTarget.fields = richTarget.fields.copy(options = richTarget.fields.options + ("scopes" to "read"))
        assertTrue(service.isModified(multi, richTarget))
    }

    @Test
    fun renamedTabsKeepTheirTitle() = withService { service, _ ->
        val target = signerTarget(options = emptyMap(), titleRenamed = true)

        val report = service.apply(PresetLoad(preset(utilityId = "signer"), PresetSecrets.None), target)

        assertNull(report.title)
    }

    @Test
    fun modifiedDetectionComparesResolvedOptionsInputsAndCharset() = withService { service, _ ->
        val stored = preset(utilityId = "signer", options = mapOf("mode" to "VERIFY"), secrets = mapOf("key" to KEY_SECRET))
        val withoutInput = stored.copy(inputText = null)
        val target = signerTarget(options = mapOf("mode" to "VERIFY", "expires" to "3600", "key" to KEY_SECRET))

        assertFalse(service.isModified(stored, target))
        target.fields = target.fields.copy(inputText = "changed")
        assertTrue(service.isModified(stored, target))
        assertFalse(service.isModified(withoutInput, target))
        target.fields = target.fields.copy(inputText = INPUT, charset = "UTF-16")
        assertTrue(service.isModified(stored, target))
        assertFalse(service.isModified(withoutInput, target))
        target.fields = target.fields.copy(charset = "utf-8", options = target.fields.options + ("expires" to "61"))
        assertTrue(service.isModified(stored, target))
        target.fields = target.fields.copy(options = target.fields.options + mapOf("expires" to "3600", "key" to "other"))
        assertTrue(service.isModified(stored, target))
        assertFalse(service.isModified(stored.copy(secrets = emptyMap()), target, unknownRoles = setOf("key")))
    }

    @Test
    fun hiddenUtilityPresetsApplyToTheReplacement() = withService(replacements = mapOf("old.signer" to "signer")) { service, _ ->
        val preset = preset(utilityId = "old.signer", options = mapOf("mode" to "VERIFY"))
        val target = signerTarget(options = emptyMap())

        assertEquals("signer", service.utilityIdFor("old.signer"))
        assertEquals("hasher", service.utilityIdFor("hasher"))
        val report = service.apply(PresetLoad(preset, PresetSecrets.None), target)

        assertEquals("old.signer", report.replacedUtilityId)
        assertEquals("signer", report.utilityId)
        assertEquals("VERIFY", target.fields.options["mode"])
        assertTrue(report.notices.single().contains("Old Signer"))
        assertTrue(report.notices.single().contains("Signer"))
        val unrelated = FakeTarget(hasher, PresetFields(emptyMap(), "", null, "UTF-8"))
        assertFailsWith<IllegalArgumentException> { service.apply(PresetLoad(preset, PresetSecrets.None), unrelated) }
    }

    @Test
    fun jwtAnalyzerPresetsCarryTheirWordlistAndKeyIntoTheJwtInspector() =
        withService(replacements = CatalogConsolidation.replacements) { service, _ ->
            val inspector = JwtInspectorTool().descriptor
            val preset = preset(
                utilityId = CatalogConsolidation.JWT_ANALYZER,
                options = mapOf("param.wordlist" to "alpha\nbeta", "param.signerPublicKeyPem" to "PEM")
            )
            val target = FakeTarget(inspector, PresetFields(emptyMap(), "", "", "UTF-8"))

            val report = service.apply(PresetLoad(preset, PresetSecrets.None), target)

            assertEquals(CatalogConsolidation.JWT_ANALYZER, report.replacedUtilityId)
            assertEquals(JwtInspectorTool.ID, report.utilityId)
            assertEquals("alpha\nbeta", target.fields.secondaryText)
            assertEquals("PEM", target.fields.options[JwtInspectorTool.OPTION_PUBLIC_KEY])
            assertTrue(report.skipped.isEmpty(), report.skipped.toString())
        }

    @Test
    fun qrReaderPresetOpensTheCombinedToolInReadMode() =
        withService(replacements = CatalogConsolidation.replacements) { service, _ ->
            val preset = preset(utilityId = "qr-reader", options = emptyMap())
            val target = FakeTarget(QrGeneratorTool().descriptor, PresetFields(emptyMap(), "", null, "UTF-8"))
            val report = service.apply(PresetLoad(preset, PresetSecrets.None), target)
            assertEquals("qr-reader", report.replacedUtilityId)
            assertEquals(QrGeneratorTool.ID, report.utilityId)
            assertEquals(QrGeneratorTool.READ, target.fields.options[QrGeneratorTool.ACTION])
            assertTrue(report.skipped.isEmpty(), report.skipped.toString())
        }

    @Test
    fun legacySchemaOptionsMoveIntoTheSecondEditorOrAreReported() = withService { service, _ ->
        val moved = preset(utilityId = JsonFormatterTool.ID, options = mapOf("schema" to SCHEMA, "indent" to "4"))
            .copy(secondaryText = null)
        val target = FakeTarget(jsonFormatter, PresetFields(emptyMap(), "", "", "UTF-8"))

        val first = service.apply(PresetLoad(moved, PresetSecrets.None), target)

        assertTrue(first.skipped.isEmpty())
        assertEquals(SCHEMA, target.fields.secondaryText)
        assertEquals(mapOf("indent" to "4"), target.fields.options)
        assertFalse(service.isModified(moved, target))

        val kept = moved.copy(secondaryText = "{\"type\":\"string\"}")
        val second = service.apply(PresetLoad(kept, PresetSecrets.None), target)

        assertEquals(listOf(SkippedOption("schema", "schema", SkipReason.LEGACY_DISCARDED, SCHEMA)), second.skipped)
        assertEquals("{\"type\":\"string\"}", target.fields.secondaryText)
        assertTrue(second.notices.single().contains("schema"))
    }

    @Test
    fun lockedSecretsApplyWithoutSecretsAndAreReported() = withService { service, _ ->
        val preset = preset(utilityId = "signer", options = mapOf("mode" to "VERIFY"), secrets = emptyMap())
        val target = signerTarget(options = mapOf("key" to "typed"))

        val report = service.apply(PresetLoad(preset, PresetSecrets.Locked(setOf("key"))), target)

        assertTrue(report.secretsLocked)
        assertEquals(setOf("key"), report.lockedRoles)
        assertEquals("", target.fields.options["key"])
        assertTrue(report.notices.single().contains("Key"))
    }

    @Test
    fun storeCallsRunOnThePresetThreadAndOpenAppliesOnTheEventThread() = withService { service, _ ->
        val release = CountDownLatch(1)
        val blocked = service.background { release.await(WAIT, TimeUnit.SECONDS) }
        val preset = preset(utilityId = "signer", options = mapOf("mode" to "VERIFY"))
        val futures = ArrayList<CompletableFuture<*>>()
        var threadName: CompletableFuture<String>? = null
        SwingUtilities.invokeAndWait {
            val saved = service.save(preset)
            threadName = saved.thenApply { Thread.currentThread().name }
            futures += saved
            futures += service.list("signer")
            futures += service.touch(preset.id)
        }
        release.countDown()
        assertTrue(blocked.get(WAIT, TimeUnit.SECONDS))
        assertEquals(PresetService.THREAD_NAME, threadName?.get(WAIT, TimeUnit.SECONDS))
        futures.forEach { it.get(WAIT, TimeUnit.SECONDS) }
        val target = signerTarget(options = emptyMap())

        val report = assertNotNull(service.open(preset.id, target).get(WAIT, TimeUnit.SECONDS))

        assertTrue(target.appliedOnEventThread)
        assertEquals(preset.id, report.presetId)
        assertNull(service.open(UUID.randomUUID(), target).get(WAIT, TimeUnit.SECONDS))
    }

    @Test
    fun closedServiceFailsNewWork() {
        val service = withStore { store -> PresetService(store) }
        service.close()

        val failure = runCatching { service.list().get(WAIT, TimeUnit.SECONDS) }.exceptionOrNull()

        assertNotNull(failure)
    }

    @Test
    fun sensitiveInputRoundTripsThroughTabViews() = withService { service, _ ->
        val source = UtilityTab(1, FakeUtility(hasher), "Hasher", PASSWORD, mapOf("algorithm" to "BCRYPT"), "UTF-8", LineEnding.LF)
        val fresh = UtilityTab(2, FakeUtility(hasher), "Hasher", "", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var preset: Preset
            lateinit var view: UtilityTabView
            SwingUtilities.invokeAndWait {
                val sourceView = UtilityTabView(source, executor)
                preset = service.newPreset(service.capture(sourceView.presetTarget), "Login", null, includeInput = true)
                sourceView.close()
                view = UtilityTabView(fresh, executor)
            }
            assertNull(preset.inputText)
            assertIs<PresetSaved>(service.save(preset).get(WAIT, TimeUnit.SECONDS))

            val report = assertNotNull(service.open(preset.id, view.presetTarget).get(WAIT, TimeUnit.SECONDS))

            SwingUtilities.invokeAndWait {
                assertEquals(PASSWORD, view.inputEditor.text)
                assertEquals(PASSWORD, fresh.inputText)
                assertEquals("BCRYPT", fresh.options["algorithm"])
                assertEquals(preset.id, fresh.presetId)
                assertEquals("Hasher: Login", report.title)
                assertFalse(service.isModified(preset, view.presetTarget))
                view.inputEditor.text = "other"
                assertTrue(service.isModified(preset, view.presetTarget))
                view.close()
            }
            assertEquals(TabContent.Stored(""), fresh.toPersisted().inputContent)
        }
    }

    private fun signerTarget(
        options: Map<String, String>,
        input: String = INPUT,
        charset: String = "UTF-8",
        titleRenamed: Boolean = false
    ): FakeTarget {
        val resolved = OptionValidator.resolve(signer.options, options)
        return FakeTarget(signer, PresetFields(resolved, input, null, charset), titleRenamed)
    }

    private fun preset(
        utilityId: String,
        options: Map<String, String> = emptyMap(),
        secrets: Map<String, String> = emptyMap()
    ): Preset =
        Preset(
            id = UUID.randomUUID(),
            utilityId = utilityId,
            key = "Staging",
            description = null,
            options = options,
            secrets = secrets,
            inputText = INPUT,
            secondaryText = null,
            charset = "UTF-8",
            autoRun = false,
            createdAt = CREATED_AT,
            modifiedAt = CREATED_AT,
            lastUsedAt = null
        )

    private fun withService(
        replacements: Map<String, String> = emptyMap(),
        block: (PresetService, SettableClock) -> Unit
    ) {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            SessionSchema().apply(connection)
            val protection = DbSecretProtectionService(
                connection,
                sleeper = BackOffSleeper { },
                tables = listOf(SecretTable.CONFIGURATION, SecretTable("utility_preset_secret"))
            )
            val clock = SettableClock(CREATED_AT)
            PresetService(
                PresetStore(connection, protection),
                replacementFor = replacements::get,
                displayNameFor = { id -> if (id == "old.signer") "Old Signer" else null },
                clock = clock
            ).use { service -> block(service, clock) }
        }
    }

    private fun <T> withStore(block: (PresetStore) -> T): T =
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            SessionSchema().apply(connection)
            block(PresetStore(connection, DbSecretProtectionService(connection, sleeper = BackOffSleeper { })))
        }

    companion object {
        private const val WAIT = 10L
        private const val INPUT = "{\"sub\":\"alice\"}"
        private const val PASSWORD = "hunter2 \u00E9"
        private const val SCHEMA = "{\"type\":\"object\"}"
        private const val OLD_SECRET = "retired-hmac-secret"
        private const val KEY_SECRET = "-----BEGIN PRIVATE KEY-----\nMIIEvQ\n-----END PRIVATE KEY-----"
        private val CREATED_AT: Instant = Instant.parse("2026-01-02T03:04:05Z")
        private val USED_AT: Instant = Instant.parse("2026-02-03T04:05:06Z")

        private val signer = UtilityDescriptor(
            id = "signer",
            displayName = "Signer",
            category = UtilityCategory.SECURITY,
            summary = "sign",
            inputKind = InputKind.TEXT,
            options = listOf(
                UtilityOption.Choice("mode", "Mode", listOf("SIGN", "VERIFY"), "SIGN"),
                UtilityOption.IntRange("expires", "Expires in", 0, 86_400, 3600),
                UtilityOption.TextField("key", "Key", "", required = false, secret = true, rows = 5),
                UtilityOption.TextField("kid", "Key ID", "", required = false)
            ),
            syntaxStyle = SyntaxStyle.JSON,
            isSecurityTool = false
        )

        private val rich = UtilityDescriptor(
            id = "rich",
            displayName = "Rich",
            category = UtilityCategory.SECURITY,
            summary = "rich",
            inputKind = InputKind.TEXT,
            options = listOf(
                UtilityOption.Choice("mode", "Mode", listOf("SIGN", "VERIFY"), "SIGN"),
                UtilityOption.IntRange("expires", "Expires in", 0, 86_400, 3600),
                UtilityOption.MultiChoice("claims", "Claims", listOf("iss", "sub", "aud"), listOf("iss")),
                UtilityOption.MultiChoice("scopes", "Scopes", listOf("read", "write"), emptyList()),
                UtilityOption.Toggle("compact", "Compact", false),
                UtilityOption.Charset("charset", "Charset", "UTF-8"),
                UtilityOption.TextField("key", "Key", "", required = false, secret = true, rows = 5),
                UtilityOption.TextField("kid", "Key ID", "", required = false)
            ),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        private val hasher = UtilityDescriptor(
            id = "hasher",
            displayName = "Hasher",
            category = UtilityCategory.SECURITY,
            summary = "hash",
            inputKind = InputKind.TEXT,
            options = listOf(UtilityOption.Choice("algorithm", "Algorithm", listOf("ARGON2", "BCRYPT"), "ARGON2")),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false,
            sensitiveInput = true
        )

        private val jsonFormatter = UtilityDescriptor(
            id = JsonFormatterTool.ID,
            displayName = "JSON Formatter",
            category = UtilityCategory.FORMATTING,
            summary = "format",
            inputKind = InputKind.DUAL_TEXT,
            options = listOf(UtilityOption.Choice("indent", "Indent", listOf("2", "4"), "2")),
            syntaxStyle = SyntaxStyle.JSON,
            isSecurityTool = false
        )
    }
}
