package com.sk.devutils.util.crypto

import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.DsaKeySpec
import com.sk.cryptoutils.crypto.key.EdwardsAlgorithm
import com.sk.cryptoutils.crypto.key.EdwardsKeySpec
import com.sk.cryptoutils.crypto.key.GeneratedKey
import com.sk.cryptoutils.crypto.key.JwkParameters
import com.sk.cryptoutils.crypto.key.KeyEncryption
import com.sk.cryptoutils.crypto.key.KeyExportRequest
import com.sk.cryptoutils.crypto.key.KeyGenerationSpec
import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.KeyScope
import com.sk.cryptoutils.crypto.key.KeyWriter
import com.sk.cryptoutils.crypto.key.PostQuantumFamily
import com.sk.cryptoutils.crypto.key.PostQuantumKeySpec
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.key.SymmetricAlgorithm
import com.sk.cryptoutils.crypto.key.SymmetricKeySpec
import com.sk.cryptoutils.crypto.key.ValidityPeriod
import com.sk.cryptoutils.crypto.spi.KeyFormat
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
import java.util.Base64
import java.io.StringWriter
import java.security.interfaces.DSAPublicKey
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.DSAParameter
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter

class KeyGeneratorTool(
    private val generator: KeyGenerator = KeyGenerator(),
    private val writer: KeyWriter = KeyWriter(),
    private val clock: Clock = Clock.systemUTC()
) : Utility {

    enum class KeyType(val spec: KeyGenerationSpec) {
        AES_128(SymmetricKeySpec(SymmetricAlgorithm.AES, 128)),
        AES_256(SymmetricKeySpec(SymmetricAlgorithm.AES, 256)),
        CHACHA20(SymmetricKeySpec(SymmetricAlgorithm.CHACHA20, 256)),
        HMAC_SHA256(SymmetricKeySpec(SymmetricAlgorithm.HMAC, 256)),
        HMAC_SHA512(SymmetricKeySpec(SymmetricAlgorithm.HMAC, 512)),
        RSA_2048(RsaKeySpec(2048)),
        RSA_3072(RsaKeySpec(3072)),
        RSA_4096(RsaKeySpec(4096)),
        DSA_2048(DsaKeySpec(2048)),
        EC_P256(EcKeySpec("P-256")),
        EC_P384(EcKeySpec("P-384")),
        EC_P521(EcKeySpec("P-521")),
        ED25519(EdwardsKeySpec(EdwardsAlgorithm.ED25519)),
        ED448(EdwardsKeySpec(EdwardsAlgorithm.ED448)),
        X25519(EdwardsKeySpec(EdwardsAlgorithm.X25519)),
        X448(EdwardsKeySpec(EdwardsAlgorithm.X448)),
        ML_KEM_768(PostQuantumKeySpec(PostQuantumFamily.ML_KEM, "ML-KEM-768")),
        ML_DSA_65(PostQuantumKeySpec(PostQuantumFamily.ML_DSA, "ML-DSA-65"));

        val symmetric: Boolean
            get() = spec is SymmetricKeySpec

        val jwkSupported: Boolean
            get() = spec !is PostQuantumKeySpec && spec !is DsaKeySpec
    }

    enum class AsymmetricFormat { PEM, JWK, DER_BASE64 }

    enum class SymmetricFormat { HEX, BASE64, JWK }

    enum class Document { NONE, CSR, SELF_SIGNED }

    private data class Settings(
        val keyType: KeyType,
        val asymmetricFormat: AsymmetricFormat,
        val symmetricFormat: SymmetricFormat,
        val password: String,
        val kid: String,
        val document: Document,
        val subject: String,
        val validityDays: Int,
        val includeDsaParameters: Boolean
    ) {
        val usesJwk: Boolean
            get() = if (keyType.symmetric) symmetricFormat == SymmetricFormat.JWK else asymmetricFormat == AsymmetricFormat.JWK

        val usesPassword: Boolean
            get() = !keyType.symmetric && asymmetricFormat == AsymmetricFormat.PEM && password.isNotEmpty()

        val formatName: String
            get() = if (keyType.symmetric) symmetricFormat.name else asymmetricFormat.name
    }

    private class Rendered(val text: String, val syntax: SyntaxStyle)

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.$ID.name"),
        category = UtilityCategory.CRYPTO,
        summary = Messages.text("utility.$ID.summary"),
        inputKind = InputKind.NONE,
        options = listOf(
            UtilityOption.Choice(OPTION_KEY_TYPE, label(OPTION_KEY_TYPE), KEY_TYPES, DEFAULT_KEY_TYPE.name),
            UtilityOption.Choice(
                OPTION_SYMMETRIC_FORMAT,
                label(OPTION_SYMMETRIC_FORMAT),
                SYMMETRIC_FORMATS,
                SymmetricFormat.HEX.name,
                visibleWhen = SYMMETRIC_TYPE
            ),
            UtilityOption.Choice(
                OPTION_FORMAT,
                label(OPTION_FORMAT),
                ASYMMETRIC_FORMATS,
                AsymmetricFormat.PEM.name,
                visibleWhen = ASYMMETRIC_TYPE
            ),
            UtilityOption.Choice(OPTION_DOCUMENT, label(OPTION_DOCUMENT), DOCUMENTS, Document.NONE.name),
            UtilityOption.Toggle(
                OPTION_DSA_PARAMETERS, label(OPTION_DSA_PARAMETERS), false,
                OptionCondition.All(
                    OptionCondition.Equals(OPTION_KEY_TYPE, KeyType.DSA_2048.name),
                    OptionCondition.Equals(OPTION_FORMAT, AsymmetricFormat.PEM.name)
                )
            ),
            UtilityOption.TextField(
                OPTION_SUBJECT, label(OPTION_SUBJECT), "", false,
                visibleWhen = OptionCondition.Equals(OPTION_DOCUMENT, Document.CSR.name, Document.SELF_SIGNED.name)
            ),
            UtilityOption.IntRange(
                OPTION_VALIDITY_DAYS, label(OPTION_VALIDITY_DAYS), 1, MAX_VALIDITY_DAYS, DEFAULT_VALIDITY_DAYS,
                visibleWhen = OptionCondition.Equals(OPTION_DOCUMENT, Document.SELF_SIGNED.name)
            ),
            UtilityOption.TextField(
                OPTION_PRIVATE_KEY_PASSWORD,
                label(OPTION_PRIVATE_KEY_PASSWORD),
                "",
                false,
                secret = true,
                visibleWhen = OptionCondition.All(ASYMMETRIC_TYPE, OptionCondition.Equals(OPTION_FORMAT, AsymmetricFormat.PEM.name))
            ),
            UtilityOption.TextField(
                OPTION_KID,
                label(OPTION_KID),
                "",
                false,
                visibleWhen = OptionCondition.Any(
                    OptionCondition.Equals(OPTION_FORMAT, AsymmetricFormat.JWK.name),
                    OptionCondition.Equals(OPTION_SYMMETRIC_FORMAT, SymmetricFormat.JWK.name)
                )
            )
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val options = request.options
        val keyType = choiceFinding(OPTION_KEY_TYPE, options, KEY_TYPES)
        if (keyType != null) return listOf(keyType)
        val type = keyTypeOf(options)
        val format = if (type.symmetric) {
            choiceFinding(OPTION_SYMMETRIC_FORMAT, options, SYMMETRIC_FORMATS)
        } else {
            choiceFinding(OPTION_FORMAT, options, ASYMMETRIC_FORMATS)
        }
        if (format != null) return listOf(format)
        val documentFinding = choiceFinding(OPTION_DOCUMENT, options, DOCUMENTS)
        if (documentFinding != null) return listOf(documentFinding)
        val settings = settingsOf(options)
        if (type == KeyType.DSA_2048 && settings.asymmetricFormat == AsymmetricFormat.PEM &&
            options[OPTION_DSA_PARAMETERS] != null && options[OPTION_DSA_PARAMETERS] !in listOf("true", "false")) {
            return listOf(UtilityFinding(OPTION_DSA_PARAMETERS, Messages.text("option.invalid.toggle"), listOf("true", "false"), null))
        }
        if (settings.usesJwk && !type.jwkSupported) {
            val allowed = AsymmetricFormat.entries.filter { it != AsymmetricFormat.JWK }.map { it.name }
            val reason = Messages.text("utility.$ID.invalid.jwkUnsupported", typeLabel(type))
            return listOf(UtilityFinding(OPTION_FORMAT, reason, allowed, null))
        }
        if (settings.document != Document.NONE) {
            if (settings.keyType !in SIGNING_TYPES || settings.asymmetricFormat != AsymmetricFormat.PEM) {
                return listOf(UtilityFinding(OPTION_DOCUMENT, Messages.text("utility.$ID.invalid.documentType"), emptyList(), null))
            }
            if (subjectOf(settings.subject) == null) {
                return listOf(UtilityFinding(OPTION_SUBJECT, Messages.text("utility.$ID.invalid.subject"), emptyList(), null))
            }
            val days = (options[OPTION_VALIDITY_DAYS] ?: DEFAULT_VALIDITY_DAYS.toString()).toIntOrNull()
            if (settings.document == Document.SELF_SIGNED && (days == null || days !in 1..MAX_VALIDITY_DAYS)) {
                return listOf(UtilityFinding(OPTION_VALIDITY_DAYS, Messages.text("option.invalid.integer", "1", MAX_VALIDITY_DAYS.toString()), emptyList(), null))
            }
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        checkCancelled(request)
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        val key = generator.generate(settings.keyType.spec)
        checkCancelled(request)
        val rendered = if (settings.keyType.symmetric) symmetric(key, settings) else asymmetric(key, settings)
        val document = if (settings.document == Document.NONE) null else document(key, settings)
        val parameters = if (settings.includeDsaParameters) dsaParameters(key) else null
        checkCancelled(request)
        val output = rendered.text + (document?.let { BLOCK_SEPARATOR + it } ?: "") +
            (parameters?.let { BLOCK_SEPARATOR + it } ?: "") + LINE_END
        val details = details(key, settings)
        val rows = details.map { (name, value) -> Messages.text("utility.$ID.row.$name") to value }
        return UtilityResult(
            output = output.toByteArray(request.charset),
            outputSyntax = rendered.syntax,
            details = details,
            warnings = buildList {
                if (settings.keyType.spec is DsaKeySpec) add(Messages.text("utility.$ID.warning.legacyDsa"))
                if (document != null || parameters != null) {
                    add(Messages.text("utility.$ID.warning.privateOutput"))
                }
                if (document != null) {
                    add(Messages.text("utility.$ID.warning.${if (settings.document == Document.CSR) "csr" else "selfSigned"}"))
                }
            },
            preview = PreviewModel.KeyValueTable(rows)
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun symmetric(key: GeneratedKey, settings: Settings): Rendered = when (settings.symmetricFormat) {
        SymmetricFormat.HEX -> Rendered(export(key, KeyExportRequest(KeyFormat.RAW_HEX)), SyntaxStyle.PLAIN_HEX)
        SymmetricFormat.BASE64 -> Rendered(export(key, KeyExportRequest(KeyFormat.RAW_BASE64)), SyntaxStyle.BASE64)
        SymmetricFormat.JWK -> Rendered(export(key, KeyExportRequest(KeyFormat.JWK, jwk = jwkParameters(settings))), SyntaxStyle.JSON)
    }

    private fun asymmetric(key: GeneratedKey, settings: Settings): Rendered {
        val blocks = when (settings.asymmetricFormat) {
            AsymmetricFormat.PEM -> listOf(privatePem(key, settings), export(key, KeyExportRequest(KeyFormat.PEM, KeyScope.PUBLIC)))
            AsymmetricFormat.JWK -> {
                val jwk = jwkParameters(settings)
                listOf(
                    export(key, KeyExportRequest(KeyFormat.JWK, KeyScope.PRIVATE, jwk = jwk)),
                    export(key, KeyExportRequest(KeyFormat.JWK, KeyScope.PUBLIC, jwk = jwk))
                )
            }
            AsymmetricFormat.DER_BASE64 -> listOf(derBase64(key, KeyScope.PRIVATE), derBase64(key, KeyScope.PUBLIC))
        }
        return Rendered(blocks.joinToString(BLOCK_SEPARATOR), SyntaxStyle.NONE)
    }

    private fun privatePem(key: GeneratedKey, settings: Settings): String {
        if (!settings.usesPassword) return export(key, KeyExportRequest(KeyFormat.PEM, KeyScope.PRIVATE))
        val password = settings.password.toCharArray()
        try {
            return export(key, KeyExportRequest(KeyFormat.PEM, KeyScope.PRIVATE, encryption = KeyEncryption(password)))
        } finally {
            password.fill('\u0000')
        }
    }

    private fun derBase64(key: GeneratedKey, scope: KeyScope): String =
        Base64.getEncoder().encodeToString(writer.export(key, KeyExportRequest(KeyFormat.DER, scope)).bytes)

    private fun export(key: GeneratedKey, request: KeyExportRequest): String =
        writer.export(key, request).asText().replace("\r\n", LINE_END).trimEnd()

    private fun jwkParameters(settings: Settings): JwkParameters =
        JwkParameters(kid = settings.kid.trim().takeIf { it.isNotEmpty() })

    private fun details(key: GeneratedKey, settings: Settings): LinkedHashMap<String, String> {
        val details = linkedMapOf(
            DETAIL_KEY_TYPE to typeLabel(settings.keyType),
            DETAIL_ALGORITHM to key.algorithmName
        )
        key.bitLength?.let { details[DETAIL_BIT_LENGTH] = it.toString() }
        curveOf(key, settings.keyType)?.let { details[DETAIL_CURVE] = it }
        (settings.keyType.spec as? PostQuantumKeySpec)?.let { details[DETAIL_PARAMETER_SET] = it.parameterSet }
        details[DETAIL_FORMAT] = formatLabel(settings)
        if (!settings.keyType.symmetric) {
            details[DETAIL_PRIVATE_KEY_ENCRYPTED] = settings.usesPassword.toString()
        }
        if (settings.usesJwk) {
            jwkParameters(settings).kid?.let { details[DETAIL_KID] = it }
        }
        key.publicFingerprintSha256?.let { details[DETAIL_PUBLIC_FINGERPRINT] = it }
        return details
    }

    private fun curveOf(key: GeneratedKey, type: KeyType): String? = key.curve ?: when (type.spec) {
        is EdwardsKeySpec -> key.algorithmName
        else -> null
    }

    private fun choiceFinding(key: String, options: Map<String, String>, values: List<String>): UtilityFinding? {
        val value = options[key]?.trim() ?: return null
        if (value in values) return null
        return UtilityFinding(key, Messages.text("option.invalid.choice"), values, null)
    }

    private fun keyTypeOf(options: Map<String, String>): KeyType =
        options[OPTION_KEY_TYPE]?.let { keyTypeNamed(it) } ?: DEFAULT_KEY_TYPE

    private fun settingsOf(options: Map<String, String>): Settings = Settings(
        keyType = keyTypeOf(options),
        asymmetricFormat = options[OPTION_FORMAT]?.trim()
            ?.let { value -> AsymmetricFormat.entries.firstOrNull { it.name == value } } ?: AsymmetricFormat.PEM,
        symmetricFormat = options[OPTION_SYMMETRIC_FORMAT]?.trim()
            ?.let { value -> SymmetricFormat.entries.firstOrNull { it.name == value } } ?: SymmetricFormat.HEX,
        password = options[OPTION_PRIVATE_KEY_PASSWORD].orEmpty(),
        kid = options[OPTION_KID].orEmpty(),
        document = options[OPTION_DOCUMENT]?.trim()?.let { value -> Document.entries.firstOrNull { it.name == value } } ?: Document.NONE,
        subject = options[OPTION_SUBJECT].orEmpty(),
        validityDays = options[OPTION_VALIDITY_DAYS]?.toIntOrNull() ?: DEFAULT_VALIDITY_DAYS,
        includeDsaParameters = keyTypeOf(options) == KeyType.DSA_2048 &&
            (options[OPTION_FORMAT]?.trim() ?: AsymmetricFormat.PEM.name) == AsymmetricFormat.PEM.name &&
            options[OPTION_DSA_PARAMETERS] == "true"
    )

    private fun dsaParameters(key: GeneratedKey): String {
        val parameters = (requireNotNull(key.keyPair).public as DSAPublicKey).params
        val encoded = DSAParameter(parameters.p, parameters.q, parameters.g).encoded
        val output = StringWriter()
        PemWriter(output).use { it.writeObject(PemObject("DSA PARAMETERS", encoded)) }
        return output.toString().replace("\r\n", LINE_END).trimEnd()
    }

    private fun document(key: GeneratedKey, settings: Settings): String {
        val subject = requireNotNull(subjectOf(settings.subject))
        val (label, bytes) = when (settings.document) {
            Document.CSR -> "CERTIFICATE REQUEST" to generator.certificationRequest(key, subject).encoded
            Document.SELF_SIGNED -> {
                val now = clock.instant().truncatedTo(ChronoUnit.SECONDS)
                val validity = ValidityPeriod(now, now.plus(settings.validityDays.toLong(), ChronoUnit.DAYS))
                "CERTIFICATE" to generator.selfSignedCertificate(key, subject, validity).encoded
            }
            Document.NONE -> throw IllegalArgumentException(Messages.text("option.invalid.choice"))
        }
        val output = StringWriter()
        PemWriter(output).use { it.writeObject(PemObject(label, bytes)) }
        return output.toString().replace("\r\n", LINE_END).trimEnd()
    }

    private fun subjectOf(value: String): X500Name? {
        if (value.isBlank() || value.length > MAX_SUBJECT_LENGTH || value.any { it.isISOControl() }) return null
        return try {
            X500Name(value).takeIf { name ->
                name.rdNs.isNotEmpty() && name.rdNs.all { rdn ->
                    rdn.typesAndValues.all { IETFUtils.valueToString(it.value).isNotBlank() }
                }
            }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(ID)
    }

    private fun formatLabel(settings: Settings): String {
        val option = if (settings.keyType.symmetric) OPTION_SYMMETRIC_FORMAT else OPTION_FORMAT
        return Messages.text("utility.$ID.option.$option.value.${settings.formatName}")
    }

    private fun typeLabel(type: KeyType): String = Messages.text("utility.$ID.option.$OPTION_KEY_TYPE.value.${type.name}")

    private fun label(key: String): String = Messages.text("utility.$ID.option.$key")

    companion object {
        const val ID = "crypto.keygen"
        const val OPTION_KEY_TYPE = "keyType"
        const val OPTION_FORMAT = "format"
        const val OPTION_SYMMETRIC_FORMAT = "symmetricFormat"
        const val OPTION_PRIVATE_KEY_PASSWORD = "privateKeyPassword"
        const val OPTION_KID = "kid"
        const val OPTION_DOCUMENT = "document"
        const val OPTION_DSA_PARAMETERS = "dsaParameters"
        const val OPTION_SUBJECT = "subject"
        const val OPTION_VALIDITY_DAYS = "validityDays"
        const val DETAIL_KEY_TYPE = "keyType"
        const val DETAIL_ALGORITHM = "algorithm"
        const val DETAIL_BIT_LENGTH = "bitLength"
        const val DETAIL_CURVE = "curve"
        const val DETAIL_PARAMETER_SET = "parameterSet"
        const val DETAIL_FORMAT = "format"
        const val DETAIL_PRIVATE_KEY_ENCRYPTED = "privateKeyEncrypted"
        const val DETAIL_KID = "kid"
        const val DETAIL_PUBLIC_FINGERPRINT = "publicFingerprintSha256"
        const val BLOCK_SEPARATOR = "\n\n"
        private const val LINE_END = "\n"
        private const val DEFAULT_VALIDITY_DAYS = 365
        private const val MAX_VALIDITY_DAYS = 36500
        private const val MAX_SUBJECT_LENGTH = 2048
        private val DOCUMENTS = Document.entries.map { it.name }
        private val SIGNING_TYPES = setOf(
            KeyType.RSA_2048, KeyType.RSA_3072, KeyType.RSA_4096, KeyType.DSA_2048,
            KeyType.EC_P256, KeyType.EC_P384, KeyType.EC_P521, KeyType.ED25519, KeyType.ED448
        )
        val DEFAULT_KEY_TYPE: KeyType = KeyType.AES_256
        val KEY_TYPES: List<String> = KeyType.entries.map { it.name }
        val SYMMETRIC_KEY_TYPES: List<String> = KeyType.entries.filter { it.symmetric }.map { it.name }
        val ASYMMETRIC_KEY_TYPES: List<String> = KeyType.entries.filterNot { it.symmetric }.map { it.name }
        val ASYMMETRIC_FORMATS: List<String> = AsymmetricFormat.entries.map { it.name }
        val SYMMETRIC_FORMATS: List<String> = SymmetricFormat.entries.map { it.name }
        private val SYMMETRIC_TYPE: OptionCondition = OptionCondition.Equals(OPTION_KEY_TYPE, SYMMETRIC_KEY_TYPES.toSet())
        private val ASYMMETRIC_TYPE: OptionCondition = OptionCondition.Equals(OPTION_KEY_TYPE, ASYMMETRIC_KEY_TYPES.toSet())

        fun specOf(keyType: String): KeyGenerationSpec = keyTypeNamed(keyType).spec

        fun keyTypeNamed(keyType: String): KeyType =
            KeyType.entries.firstOrNull { it.name == keyType.trim() }
                ?: throw IllegalArgumentException("Unknown key type: $keyType")
    }
}
