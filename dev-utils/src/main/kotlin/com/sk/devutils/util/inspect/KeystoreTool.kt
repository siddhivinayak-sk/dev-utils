package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.examples.ExampleSamples
import com.sk.devutils.util.spi.ExampleBinary
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.KeyStore
import java.security.MessageDigest
import java.security.UnrecoverableEntryException
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.CancellationException
import tools.jackson.databind.json.JsonMapper

class KeystoreTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID,
        displayName = text("name"),
        category = UtilityCategory.INSPECTION,
        summary = text("summary"),
        inputKind = InputKind.BINARY,
        options = listOf(
            UtilityOption.Choice(ACTION, text("option.action"), listOf(LIST, INSPECT_URI, INSPECT_BAGS, EXPORT, EXTRACT_PRIVATE, CREATE_BUNDLE, MIGRATE, DELETE, RENAME, CHANGE_STORE_PASSWORD, CHANGE_KEY_PASSWORD, IMPORT_PASSWORD), LIST),
            UtilityOption.TextField(URI, text("option.uri"), "", false, visibleWhen = OptionCondition.Equals(ACTION, INSPECT_URI)),
            UtilityOption.Choice(TYPE, text("option.type"), listOf(JKS, PKCS12), PKCS12, OptionCondition.Not(CREATING_BUNDLE), rawLabels = true),
            UtilityOption.TextField(PASSWORD, text("option.password"), "", false, secret = true, visibleWhen = OptionCondition.Not(CREATING_BUNDLE)),
            UtilityOption.TextField(ALIAS, text("option.alias"), "", false, rows = 2, visibleWhen = OptionCondition.Any(
                EXPORTING, EXTRACTING_PRIVATE, CREATING_BUNDLE, OptionCondition.Equals(ACTION, DELETE, RENAME, CHANGE_KEY_PASSWORD, IMPORT_PASSWORD),
                OptionCondition.All(MIGRATING, OptionCondition.Equals(SCOPE, SINGLE))
            )),
            UtilityOption.TextField(NEW_ALIAS, text("option.newAlias"), "", false, rows = 2,
                visibleWhen = OptionCondition.Equals(ACTION, RENAME)),
            UtilityOption.Toggle(CONFIRM_CHANGE, text("option.confirmChange"), false, MANAGING, oneShot = true),
            UtilityOption.Toggle(CONFIRM_EXTRACT, text("option.confirmExtract"), false, EXTRACTING_PRIVATE, oneShot = true),
            UtilityOption.TextField(EXTRACT_PASSWORD, text("option.extractPassword"), "", false, secret = true, visibleWhen = EXTRACTING_PRIVATE),
            UtilityOption.TextField(REPEAT_EXTRACT_PASSWORD, text("option.repeatExtractPassword"), "", false, secret = true, visibleWhen = EXTRACTING_PRIVATE),
            UtilityOption.TextField(BUNDLE_CHAIN, text("option.bundleChain"), "", false, rows = 5, visibleWhen = CREATING_BUNDLE),
            UtilityOption.TextField(BUNDLE_INPUT_PASSWORD, text("option.bundleInputPassword"), "", false, secret = true, visibleWhen = CREATING_BUNDLE),
            UtilityOption.TextField(BUNDLE_PASSWORD, text("option.bundlePassword"), "", false, secret = true, visibleWhen = CREATING_BUNDLE),
            UtilityOption.TextField(REPEAT_BUNDLE_PASSWORD, text("option.repeatBundlePassword"), "", false, secret = true, visibleWhen = CREATING_BUNDLE),
            UtilityOption.Toggle(CONFIRM_BUNDLE, text("option.confirmBundle"), false, CREATING_BUNDLE, oneShot = true),
            UtilityOption.TextField(NEW_PASSWORD, text("option.newPassword"), "", false, secret = true, visibleWhen = CHANGING_PASSWORD),
            UtilityOption.TextField(REPEAT_PASSWORD, text("option.repeatPassword"), "", false, secret = true, visibleWhen = CHANGING_PASSWORD),
            UtilityOption.Choice(IMPORT_FORMAT, text("option.importFormat"), listOf(PBE, UTF8), PBE, IMPORTING_PASSWORD, rawLabels = true),
            UtilityOption.TextField(IMPORT_VALUE, text("option.importValue"), "", false, secret = true, visibleWhen = IMPORTING_PASSWORD),
            UtilityOption.TextField(REPEAT_IMPORT_VALUE, text("option.repeatImportValue"), "", false, secret = true, visibleWhen = IMPORTING_PASSWORD),
            UtilityOption.Choice(FORMAT, text("option.format"), listOf(PEM, DER), PEM, EXPORTING, rawLabels = true),
            UtilityOption.Toggle(CHAIN, text("option.chain"), false, OptionCondition.Equals(ACTION, LIST, INSPECT_URI, EXPORT)),
            UtilityOption.Toggle(INCLUDE_PEM, text("option.includePem"), false, OptionCondition.Equals(ACTION, LIST, INSPECT_URI, INSPECT_BAGS)),
            UtilityOption.Toggle(INCLUDE_KEY_INFO, text("option.includeKeyInfo"), false, OptionCondition.Equals(ACTION, LIST, INSPECT_URI)),
            UtilityOption.Choice(SCOPE, text("option.scope"), listOf(ALL, SINGLE), ALL, MIGRATING),
            UtilityOption.Choice(DESTINATION_TYPE, text("option.destinationType"), listOf(JKS, PKCS12), PKCS12, MIGRATING, rawLabels = true),
            UtilityOption.TextField(SOURCE_KEY_PASSWORD, text("option.sourceKeyPassword"), "", false, secret = true,
                visibleWhen = OptionCondition.Any(MIGRATING, MANAGING, EXTRACTING_PRIVATE, INSPECTING_KEYS)),
            UtilityOption.TextField(SOURCE_KEY_PASSWORDS, text("option.sourceKeyPasswords"), "", false, secret = true,
                visibleWhen = OptionCondition.Any(MIGRATING, MANAGING, INSPECTING_KEYS)),
            UtilityOption.TextField(DESTINATION_PASSWORD, text("option.destinationPassword"), "", false, secret = true, visibleWhen = MIGRATING),
            UtilityOption.TextField(DESTINATION_KEY_PASSWORD, text("option.destinationKeyPassword"), "", false, secret = true, visibleWhen = MIGRATING)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        sensitiveInput = true,
        autoRunWhen = OptionCondition.Not(OptionCondition.Any(EXTRACTING_PRIVATE, CREATING_BUNDLE, OptionCondition.Equals(ACTION, INSPECT_URI, INSPECT_BAGS))),
        inputOptionalWhen = OptionCondition.Equals(ACTION, INSPECT_URI),
        keywords = listOf("keystore", "jks", "pkcs12", "p12", "certificate", "alias", "export"),
        examples = listOf(
            UtilityExample("sample", "utility.keystore.example.sample.title", "", null,
                mapOf(TYPE to JKS, PASSWORD to SAMPLE_PASSWORD), ExampleBinary("sample.jks", sample.copyOf()))
        )
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val options = request.options
        val action = options[ACTION] ?: LIST
        val type = options[TYPE] ?: PKCS12
        val format = options[FORMAT] ?: PEM
        for ((key, value, allowed) in listOf(
            Triple(ACTION, action, listOf(LIST, INSPECT_URI, INSPECT_BAGS, EXPORT, EXTRACT_PRIVATE, CREATE_BUNDLE, MIGRATE, DELETE, RENAME, CHANGE_STORE_PASSWORD, CHANGE_KEY_PASSWORD, IMPORT_PASSWORD)),
            Triple(TYPE, type, listOf(JKS, PKCS12)),
            Triple(FORMAT, format, listOf(PEM, DER)),
            Triple(IMPORT_FORMAT, options[IMPORT_FORMAT] ?: PBE, listOf(PBE, UTF8)),
            Triple(SCOPE, options[SCOPE] ?: ALL, listOf(ALL, SINGLE)),
            Triple(DESTINATION_TYPE, options[DESTINATION_TYPE] ?: PKCS12, listOf(JKS, PKCS12))
        )) {
            if (value !in allowed) return listOf(UtilityFinding(key, Messages.text("option.invalid.choice"), allowed, null))
        }
        for (key in listOf(CHAIN, INCLUDE_PEM, INCLUDE_KEY_INFO, CONFIRM_CHANGE, CONFIRM_EXTRACT, CONFIRM_BUNDLE)) {
            if (options[key] != null && options[key] !in listOf("true", "false")) {
                return listOf(UtilityFinding(key, Messages.text("option.invalid.toggle"), listOf("true", "false"), null))
            }
        }
        val sourceInput = if (action == INSPECT_URI) options[URI].orEmpty().toByteArray(request.charset) else request.input
        if (sourceInput.isEmpty()) return listOf(UtilityFinding(null, text("error.empty"), emptyList(), null))
        if (sourceInput.size > MAX_INPUT_BYTES) return listOf(UtilityFinding(null, text("error.size"), emptyList(), null))
        if (action == INSPECT_URI) {
            try {
                KeystoreUriSource.validate(sourceInput, request.charset)
            } catch (failure: IllegalArgumentException) {
                return listOf(UtilityFinding(null, failure.message ?: text("error.uri"), emptyList(), null))
            }
        }
        if (action == INSPECT_BAGS && type != PKCS12) return listOf(UtilityFinding(TYPE, text("error.inspectBagsType"), listOf(PKCS12), null))
        if (action == CREATE_BUNDLE) {
            if (request.input.size > 1_000_000) return listOf(UtilityFinding(null, text("error.bundleKey"), emptyList(), null))
            if (!validNewAlias(options[ALIAS].orEmpty())) return listOf(UtilityFinding(ALIAS, text("error.newAlias"), emptyList(), null))
            if (options[BUNDLE_CHAIN].isNullOrBlank() || options[BUNDLE_CHAIN].orEmpty().length > 8_000_000) {
                return listOf(UtilityFinding(BUNDLE_CHAIN, text("error.bundleChain"), emptyList(), null))
            }
            if (options[CONFIRM_BUNDLE] != "true") return listOf(UtilityFinding(CONFIRM_BUNDLE, text("error.confirmBundle"), emptyList(), null))
            if (options[BUNDLE_PASSWORD].isNullOrEmpty()) return listOf(UtilityFinding(BUNDLE_PASSWORD, text("error.bundlePassword"), emptyList(), null))
            if (options[BUNDLE_PASSWORD] != options[REPEAT_BUNDLE_PASSWORD]) {
                return listOf(UtilityFinding(REPEAT_BUNDLE_PASSWORD, text("error.repeatBundlePassword"), emptyList(), null))
            }
        }
        if (action == EXPORT && format == DER && options[CHAIN] == "true") {
            return listOf(UtilityFinding(CHAIN, text("error.derChain"), emptyList(), null))
        }
        if (action == EXTRACT_PRIVATE) {
            if (options[CONFIRM_EXTRACT] != "true") return listOf(UtilityFinding(CONFIRM_EXTRACT, text("error.confirmExtract"), emptyList(), null))
            if (options[EXTRACT_PASSWORD].isNullOrEmpty()) return listOf(UtilityFinding(EXTRACT_PASSWORD, text("error.extractPassword"), emptyList(), null))
            if (options[EXTRACT_PASSWORD] != options[REPEAT_EXTRACT_PASSWORD]) {
                return listOf(UtilityFinding(REPEAT_EXTRACT_PASSWORD, text("error.repeatExtractPassword"), emptyList(), null))
            }
        }
        if (action in listOf(DELETE, RENAME, CHANGE_STORE_PASSWORD, CHANGE_KEY_PASSWORD, IMPORT_PASSWORD) && options[CONFIRM_CHANGE] != "true") {
            return listOf(UtilityFinding(CONFIRM_CHANGE, text("error.confirmChange"), emptyList(), null))
        }
        if (action == RENAME && !validNewAlias(options[NEW_ALIAS].orEmpty())) {
            return listOf(UtilityFinding(NEW_ALIAS, text("error.newAlias"), emptyList(), null))
        }
        if (action in listOf(CHANGE_STORE_PASSWORD, CHANGE_KEY_PASSWORD, IMPORT_PASSWORD)) {
            if (options[NEW_PASSWORD].isNullOrEmpty()) {
                return listOf(UtilityFinding(NEW_PASSWORD, text("error.newPassword"), emptyList(), null))
            }
            if (action == IMPORT_PASSWORD) {
                if (type != PKCS12) return listOf(UtilityFinding(TYPE, text("error.importType"), listOf(PKCS12), null))
                if (!validNewAlias(options[ALIAS].orEmpty())) {
                    return listOf(UtilityFinding(ALIAS, text("error.newAlias"), emptyList(), null))
                }
                val value = options[IMPORT_VALUE].orEmpty()
                if (value.isEmpty() || value.length > 4096 || value.codePoints().anyMatch { it in 0xD800..0xDFFF }) {
                    return listOf(UtilityFinding(IMPORT_VALUE, text("error.importValue"), emptyList(), null))
                }
                if ((options[IMPORT_FORMAT] ?: PBE) == PBE && value.any { it !in ' '..'~' }) {
                    return listOf(UtilityFinding(IMPORT_VALUE, text("error.importAscii"), emptyList(), null))
                }
                if (value != options[REPEAT_IMPORT_VALUE]) {
                    return listOf(UtilityFinding(REPEAT_IMPORT_VALUE, text("error.repeatImportValue"), emptyList(), null))
                }
            }
            if (options[NEW_PASSWORD] != options[REPEAT_PASSWORD]) {
                return listOf(UtilityFinding(REPEAT_PASSWORD, text("error.repeatPassword"), emptyList(), null))
            }
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        checkCancelled(request.cancellation)
        if (request.options[ACTION] == CREATE_BUNDLE) return KeystoreBundleCreator.create(request)
        if (request.options[ACTION] == INSPECT_BAGS) return Pkcs12BagInspector.inspect(request)
        val input = if (request.options[ACTION] == INSPECT_URI) {
            KeystoreUriSource.read(request.options[URI].orEmpty().toByteArray(request.charset), request.charset, request.cancellation)
        } else request.input
        val type = request.options[TYPE] ?: PKCS12
        val password = request.options[PASSWORD].orEmpty().toCharArray()
        val store = KeyStore.getInstance(type)
        try {
            if (!matchesType(input, type)) throw IllegalArgumentException(text("error.format", type))
            try {
                store.load(ByteArrayInputStream(input), password)
            } catch (failure: IOException) {
                throw IllegalArgumentException(text("error.open"), failure)
            }
        } finally {
            password.fill('\u0000')
        }
        checkCancelled(request.cancellation)
        return when (request.options[ACTION] ?: LIST) {
            LIST -> list(store, type, request)
            EXPORT -> export(store, type, request)
            EXTRACT_PRIVATE -> KeystorePrivateExport.extract(store, type, request)
            MIGRATE -> KeystoreMigration.migrate(store, type, request)
            else -> KeystoreManagement.modify(store, type, request)
        }
    }

    override fun supportsStreaming(): Boolean = false

    private fun list(store: KeyStore, type: String, request: UtilityRequest): UtilityResult {
        val includeChain = request.options[CHAIN] == "true"
        val includePem = request.options[INCLUDE_PEM] == "true"
        val aliases = store.aliases().toList().sorted()
        val includeKeys = request.options[INCLUDE_KEY_INFO] == "true"
        val overrides = if (includeKeys) KeystoreMigration.passwordOverrides(request.options[SOURCE_KEY_PASSWORDS].orEmpty()) else emptyMap()
        require(overrides.keys.all { it in aliases && store.isKeyEntry(it) }) { text("error.passwordAliases") }
        val entries = aliases.map { alias ->
            checkCancelled(request.cancellation)
            val certificates = certificates(store, alias, includeChain)
            linkedMapOf<String, Any?>(
                "alias" to alias,
                "type" to entryType(store, alias),
                "created" to store.getCreationDate(alias)?.toInstant()?.toString(),
                "certificates" to certificates.map { cert ->
                    checkCancelled(request.cancellation)
                    certificateDetails(cert, includePem)
                }
            ).apply {
                if (includeKeys && store.isKeyEntry(alias)) {
                    val password = (overrides[alias] ?: request.options[SOURCE_KEY_PASSWORD].orEmpty()).toCharArray()
                    val entry = try {
                        KeystoreMigration.withPassword(password) { store.getEntry(alias, it) }
                    } catch (failure: UnrecoverableEntryException) {
                        throw IllegalArgumentException(text("error.entryPassword"), failure)
                    } finally {
                        password.fill('\u0000')
                    }
                    val key = when (entry) {
                        is KeyStore.PrivateKeyEntry -> entry.privateKey
                        is KeyStore.SecretKeyEntry -> entry.secretKey
                        else -> throw IllegalArgumentException(text("error.unsupportedEntry"))
                    }
                    put("key", mapOf("algorithm" to key.algorithm, "format" to key.format))
                }
            }
        }
        val output = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(mapOf("type" to type, "entries" to entries))
        return UtilityResult(encode(output, request.charset), SyntaxStyle.JSON,
            mapOf("type" to type, "entries" to entries.size.toString()), warnings(type),
            PreviewModel.KeyValueTable(listOf(text("row.type") to type, text("row.entries") to entries.size.toString())))
    }

    private fun export(store: KeyStore, type: String, request: UtilityRequest): UtilityResult {
        val alias = request.options[ALIAS].orEmpty()
        require(store.containsAlias(alias)) { text("error.aliasMissing") }
        val chain = certificates(store, alias, request.options[CHAIN] == "true")
        require(chain.isNotEmpty()) { text("error.noCertificate") }
        val format = request.options[FORMAT] ?: PEM
        val details = mapOf("type" to type, "alias" to alias, "certificates" to chain.size.toString(), "format" to format)
        return if (format == DER) {
            UtilityResult(chain.single().encoded, SyntaxStyle.NONE, details, warnings(type), null,
                OutputKind.BINARY, "cer", "application/pkix-cert")
        } else {
            val output = chain.joinToString("") {
                checkCancelled(request.cancellation)
                pem(it)
            }
            UtilityResult(encode(output, request.charset), SyntaxStyle.NONE, details, warnings(type), null,
                OutputKind.TEXT, "pem", "application/x-pem-file")
        }
    }

    private fun entryType(store: KeyStore, alias: String): String = when {
        store.entryInstanceOf(alias, KeyStore.PrivateKeyEntry::class.java) -> "PrivateKeyEntry"
        store.entryInstanceOf(alias, KeyStore.SecretKeyEntry::class.java) -> "SecretKeyEntry"
        store.entryInstanceOf(alias, KeyStore.TrustedCertificateEntry::class.java) -> "trustedCertEntry"
        else -> "Unknown"
    }

    private fun certificates(store: KeyStore, alias: String, full: Boolean): List<Certificate> {
        val chain = store.getCertificateChain(alias)?.toList()
            ?: listOfNotNull(store.getCertificate(alias))
        return if (full) chain else chain.take(1)
    }

    private fun certificateDetails(cert: Certificate, includePem: Boolean): Map<String, Any> = buildMap {
        put("type", cert.type)
        if (cert is X509Certificate) {
            put("subject", cert.subjectX500Principal.name)
            put("issuer", cert.issuerX500Principal.name)
            put("notBefore", cert.notBefore.toInstant().toString())
            put("notAfter", cert.notAfter.toInstant().toString())
        }
        put("sha256", MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it.toInt() and 0xff) })
        if (includePem) put("pem", pem(cert))
    }

    private fun matchesType(bytes: ByteArray, type: String): Boolean =
        if (type == JKS) bytes.size >= 4 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xed.toByte() &&
            bytes[2] == 0xfe.toByte() && bytes[3] == 0xed.toByte()
        else bytes.isNotEmpty() && bytes[0] == 0x30.toByte()

    private fun warnings(type: String): List<String> =
        listOf(text("warning.trust")) + if (type == PKCS12) listOf(text("warning.integrity")) else emptyList()

    private fun encode(text: String, charset: Charset): ByteArray {
        val buffer = charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text))
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }

    companion object {
        const val ID = "keystore"
        const val ACTION = "action"
        const val TYPE = "type"
        const val PASSWORD = "password"
        const val ALIAS = "alias"
        const val NEW_ALIAS = "newAlias"
        const val CONFIRM_CHANGE = "confirmChange"
        const val CONFIRM_EXTRACT = "confirmExtract"
        const val EXTRACT_PASSWORD = "extractPassword"
        const val REPEAT_EXTRACT_PASSWORD = "repeatExtractPassword"
        const val BUNDLE_CHAIN = "bundleChain"
        const val BUNDLE_INPUT_PASSWORD = "bundleInputPassword"
        const val BUNDLE_PASSWORD = "bundlePassword"
        const val REPEAT_BUNDLE_PASSWORD = "repeatBundlePassword"
        const val CONFIRM_BUNDLE = "confirmBundle"
        const val NEW_PASSWORD = "newPassword"
        const val REPEAT_PASSWORD = "repeatPassword"
        const val IMPORT_VALUE = "importValue"
        const val REPEAT_IMPORT_VALUE = "repeatImportValue"
        const val IMPORT_FORMAT = "importFormat"
        const val FORMAT = "format"
        const val CHAIN = "chain"
        const val INCLUDE_PEM = "includePem"
        const val INCLUDE_KEY_INFO = "includeKeyInfo"
        const val SCOPE = "scope"
        const val DESTINATION_TYPE = "destinationType"
        const val SOURCE_KEY_PASSWORD = "sourceKeyPassword"
        const val SOURCE_KEY_PASSWORDS = "sourceKeyPasswords"
        const val URI = "uri"
        const val DESTINATION_PASSWORD = "destinationPassword"
        const val DESTINATION_KEY_PASSWORD = "destinationKeyPassword"
        const val LIST = "list"
        const val INSPECT_URI = "inspectUri"
        const val INSPECT_BAGS = "inspectBags"
        const val EXPORT = "export"
        const val EXTRACT_PRIVATE = "extractPrivate"
        const val CREATE_BUNDLE = "createBundle"
        const val MIGRATE = "migrate"
        const val DELETE = "delete"
        const val RENAME = "rename"
        const val CHANGE_STORE_PASSWORD = "changeStorePassword"
        const val CHANGE_KEY_PASSWORD = "changeKeyPassword"
        const val IMPORT_PASSWORD = "importPassword"
        const val PBE = "PBE"
        const val UTF8 = "UTF8"
        const val ALL = "all"
        const val SINGLE = "single"
        const val JKS = "JKS"
        const val PKCS12 = "PKCS12"
        const val PEM = "PEM"
        const val DER = "DER"
        private const val SAMPLE_PASSWORD = "changeit"
        private const val MAX_INPUT_BYTES = 16_000_000
        private val EXPORTING = OptionCondition.Equals(ACTION, EXPORT)
        private val EXTRACTING_PRIVATE = OptionCondition.Equals(ACTION, EXTRACT_PRIVATE)
        private val CREATING_BUNDLE = OptionCondition.Equals(ACTION, CREATE_BUNDLE)
        private val MIGRATING = OptionCondition.Equals(ACTION, MIGRATE)
        private val MANAGING = OptionCondition.Equals(ACTION, DELETE, RENAME, CHANGE_STORE_PASSWORD, CHANGE_KEY_PASSWORD, IMPORT_PASSWORD)
        private val CHANGING_PASSWORD = OptionCondition.Equals(ACTION, CHANGE_STORE_PASSWORD, CHANGE_KEY_PASSWORD, IMPORT_PASSWORD)
        private val IMPORTING_PASSWORD = OptionCondition.Equals(ACTION, IMPORT_PASSWORD)
        private val INSPECTING_KEYS = OptionCondition.All(OptionCondition.Equals(ACTION, LIST, INSPECT_URI), OptionCondition.IsTrue(INCLUDE_KEY_INFO))
        private val mapper = JsonMapper.builder().build()
        private val sample: ByteArray by lazy {
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(ExampleSamples.CERTIFICATE.toByteArray(Charsets.US_ASCII)))
            val store = KeyStore.getInstance(JKS)
            store.load(null, null)
            store.setCertificateEntry("sample", certificate)
            val password = SAMPLE_PASSWORD.toCharArray()
            try {
                ByteArrayOutputStream().also { store.store(it, password) }.toByteArray()
            } finally {
                password.fill('\u0000')
            }
        }
        internal fun validNewAlias(alias: String): Boolean =
            alias.isNotBlank() && alias.length <= 4096 &&
                alias.codePoints().noneMatch { it in 0xD800..0xDFFF }
        internal fun pem(cert: Certificate): String {
            require(cert.type.equals("X.509", ignoreCase = true)) { text("error.certificateType", cert.type) }
            val encoded = Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte())).encodeToString(cert.encoded)
            return "-----BEGIN CERTIFICATE-----\n$encoded\n-----END CERTIFICATE-----\n"
        }
        private fun text(key: String, vararg args: Any) = Messages.text("utility.$ID.$key", *args)
        private fun checkCancelled(cancellation: CancellationToken) {
            if (cancellation.cancelled) throw CancellationException(ID)
        }
    }
}
