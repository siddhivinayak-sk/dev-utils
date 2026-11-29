package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.security.SecureRandom
import java.time.Clock
import java.util.UUID
import java.util.concurrent.CancellationException

class UuidTool(
    random: SecureRandom = SecureRandomFactory.shared(),
    clock: Clock = Clock.systemUTC()
) : Utility {

    private data class UuidSettings(
        val version: Int,
        val count: Int,
        val namespaceChoice: String,
        val namespaceText: String,
        val name: String,
        val uppercase: Boolean,
        val hyphens: Boolean,
        val urn: Boolean
    ) {
        val nameBased: Boolean
            get() = version == UuidLayout.VERSION_MD5 || version == UuidLayout.VERSION_SHA1
    }

    private val generator = UuidGenerator(random, clock)

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.uuid.name"),
        category = UtilityCategory.GENERATION,
        summary = Messages.text("utility.uuid.summary"),
        inputKind = InputKind.NONE,
        options = listOf(
            UtilityOption.Choice(OPTION_VERSION, Messages.text("utility.uuid.option.version"), VERSIONS, DEFAULT_VERSION),
            UtilityOption.IntRange(OPTION_COUNT, Messages.text("utility.uuid.option.count"), MIN_COUNT, MAX_COUNT, DEFAULT_COUNT),
            UtilityOption.Choice(
                OPTION_NAMESPACE,
                Messages.text("utility.uuid.option.namespace"),
                NAMESPACES,
                NAMESPACE_DNS,
                NAME_BASED
            ),
            UtilityOption.TextField(
                OPTION_NAMESPACE_UUID,
                Messages.text("utility.uuid.option.namespaceUuid"),
                "",
                false,
                visibleWhen = OptionCondition.Equals(OPTION_NAMESPACE, NAMESPACE_CUSTOM)
            ),
            UtilityOption.TextField(OPTION_NAME, Messages.text("utility.uuid.option.name"), "", false, visibleWhen = NAME_BASED),
            UtilityOption.Toggle(OPTION_UPPERCASE, Messages.text("utility.uuid.option.uppercase"), false),
            UtilityOption.Toggle(OPTION_HYPHENS, Messages.text("utility.uuid.option.hyphens"), true),
            UtilityOption.Toggle(OPTION_URN, Messages.text("utility.uuid.option.urn"), false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        return listOfNotNull(namespaceFinding(settingsOf(request.options)))
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        val namespace = if (settings.nameBased) namespaceOf(settings) else null
        val uuids = generate(settings, namespace, request.cancellation)
        val lines = uuids.map { UuidLayout.format(it, settings.uppercase, settings.hyphens, settings.urn) }
        val details = linkedMapOf(
            DETAIL_VERSION to settings.version.toString(),
            DETAIL_COUNT to lines.size.toString()
        )
        if (namespace != null) {
            details[DETAIL_NAMESPACE] = namespace.toString()
            details[DETAIL_NAME] = settings.name
        }
        val rows = details.map { (key, value) -> Messages.text("utility.uuid.row.$key") to value }
        return UtilityResult(
            output = lines.joinToString("\n").toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = details,
            warnings = warningsFor(settings),
            preview = PreviewModel.KeyValueTable(rows)
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun generate(settings: UuidSettings, namespace: UUID?, cancellation: CancellationToken): List<UUID> {
        if (namespace != null) return listOf(UuidLayout.nameBased(settings.version, namespace, settings.name))
        return List(settings.count) {
            if (cancellation.cancelled) throw CancellationException(ID)
            generator.next(settings.version)
        }
    }

    private fun warningsFor(settings: UuidSettings): List<String> {
        val warnings = mutableListOf<String>()
        if (settings.nameBased && settings.count > 1) {
            warnings += Messages.text("utility.uuid.warning.nameBasedCount", settings.count.toString())
        }
        if (settings.urn && !settings.hyphens) warnings += Messages.text("utility.uuid.warning.urnHyphens")
        return warnings
    }

    private fun namespaceFinding(settings: UuidSettings): UtilityFinding? {
        if (!settings.nameBased || settings.namespaceChoice != NAMESPACE_CUSTOM) return null
        val text = settings.namespaceText.trim()
        val reason = when {
            text.isEmpty() -> Messages.text("utility.uuid.namespace.missing", settings.version.toString())
            UuidLayout.parse(text) == null -> Messages.text("utility.uuid.namespace.invalid", text)
            else -> return null
        }
        return UtilityFinding(OPTION_NAMESPACE_UUID, reason, emptyList(), null)
    }

    private fun namespaceOf(settings: UuidSettings): UUID = when (settings.namespaceChoice) {
        NAMESPACE_CUSTOM -> requireNotNull(UuidLayout.parse(settings.namespaceText))
        else -> standardNamespace(settings.namespaceChoice)
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { option -> options[option.key]?.let { checkOption(option, it) } }

    private fun checkOption(option: UtilityOption, value: String): UtilityFinding? = when (option) {
        is UtilityOption.Choice ->
            if (value.trim() in option.values) {
                null
            } else {
                UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
            }
        is UtilityOption.Toggle ->
            if (value == TRUE_VALUE || value == FALSE_VALUE) {
                null
            } else {
                UtilityFinding(option.key, Messages.text("option.invalid.toggle"), listOf(TRUE_VALUE, FALSE_VALUE), null)
            }
        is UtilityOption.IntRange -> rangeFinding(option, value)
        is UtilityOption.TextField, is UtilityOption.Charset, is UtilityOption.MultiChoice -> null
    }

    private fun rangeFinding(option: UtilityOption.IntRange, value: String): UtilityFinding? {
        val number = value.trim().toIntOrNull()
        if (number != null && number in option.min..option.max) return null
        val min = option.min.toString()
        val max = option.max.toString()
        val allowed = listOf(Messages.text("option.allowed.range", min, max))
        return UtilityFinding(option.key, Messages.text("option.invalid.integer", min, max), allowed, null)
    }

    private fun settingsOf(options: Map<String, String>): UuidSettings = UuidSettings(
        version = (options[OPTION_VERSION]?.trim() ?: DEFAULT_VERSION).toInt(),
        count = options[OPTION_COUNT]?.trim()?.toInt() ?: DEFAULT_COUNT,
        namespaceChoice = options[OPTION_NAMESPACE]?.trim() ?: NAMESPACE_DNS,
        namespaceText = options[OPTION_NAMESPACE_UUID].orEmpty(),
        name = options[OPTION_NAME].orEmpty(),
        uppercase = options[OPTION_UPPERCASE] == TRUE_VALUE,
        hyphens = (options[OPTION_HYPHENS] ?: TRUE_VALUE) == TRUE_VALUE,
        urn = options[OPTION_URN] == TRUE_VALUE
    )

    companion object {
        const val ID = "uuid"
        const val OPTION_VERSION = "version"
        const val OPTION_COUNT = "count"
        const val OPTION_NAMESPACE = "namespace"
        const val OPTION_NAMESPACE_UUID = "namespaceUuid"
        const val OPTION_NAME = "name"
        const val OPTION_UPPERCASE = "uppercase"
        const val OPTION_HYPHENS = "hyphens"
        const val OPTION_URN = "urn"
        const val NAMESPACE_DNS = "dns"
        const val NAMESPACE_URL = "url"
        const val NAMESPACE_OID = "oid"
        const val NAMESPACE_X500 = "x500"
        const val NAMESPACE_CUSTOM = "custom"
        const val DEFAULT_VERSION = "4"
        const val DEFAULT_COUNT = 1
        const val MIN_COUNT = 1
        const val MAX_COUNT = 1000
        const val DETAIL_VERSION = "version"
        const val DETAIL_COUNT = "count"
        const val DETAIL_NAMESPACE = "namespace"
        const val DETAIL_NAME = "name"
        val VERSIONS: List<String> = listOf("1", "3", "4", "5", "6", "7")
        val NAMESPACES: List<String> = listOf(NAMESPACE_DNS, NAMESPACE_URL, NAMESPACE_OID, NAMESPACE_X500, NAMESPACE_CUSTOM)
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private val NAME_BASED: OptionCondition = OptionCondition.Equals(
            OPTION_VERSION,
            UuidLayout.VERSION_MD5.toString(),
            UuidLayout.VERSION_SHA1.toString()
        )

        fun standardNamespace(choice: String): UUID = when (choice) {
            NAMESPACE_DNS -> UuidLayout.NAMESPACE_DNS
            NAMESPACE_URL -> UuidLayout.NAMESPACE_URL
            NAMESPACE_OID -> UuidLayout.NAMESPACE_OID
            NAMESPACE_X500 -> UuidLayout.NAMESPACE_X500
            else -> throw IllegalArgumentException("Unknown standard namespace $choice")
        }
    }
}
