package com.sk.devutils.util.pdf

import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.SignatureInterface
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm
import org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import org.apache.pdfbox.pdfwriter.compress.CompressParameters
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.cert.X509CRLHolder
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.SignerInformationStore
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openssl.PEMEncryptedKeyPair
import org.bouncycastle.openssl.PEMKeyPair
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import org.bouncycastle.openssl.jcajce.JceOpenSSLPKCS8DecryptorProviderBuilder
import org.bouncycastle.openssl.jcajce.JcePEMDecryptorProviderBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.pkcs.PKCS8EncryptedPrivateKeyInfo
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertPathBuilder
import java.security.cert.CertStore
import java.security.cert.CollectionCertStoreParameters
import java.security.cert.PKIXBuilderParameters
import java.security.cert.PKIXCertPathBuilderResult
import java.security.cert.TrustAnchor
import java.security.cert.X509CertSelector
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date

class PdfSecurityTool(private val limits: PdfDocumentLimits = PdfDocumentLimits.DEFAULT) : Utility {

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = "PDF Security",
        category = UtilityCategory.PDF,
        summary = "Encrypt, decrypt and sign PDFs, change passwords, show permissions and verify signatures",
        inputKind = InputKind.BINARY,
        options = listOf(
            UtilityOption.Choice(ACTION, "Action", ACTIONS, ACTION_ENCRYPT, rawLabels = true),
            PdfPasswordOption.option("Current PDF password"),
            UtilityOption.TextField(
                NEW_USER_PASSWORD, "User password (opens the document)", "", required = false, secret = true,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_ENCRYPT, ACTION_CHANGE_PASSWORDS)
            ),
            UtilityOption.TextField(
                NEW_OWNER_PASSWORD, "Owner password (lifts restrictions)", "", required = false, secret = true,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_ENCRYPT, ACTION_CHANGE_PASSWORDS)
            ),
            UtilityOption.Choice(
                STRENGTH, "Encryption strength", STRENGTHS, STRENGTH_AES_256,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_ENCRYPT, ACTION_CHANGE_PASSWORDS), rawLabels = true
            ),
            UtilityOption.MultiChoice(
                PERMISSIONS, "Allowed permissions", PERMISSION_NAMES, PERMISSION_NAMES,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_ENCRYPT, ACTION_CHANGE_PASSWORDS), rawLabels = true
            ),
            UtilityOption.TextField(
                KEYSTORE_PASSWORD, "Keystore or key password", "", required = false, secret = true,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_SIGN)
            ),
            UtilityOption.TextField(REASON, "Reason", "", required = false, visibleWhen = OptionCondition.Equals(ACTION, ACTION_SIGN)),
            UtilityOption.TextField(LOCATION, "Location", "", required = false, visibleWhen = OptionCondition.Equals(ACTION, ACTION_SIGN)),
            UtilityOption.TextField(CONTACT, "Contact", "", required = false, visibleWhen = OptionCondition.Equals(ACTION, ACTION_SIGN)),
            UtilityOption.Toggle(VISIBLE, "Visible signature", false, OptionCondition.Equals(ACTION, ACTION_SIGN)),
            UtilityOption.IntRange(
                PAGE, "Signature page", 1, MAX_PAGE, 1,
                visibleWhen = OptionCondition.All(OptionCondition.Equals(ACTION, ACTION_SIGN), OptionCondition.IsTrue(VISIBLE))
            ),
            UtilityOption.TextField(
                RECT, "Signature rectangle in points (x,y,width,height from lower left)", DEFAULT_RECT, required = false,
                visibleWhen = OptionCondition.All(OptionCondition.Equals(ACTION, ACTION_SIGN), OptionCondition.IsTrue(VISIBLE))
            ),
            UtilityOption.Choice(
                PROFILE, "Signature profile", PdfPades.PROFILES, PdfPades.CMS,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_SIGN), rawLabels = true
            ),
            UtilityOption.TextField(
                TSA_URL, "Timestamp authority URL (RFC 3161; required for B-T, B-LT and B-LTA)", "", required = false,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_SIGN, ACTION_ADD_VALIDATION)
            ),
            UtilityOption.IntRange(
                TSA_TIMEOUT, "Timestamp timeout (seconds)", 1, MAX_TIMEOUT, DEFAULT_TIMEOUT,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_SIGN, ACTION_ADD_VALIDATION)
            ),
            UtilityOption.Toggle(
                DOCUMENT_TIMESTAMP, "Add a document timestamp (B-LTA)", false,
                OptionCondition.Equals(ACTION, ACTION_ADD_VALIDATION)
            ),
            UtilityOption.Toggle(
                CHECK_REVOCATION, "Check revocation (OCSP and CRL)", false, OptionCondition.Equals(ACTION, ACTION_VERIFY)
            ),
            UtilityOption.Choice(
                REVOCATION_POLICY, "Revocation policy", RevocationPolicy.entries.map { it.label }, RevocationPolicy.SOFT_FAIL.label,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_SIGN, ACTION_VERIFY, ACTION_ADD_VALIDATION), rawLabels = true
            ),
            UtilityOption.Toggle(
                OFFLINE, "Offline mode (embedded validation data and cache only)", false,
                OptionCondition.Equals(ACTION, ACTION_SIGN, ACTION_VERIFY, ACTION_ADD_VALIDATION)
            ),
            UtilityOption.IntRange(
                REVOCATION_TIMEOUT, "Revocation request timeout (seconds)", 1, MAX_TIMEOUT, PdfNetwork.DEFAULT_TIMEOUT_SECONDS,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_SIGN, ACTION_VERIFY, ACTION_ADD_VALIDATION)
            ),
            UtilityOption.Toggle(
                CONFIRM_HTTP, "Allow plain HTTP requests to OCSP, CRL and timestamp servers", false,
                OptionCondition.Equals(ACTION, ACTION_SIGN, ACTION_VERIFY, ACTION_ADD_VALIDATION)
            ),
            UtilityOption.Toggle(
                CONFIRM_PRIVATE, "Allow requests to internal addresses", false,
                OptionCondition.Equals(ACTION, ACTION_SIGN, ACTION_VERIFY, ACTION_ADD_VALIDATION)
            ),
            UtilityOption.TextField(
                TRUSTED_ROOTS, "Trusted root certificates (PEM)", "", required = false, rows = 5,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_VERIFY)
            ),
            UtilityOption.TextField(TARGET, "Output file path (optional)", "", required = false),
            UtilityOption.Toggle(OVERWRITE, "Overwrite an existing output file", false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = true,
        sensitiveInput = false,
        secondaryInputOptional = true
    )

    override fun supportsStreaming(): Boolean = false

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val action = request.options[ACTION] ?: ACTION_ENCRYPT
        if (action !in ACTIONS) return listOf(UtilityFinding(ACTION, "Unknown action '$action'", ACTIONS, null))
        if (action == ACTION_CLEAR_CACHE) return emptyList()
        if (request.input.isEmpty()) return listOf(UtilityFinding(null, "No PDF input given", emptyList(), null))
        return try {
            Closer().use { plan(request, action, it) }
            emptyList()
        } catch (e: OptionProblem) {
            listOf(UtilityFinding(e.key, e.message.orEmpty(), emptyList(), null))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val action = request.options[ACTION] ?: ACTION_ENCRYPT
        if (action == ACTION_CLEAR_CACHE) {
            val cleared = RevocationCache.SHARED.size
            RevocationCache.SHARED.clear()
            return text("Revocation_Cache cleared ($cleared entries removed)", mapOf("cleared" to cleared.toString()))
        }
        val result = Closer().use { closer ->
            val operation = try {
                request.progress.report(PROGRESS_OPENED)
                plan(request, action, closer)
            } catch (e: OptionProblem) {
                throw IllegalArgumentException(e.message, e)
            }
            try {
                operation.invoke()
            } catch (e: OptionProblem) {
                throw IllegalArgumentException(e.message, e)
            }
        }
        targetOf(request)?.let { Files.write(it, result.output) }
        request.progress.report(PROGRESS_DONE)
        return result
    }

    private fun targetOf(request: UtilityRequest): Path? {
        val raw = request.options[TARGET].orEmpty().trim()
        return if (raw.isEmpty()) null else Paths.get(raw)
    }

    private fun plan(request: UtilityRequest, action: String, closer: Closer): () -> UtilityResult {
        targetOf(request)?.let { target ->
            if (Files.exists(target) && request.options[OVERWRITE] != "true") {
                throw OptionProblem(TARGET, "Output file '$target' already exists; choose another name or enable overwrite")
            }
        }
        val document = closer.add(open(request.input, PdfPasswordOption.passwordFrom(request)))
        return when (action) {
            ACTION_ENCRYPT, ACTION_CHANGE_PASSWORDS -> planEncrypt(request, document, action)
            ACTION_DECRYPT -> planDecrypt(document)
            ACTION_PERMISSIONS -> ({ permissions(document) })
            ACTION_SIGN -> planSign(request, document)
            ACTION_ADD_VALIDATION -> planAddValidation(request, document)
            else -> planVerify(request, document)
        }
    }

    private fun open(bytes: ByteArray, password: String): PDDocument =
        when (val opened = PdfPasswordOption.open(bytes, password, limits)) {
            is PdfOpenResult.Opened -> opened.document
            is PdfOpenResult.Rejected -> throw OptionProblem(opened.finding.optionKey, opened.finding.reason)
        }

    private fun planEncrypt(request: UtilityRequest, document: PDDocument, action: String): () -> UtilityResult {
        val options = request.options
        if (action == ACTION_CHANGE_PASSWORDS && !document.isEncrypted) {
            throw OptionProblem(null, "The document is not encrypted; use Encrypt instead")
        }
        val user = options[NEW_USER_PASSWORD].orEmpty()
        val owner = options[NEW_OWNER_PASSWORD].orEmpty()
        val strength = options[STRENGTH] ?: STRENGTH_AES_256
        if (strength !in STRENGTHS) throw OptionProblem(STRENGTH, "Unknown encryption strength '$strength'")
        if (user.isEmpty() && owner.isEmpty()) {
            throw OptionProblem(NEW_USER_PASSWORD, "Enter a user password, an owner password, or both")
        }
        val selected = permissionSelection(options)
        val restricted = selected.size < PERMISSION_NAMES.size
        return {
            val ownerUsed = owner.ifEmpty { if (restricted || user.isEmpty()) randomPassword() else user }
            val permission = AccessPermission()
            permission.setCanPrint("print" in selected)
            permission.setCanPrintFaithful("print" in selected)
            permission.setCanExtractContent("copy" in selected)
            permission.setCanModify("modify" in selected)
            permission.setCanModifyAnnotations("annotate" in selected)
            permission.setCanFillInForm("fillForms" in selected)
            permission.setCanExtractForAccessibility("accessibility" in selected)
            permission.setCanAssembleDocument("assemble" in selected)
            val policy = StandardProtectionPolicy(ownerUsed, user, permission)
            policy.encryptionKeyLength = if (strength == STRENGTH_AES_128) KEY_128 else KEY_256
            policy.isPreferAES = true
            document.protect(policy)
            val warnings = if (owner.isEmpty()) {
                listOf("No owner password given; a random owner password was set and discarded, so the restrictions cannot be lifted with a password")
            } else {
                emptyList()
            }
            pdf(
                save(document),
                mapOf(
                    "encryption" to strength,
                    "userPassword" to if (user.isEmpty()) "none" else "set",
                    "ownerPassword" to if (owner.isEmpty()) "random" else "set",
                    "permissions" to selected.joinToString(",")
                ),
                warnings, if (action == ACTION_ENCRYPT) "encrypted.pdf" else "repassworded.pdf"
            )
        }
    }

    private fun permissionSelection(options: Map<String, String>): List<String> {
        val entries = options[PERMISSIONS]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: PERMISSION_NAMES
        val unknown = entries.filter { it !in PERMISSION_NAMES }
        if (unknown.isNotEmpty()) throw OptionProblem(PERMISSIONS, "Unknown permission '${unknown.first()}'")
        return PERMISSION_NAMES.filter { it in entries }
    }

    private fun randomPassword(): String {
        val bytes = ByteArray(RANDOM_PASSWORD_BYTES)
        SecureRandom().nextBytes(bytes)
        return Base64.getEncoder().encodeToString(bytes)
    }

    private fun planDecrypt(document: PDDocument): () -> UtilityResult {
        if (!document.isEncrypted) throw OptionProblem(null, "The document is not encrypted")
        return {
            document.isAllSecurityToBeRemoved = true
            pdf(save(document), mapOf("decrypted" to "true"), emptyList(), "decrypted.pdf")
        }
    }

    private fun permissions(document: PDDocument): UtilityResult {
        if (!document.isEncrypted) {
            return text("The document is not encrypted; all operations are allowed", mapOf("encrypted" to "false"))
        }
        val encryption = document.encryption
        val permission = AccessPermission(encryption.permissions)
        val method = runCatching { encryption.stdCryptFilterDictionary?.cryptFilterMethod?.name }.getOrNull()
            ?: if (encryption.version < 4) "RC4" else "unknown"
        val rows = linkedMapOf(
            "print" to permission.canPrint(),
            "printHighQuality" to permission.canPrintFaithful(),
            "copy" to permission.canExtractContent(),
            "modify" to permission.canModify(),
            "annotate" to permission.canModifyAnnotations(),
            "fillForms" to permission.canFillInForm(),
            "accessibility" to permission.canExtractForAccessibility(),
            "assemble" to permission.canAssembleDocument()
        )
        val ownerAccess = document.currentAccessPermission.isOwnerPermission
        val body = buildString {
            appendLine("Encrypted: yes")
            appendLine("Algorithm: $method, key length ${encryption.length} bits, revision ${encryption.revision}")
            appendLine("Opened with: ${if (ownerAccess) "owner password" else "user password"}")
            rows.forEach { (name, allowed) -> appendLine("${name.padEnd(PAD)}${if (allowed) "allowed" else "denied"}") }
        }
        val details = mapOf("encrypted" to "true", "algorithm" to method, "keyLength" to encryption.length.toString()) +
            rows.mapKeys { "permission.${it.key}" }.mapValues { it.value.toString() }
        return text(body, details)
    }

    private fun planSign(request: UtilityRequest, document: PDDocument): () -> UtilityResult {
        val options = request.options
        if (document.isEncrypted) throw OptionProblem(null, "Decrypt the document before signing it")
        val keyBytes = request.secondaryInput?.takeIf { it.isNotEmpty() }
            ?: throw OptionProblem(null, "Supply the PKCS#12 keystore or PEM certificate and key as the second input")
        val signing = SigningKey.load(keyBytes, options[KEYSTORE_PASSWORD].orEmpty())
        val visible = options[VISIBLE] == "true"
        val pageNumber = options[PAGE]?.trim()?.toIntOrNull() ?: 1
        var rect: PDRectangle? = null
        if (visible) {
            if (pageNumber !in 1..document.numberOfPages) {
                throw OptionProblem(PAGE, "Page $pageNumber is outside the document, which has ${document.numberOfPages} pages")
            }
            rect = parseRect(options[RECT].orEmpty().ifBlank { DEFAULT_RECT }, document.getPage(pageNumber - 1).mediaBox)
        }
        val profile = options[PROFILE] ?: PdfPades.CMS
        if (profile !in PdfPades.PROFILES) throw OptionProblem(PROFILE, "Unknown signature profile '$profile'")
        val tsa = timestampUrl(options, PdfPades.needsTimestamp(profile), profile)
        val timeoutSeconds = (options[TSA_TIMEOUT]?.trim()?.toIntOrNull() ?: DEFAULT_TIMEOUT).coerceIn(1, MAX_TIMEOUT)
        val network = networkOf(request)
        return {
            sign(request, document, signing, rect, pageNumber - 1, tsa, timeoutSeconds, profile, network)
        }
    }

    private fun timestampUrl(options: Map<String, String>, required: Boolean, subject: String): String {
        val tsa = options[TSA_URL].orEmpty().trim()
        if (tsa.isEmpty()) {
            if (required) {
                throw OptionProblem(TSA_URL, "$subject needs a timestamp authority; enter a Timestamp authority URL (nothing was signed)")
            }
            return tsa
        }
        val uri = runCatching { URI(tsa) }.getOrNull()
        if (uri == null || uri.scheme?.lowercase() !in listOf("http", "https") || uri.host.isNullOrEmpty()) {
            throw OptionProblem(TSA_URL, "The timestamp authority URL must start with http:// or https://")
        }
        return tsa
    }

    private class Network(
        val check: Boolean,
        val offline: Boolean,
        val policy: RevocationPolicy,
        val timeoutSeconds: Int,
        val hook: HttpSafetyHook,
        val cancelled: () -> Boolean
    ) {
        private var client: HttpClientCore? = null

        fun http(): HttpClientCore = client ?: PdfNetwork.client(timeoutSeconds).also { client = it }

        fun httpOrNull(): HttpClientCore? = if (offline) null else http()

        fun checker(
            embedded: ValidationData = ValidationData.EMPTY,
            cmsCrls: List<ByteArray> = emptyList()
        ) = PdfRevocationChecker(httpOrNull(), hook, RevocationCache.SHARED, embedded, cmsCrls, cancelled = cancelled)
    }

    private fun networkOf(request: UtilityRequest): Network {
        val options = request.options
        val policy = RevocationPolicy.of(options[REVOCATION_POLICY]?.trim().takeUnless { it.isNullOrEmpty() } ?: RevocationPolicy.SOFT_FAIL.label)
            ?: throw OptionProblem(REVOCATION_POLICY, "Unknown revocation policy '${options[REVOCATION_POLICY]}'")
        val timeout = (options[REVOCATION_TIMEOUT]?.trim()?.toIntOrNull() ?: PdfNetwork.DEFAULT_TIMEOUT_SECONDS).coerceIn(1, MAX_TIMEOUT)
        return Network(
            options[CHECK_REVOCATION] == "true",
            options[OFFLINE] == "true",
            policy,
            timeout,
            PdfNetwork.hook(options[CONFIRM_HTTP] == "true", options[CONFIRM_PRIVATE] == "true"),
            { request.cancellation.cancelled }
        )
    }

    private fun parseRect(spec: String, mediaBox: PDRectangle): PDRectangle {
        val values = spec.split(',').map { it.trim().toFloatOrNull() }
        if (values.size != 4 || values.any { it == null }) {
            throw OptionProblem(RECT, "Give the rectangle as x,y,width,height in points")
        }
        val (x, y, w, h) = values.map { it!! }
        if (x < 0 || y < 0 || w <= 0 || h <= 0 || x + w > mediaBox.width + EPS || y + h > mediaBox.height + EPS) {
            throw OptionProblem(RECT, "The signature rectangle must lie inside the page, which is ${mediaBox.width} x ${mediaBox.height} points")
        }
        return PDRectangle(x, y, w, h)
    }

    private fun sign(
        request: UtilityRequest,
        document: PDDocument,
        key: SigningKey,
        rect: PDRectangle?,
        pageIndex: Int,
        tsaUrl: String,
        timeoutSeconds: Int,
        profile: String,
        network: Network
    ): UtilityResult {
        val options = request.options
        val warnings = mutableListOf<String>()
        val stamping = tsaUrl.isNotEmpty() && profile != PdfPades.B_B
        if (tsaUrl.isNotEmpty() && profile == PdfPades.B_B) {
            warnings += "The timestamp authority URL was ignored because profile B-B carries no signature timestamp"
        }
        val pades = profile != PdfPades.CMS
        val signature = PDSignature()
        signature.setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
        signature.setSubFilter(if (pades) PDSignature.SUBFILTER_ETSI_CADES_DETACHED else PDSignature.SUBFILTER_ADBE_PKCS7_DETACHED)
        signature.name = key.commonName()
        options[REASON]?.takeIf { it.isNotBlank() }?.let { signature.reason = it }
        options[LOCATION]?.takeIf { it.isNotBlank() }?.let { signature.location = it }
        options[CONTACT]?.takeIf { it.isNotBlank() }?.let { signature.contactInfo = it }
        signature.signDate = java.util.Calendar.getInstance()
        val signatureOptions = SignatureOptions()
        signatureOptions.preferredSignatureSize = if (stamping) TSA_SIGNATURE_SIZE else SignatureOptions.DEFAULT_SIGNATURE_SIZE
        val template = if (rect != null) {
            val lines = listOfNotNull(
                "Digitally signed by ${key.commonName()}",
                "Date: ${java.time.OffsetDateTime.now()}",
                options[REASON]?.takeIf { it.isNotBlank() }?.let { "Reason: $it" },
                options[LOCATION]?.takeIf { it.isNotBlank() }?.let { "Location: $it" }
            )
            signatureOptions.page = pageIndex
            visibleTemplate(document.getPage(pageIndex).mediaBox, rect, lines, uniqueFieldName(document))
        } else {
            null
        }
        template?.let { signatureOptions.setVisualSignature(ByteArrayInputStream(it)) }
        val out = ByteArrayOutputStream()
        val fetch: ((ByteArray) -> ByteArray)? = if (stamping) {
            { data -> PdfTimestamping.fetch(network.http(), network.hook, tsaUrl, data, timeoutSeconds) }
        } else {
            null
        }
        val signer = CmsSigner(key, fetch, pades)
        val before = PdfDss.signatureKeys(request.input).values.toSet()
        signatureOptions.use {
            document.addSignature(signature, signer, signatureOptions)
            document.saveIncremental(out)
        }
        var bytes = out.toByteArray()
        var achieved = when {
            !pades -> PdfPades.CMS
            signer.token != null -> PdfPades.B_T
            else -> PdfPades.B_B
        }
        val missing = mutableListOf<String>()
        if (PdfPades.needsValidationData(profile)) {
            val token = signer.token ?: throw OptionProblem(TSA_URL, "The timestamp token is missing")
            val chains = listOf(key.chain, PdfTimestamping.chainOf(token))
            val collected = PdfPades.collect(chains, network.checker())
            if (collected.revoked.isNotEmpty()) {
                throw OptionProblem(null, "A certificate is revoked, so no file was written: ${collected.revoked.joinToString("; ")}")
            }
            if (collected.missing.isNotEmpty() && network.policy == RevocationPolicy.HARD_FAIL) {
                throw OptionProblem(
                    null, "Validation data could not be obtained (hard-fail), so no file was written: ${collected.missing.joinToString("; ")}"
                )
            }
            if (collected.missing.isEmpty()) {
                val fresh = PdfDss.signatureKeys(bytes).filterValues { it !in before }
                bytes = PdfDss.append(bytes, collected.data, fresh.values.associateWith { collected.data })
                achieved = PdfPades.B_LT
                if (profile == PdfPades.B_LTA) {
                    bytes = PdfDss.addDocumentTimestamp(bytes) { data ->
                        PdfTimestamping.fetch(network.http(), network.hook, tsaUrl, data, timeoutSeconds)
                    }
                    achieved = PdfPades.B_LTA
                }
            } else {
                missing += collected.missing
                warnings += "Achieved profile $achieved, not $profile. Missing validation data: ${collected.missing.joinToString("; ")}"
            }
        }
        return pdf(
            bytes,
            mapOf(
                "profile" to achieved,
                "requestedProfile" to profile,
                "signer" to key.commonName(),
                "appearance" to if (rect == null) "invisible" else "visible",
                "timestamp" to if (stamping) tsaUrl else "none",
                "missingValidationData" to missing.joinToString("; ")
            ),
            warnings, "signed.pdf"
        )
    }

    private fun uniqueFieldName(document: PDDocument): String {
        val taken = document.documentCatalog.acroForm?.fieldTree?.map { it.fullyQualifiedName }?.toSet().orEmpty()
        var n = 1
        while ("Signature$n" in taken) n++
        return "Signature$n"
    }

    private fun visibleTemplate(mediaBox: PDRectangle, rect: PDRectangle, lines: List<String>, fieldName: String): ByteArray {
        PDDocument().use { template ->
            template.addPage(PDPage(mediaBox))
            val form = PDAcroForm(template)
            template.documentCatalog.acroForm = form
            val field = PDSignatureField(form)
            field.partialName = fieldName
            val widget = field.widgets[0]
            form.fields.add(field)
            form.setSignaturesExist(true)
            form.isAppendOnly = true
            form.cosObject.isDirect = true
            widget.rectangle = rect
            val xobject = PDFormXObject(org.apache.pdfbox.pdmodel.common.PDStream(template))
            xobject.resources = PDResources()
            xobject.formType = 1
            xobject.bBox = PDRectangle(rect.width, rect.height)
            val appearance = PDAppearanceDictionary()
            appearance.cosObject.isDirect = true
            val stream = PDAppearanceStream(xobject.cosObject)
            appearance.setNormalAppearance(stream)
            widget.appearance = appearance
            val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
            PDPageContentStream(template, stream).use { content ->
                content.setStrokingColor(0f, 0f, 0f)
                content.addRect(0.5f, 0.5f, rect.width - 1f, rect.height - 1f)
                content.stroke()
                val size = (rect.height / (lines.size + 1)).coerceIn(MIN_FONT, MAX_FONT)
                content.setFont(font, size)
                content.beginText()
                content.setLeading(size * LEADING)
                content.newLineAtOffset(TEXT_INSET, rect.height - TEXT_INSET - size)
                lines.forEach {
                    content.showText(encodable(it))
                    content.newLine()
                }
                content.endText()
            }
            val out = ByteArrayOutputStream()
            template.save(out)
            return out.toByteArray()
        }
    }

    private fun encodable(text: String): String =
        text.map { if (it.code in PRINTABLE_FIRST..PRINTABLE_LAST) it else '?' }.joinToString("")

    private class CmsSigner(
        private val key: SigningKey,
        private val fetchToken: ((ByteArray) -> ByteArray)?,
        private val pades: Boolean
    ) : SignatureInterface {
        var token: ByteArray? = null
            private set

        override fun sign(content: InputStream): ByteArray {
            val data = content.readAllBytes()
            val generator = CMSSignedDataGenerator()
            val contentSigner = JcaContentSignerBuilder(key.algorithm()).build(key.privateKey)
            val infoBuilder = JcaSignerInfoGeneratorBuilder(JcaDigestCalculatorProviderBuilder().build())
            if (pades) infoBuilder.setSignedAttributeGenerator(PdfPades.signedAttributes(key.leaf))
            generator.addSignerInfoGenerator(infoBuilder.build(contentSigner, key.leaf))
            generator.addCertificates(JcaCertStore(key.chain))
            var signed = generator.generate(CMSProcessableByteArray(data), false)
            if (fetchToken != null) {
                val signer = signed.signerInfos.signers.first()
                val fetched = fetchToken.invoke(signer.signature)
                token = fetched
                val unsigned = ASN1EncodableVector()
                signer.unsignedAttributes?.toASN1EncodableVector()?.let { v ->
                    for (i in 0 until v.size()) unsigned.add(v.get(i))
                }
                unsigned.add(
                    Attribute(PKCSObjectIdentifiers.id_aa_signatureTimeStampToken, DERSet(ASN1Primitive.fromByteArray(fetched)))
                )
                val replaced = SignerInformation.replaceUnsignedAttributes(signer, AttributeTable(DERSet(unsigned)))
                signed = CMSSignedData.replaceSigners(signed, SignerInformationStore(replaced))
            }
            return signed.encoded
        }
    }
    private class SigningKey(val privateKey: PrivateKey, val chain: List<X509Certificate>) {
        val leaf: X509Certificate get() = chain.first()

        fun commonName(): String = commonNameOf(leaf)

        fun algorithm(): String = when (privateKey.algorithm.uppercase()) {
            "RSA" -> "SHA256withRSA"
            "EC", "ECDSA" -> "SHA256withECDSA"
            "ED25519", "EDDSA" -> "Ed25519"
            else -> throw OptionProblem(null, "Unsupported signing key type '${privateKey.algorithm}'")
        }

        companion object {
            fun load(bytes: ByteArray, password: String): SigningKey {
                val head = String(bytes, 0, minOf(bytes.size, HEAD_SIZE), Charsets.ISO_8859_1)
                return if (head.contains("-----BEGIN")) fromPem(String(bytes, Charsets.UTF_8), password) else fromPkcs12(bytes, password)
            }

            private fun fromPkcs12(bytes: ByteArray, password: String): SigningKey {
                val store = KeyStore.getInstance("PKCS12")
                try {
                    store.load(ByteArrayInputStream(bytes), password.toCharArray())
                } catch (e: IOException) {
                    val wrong = e.cause is java.security.UnrecoverableKeyException || e.message.orEmpty().contains("password", true)
                    throw OptionProblem(
                        if (wrong) KEYSTORE_PASSWORD else null,
                        if (wrong) "Wrong keystore password" else "Not a readable PKCS#12 keystore: ${e.message}"
                    )
                } catch (e: java.security.GeneralSecurityException) {
                    throw OptionProblem(null, "Not a readable PKCS#12 keystore: ${e.message}")
                }
                val alias = store.aliases().toList().firstOrNull { store.isKeyEntry(it) }
                    ?: throw OptionProblem(null, "The keystore holds no private key")
                val key = try {
                    store.getKey(alias, password.toCharArray()) as? PrivateKey
                } catch (e: java.security.GeneralSecurityException) {
                    throw OptionProblem(KEYSTORE_PASSWORD, "Wrong keystore password")
                } ?: throw OptionProblem(null, "The keystore entry holds no private key")
                val chain = store.getCertificateChain(alias)?.filterIsInstance<X509Certificate>().orEmpty()
                if (chain.isEmpty()) throw OptionProblem(null, "The keystore entry holds no certificate")
                return SigningKey(key, chain)
            }

            private fun fromPem(text: String, password: String): SigningKey {
                val provider = BouncyCastleProvider()
                val converter = JcaPEMKeyConverter().setProvider(provider)
                val certificates = mutableListOf<X509Certificate>()
                var key: PrivateKey? = null
                try {
                    PEMParser(StringReader(text)).use { parser ->
                        while (true) {
                            when (val item = parser.readObject() ?: break) {
                                is X509CertificateHolder -> certificates += JcaX509CertificateConverter().setProvider(provider).getCertificate(item)
                                is PrivateKeyInfo -> key = converter.getPrivateKey(item)
                                is PEMKeyPair -> key = converter.getKeyPair(item).private
                                is PKCS8EncryptedPrivateKeyInfo -> {
                                    val decryptor = JceOpenSSLPKCS8DecryptorProviderBuilder().setProvider(provider).build(password.toCharArray())
                                    key = converter.getPrivateKey(item.decryptPrivateKeyInfo(decryptor))
                                }
                                is PEMEncryptedKeyPair -> {
                                    val decryptor = JcePEMDecryptorProviderBuilder().setProvider(provider).build(password.toCharArray())
                                    key = converter.getKeyPair(item.decryptKeyPair(decryptor)).private
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    throw OptionProblem(KEYSTORE_PASSWORD, "Cannot read the PEM key (wrong passphrase or unsupported format): ${e.message}")
                }
                val privateKey = key ?: throw OptionProblem(null, "The PEM input holds no private key")
                if (certificates.isEmpty()) throw OptionProblem(null, "The PEM input holds no certificate")
                val leaf = certificates.firstOrNull { matches(privateKey, it) }
                    ?: throw OptionProblem(null, "No certificate in the PEM input matches the private key")
                return SigningKey(privateKey, listOf(leaf) + certificates.filter { it !== leaf })
            }

            private fun matches(key: PrivateKey, certificate: X509Certificate): Boolean = try {
                val algorithm = when (key.algorithm.uppercase()) {
                    "RSA" -> "SHA256withRSA"
                    "EC", "ECDSA" -> "SHA256withECDSA"
                    else -> "Ed25519"
                }
                val probe = byteArrayOf(1, 2, 3)
                val signature = Signature.getInstance(algorithm).also { it.initSign(key); it.update(probe) }.sign()
                Signature.getInstance(algorithm).also { it.initVerify(certificate.publicKey); it.update(probe) }.verify(signature)
            } catch (e: Exception) {
                false
            }
        }
    }

    private fun planAddValidation(request: UtilityRequest, document: PDDocument): () -> UtilityResult {
        val options = request.options
        if (document.isEncrypted) throw OptionProblem(null, "Decrypt the document before adding validation data")
        val network = networkOf(request)
        val stamp = options[DOCUMENT_TIMESTAMP] == "true"
        val tsa = timestampUrl(options, stamp, "A document timestamp")
        val timeoutSeconds = (options[TSA_TIMEOUT]?.trim()?.toIntOrNull() ?: DEFAULT_TIMEOUT).coerceIn(1, MAX_TIMEOUT)
        val bytes = request.input
        return {
            val fields = document.signatureFields.filter { it.signature != null && it.signature.subFilter != PdfDss.RFC3161 }
            if (fields.isEmpty()) throw OptionProblem(null, "The document has no signature to add validation data to")
            val existing = PdfDss.read(document)
            val pool = existing.certificates.mapNotNull { parseCertificate(it) }
            val certificates = mutableListOf<ByteArray>()
            val ocsps = mutableListOf<ByteArray>()
            val crls = mutableListOf<ByteArray>()
            val perSignature = linkedMapOf<String, ValidationData>()
            val missing = mutableListOf<String>()
            fields.forEach { field ->
                val report = analyse(field.partialName.orEmpty(), field.signature, bytes, emptyList(), pool)
                if (report.chain.isEmpty()) {
                    throw OptionProblem(null, "Signature '${report.name}' cannot be read (${report.digestNote ?: "no certificate"})")
                }
                val collected = PdfPades.collect(listOf(report.chain, report.timestampChain).filter { it.isNotEmpty() }, network.checker(existing, report.cmsCrls))
                if (collected.revoked.isNotEmpty()) {
                    throw OptionProblem(null, "A certificate is revoked, so no file was written: ${collected.revoked.joinToString("; ")}")
                }
                if (collected.missing.isNotEmpty() && network.policy == RevocationPolicy.HARD_FAIL) {
                    throw OptionProblem(
                        null, "Validation data could not be obtained (hard-fail), so no file was written: ${collected.missing.joinToString("; ")}"
                    )
                }
                missing += collected.missing
                certificates += collected.data.certificates
                ocsps += collected.data.ocsps
                crls += collected.data.crls
                perSignature[PdfDss.vriKey(field.signature.getContents(bytes))] = collected.data
            }
            var result = PdfDss.append(bytes, ValidationData(certificates, ocsps, crls), perSignature)
            if (stamp) {
                result = PdfDss.addDocumentTimestamp(result) { data ->
                    PdfTimestamping.fetch(network.http(), network.hook, tsa, data, timeoutSeconds)
                }
            }
            val profiles = Loader.loadPDF(result).use { updated ->
                val dss = PdfDss.read(updated)
                val stamps = updated.signatureFields.filter { it.signature?.subFilter == PdfDss.RFC3161 }
                    .map { PdfDss.inspectTimestamp(it.signature, result) }
                updated.signatureFields.filter { it.signature != null && it.signature.subFilter != PdfDss.RFC3161 }.map { field ->
                    val r = analyse(field.partialName.orEmpty(), field.signature, result, emptyList(), pool)
                    PdfPades.assess(r.subFilter, r.timestamp, r.chain, dss, true, stamps, r.end).level
                }
            }
            val details = mutableMapOf(
                "validationData" to "added",
                "documentTimestamp" to if (stamp) "added" else "none",
                "missingValidationData" to missing.joinToString("; ")
            )
            profiles.forEachIndexed { i, level -> details["signature.${i + 1}.profile"] = level }
            val warnings = if (missing.isEmpty()) emptyList() else listOf("Missing validation data: ${missing.joinToString("; ")}")
            pdf(result, details, warnings, "validated.pdf")
        }
    }

    private fun planVerify(request: UtilityRequest, document: PDDocument): () -> UtilityResult {
        val roots = parseRoots(request.options[TRUSTED_ROOTS].orEmpty())
        val network = networkOf(request)
        val bytes = request.input
        return { verify(document, bytes, roots, network) }
    }
    private fun parseRoots(pem: String): List<X509Certificate> {
        if (pem.isBlank()) return emptyList()
        val roots = mutableListOf<X509Certificate>()
        try {
            PEMParser(StringReader(pem)).use { parser ->
                while (true) {
                    val item = parser.readObject() ?: break
                    if (item is X509CertificateHolder) roots += JcaX509CertificateConverter().getCertificate(item)
                }
            }
        } catch (e: Exception) {
            throw OptionProblem(TRUSTED_ROOTS, "Cannot read the trusted root certificates: ${e.message}")
        }
        if (roots.isEmpty()) throw OptionProblem(TRUSTED_ROOTS, "No PEM certificate found in the trusted roots")
        return roots
    }

    private class SignatureReport(
        val name: String,
        val signer: String,
        val time: Date?,
        val range: IntArray,
        val coversWhole: Boolean,
        val end: Int,
        val digestOk: Boolean,
        val digestNote: String?,
        val chainStatus: String,
        val chainTrusted: Boolean?,
        val chain: List<X509Certificate>,
        val timestamp: Boolean,
        val subFilter: String?,
        val cmsCrls: List<ByteArray> = emptyList(),
        val timestampChain: List<X509Certificate> = emptyList()
    )

    private fun parseCertificate(bytes: ByteArray): X509Certificate? = runCatching {
        java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
    }.getOrNull()

    private fun validationOnlyUpdate(bytes: ByteArray, end: Int, document: PDDocument): Boolean = try {
        Loader.loadPDF(bytes.copyOf(end)).use { old ->
            old.numberOfPages == document.numberOfPages &&
                (0 until old.numberOfPages).all { pageDigest(old.getPage(it)) == pageDigest(document.getPage(it)) } &&
                formValues(old) == formValues(document)
        }
    } catch (e: Exception) {
        false
    }

    private fun pageDigest(page: PDPage): String {
        val content = page.contents?.use { it.readAllBytes() } ?: ByteArray(0)
        return page.mediaBox.toString() + java.security.MessageDigest.getInstance("SHA-256").digest(content).toList()
    }

    private fun formValues(document: PDDocument): Map<String, String?> =
        document.documentCatalog.acroForm?.fieldTree?.filter { it !is PDSignatureField }
            ?.associate { it.fullyQualifiedName to runCatching { it.valueAsString }.getOrNull() }.orEmpty()

    private fun verify(document: PDDocument, bytes: ByteArray, roots: List<X509Certificate>, network: Network): UtilityResult {
        val fields = document.signatureFields.filter { it.signature != null }
        val (stampFields, signatureFields) = fields.partition { it.signature.subFilter == PdfDss.RFC3161 }
        if (signatureFields.isEmpty()) {
            return text("The document has no signatures", mapOf("signatures" to "0"), Verdict.VALID)
        }
        val dss = PdfDss.read(document)
        val dssPresent = PdfDss.present(document)
        val stamps = stampFields.map { PdfDss.inspectTimestamp(it.signature, bytes) }
        val pool = dss.certificates.mapNotNull { parseCertificate(it) }
        val reports = signatureFields.map { analyse(it.partialName.orEmpty(), it.signature, bytes, roots, pool) }
        val lastEnd = reports.maxOf { it.end }
        val rawTrailing = bytes.size > lastEnd && bytes.drop(lastEnd).any { it.toInt() !in WHITESPACE }
        val trailing = rawTrailing && !((dssPresent || stamps.isNotEmpty()) && validationOnlyUpdate(bytes, lastEnd, document))
        val ordered = reports.sortedBy { it.end }
        val failures = mutableListOf<String>()
        val details = mutableMapOf(
            "signatures" to reports.size.toString(),
            "documentChangedAfterSigning" to trailing.toString(),
            "dss" to if (dssPresent) "present" else "absent"
        )
        val body = buildString {
            appendLine("DSS: ${if (dssPresent) "present" else "absent"}")
            reports.forEachIndexed { index, r ->
                val revision = ordered.indexOf(r) + 1
                appendLine("Signature ${index + 1}: ${r.name}")
                appendLine("  Signer: ${r.signer}")
                appendLine("  Signing time: ${r.time?.toInstant() ?: "unknown"}")
                appendLine("  Format: ${r.subFilter ?: "unknown"}")
                appendLine("  Revision: $revision of ${reports.size}")
                appendLine("  Byte range: ${r.range.joinToString(", ", "[", "]")}")
                appendLine("  Covers whole document: ${if (r.coversWhole && !trailing) "yes" else "no"}")
                appendLine("  Digest: ${if (r.digestOk) "valid" else "INVALID" + (r.digestNote?.let { " ($it)" } ?: "")}")
                appendLine("  Document status: ${status(r, trailing)}")
                appendLine("  Certificate chain: ${r.chainStatus}")
                r.chain.forEachIndexed { i, c ->
                    appendLine("    ${i + 1}. ${c.subjectX500Principal.name} (issuer ${c.issuerX500Principal.name}, valid ${c.notBefore.toInstant()} to ${c.notAfter.toInstant()})")
                }
                appendLine("  Timestamp: ${if (r.timestamp) "present" else "absent"}")
                val assessment = PdfPades.assess(
                    r.subFilter, r.timestamp, r.chain, dss, dssPresent, stamps, r.end
                )
                val gaps = if (dssPresent) PdfPades.coverageGaps(r.chain, dss) else listOf("no DSS")
                appendLine("  Validation data covers chain: ${if (gaps.isEmpty()) "yes" else "no (${gaps.joinToString("; ")})"}")
                val later = stamps.filter { it.end > r.end }
                appendLine(
                    "  Document timestamp: " + when {
                        later.any { it.valid } -> "valid (${later.first { it.valid }.time?.toInstant()})"
                        later.isNotEmpty() -> "INVALID (${later.first().note})"
                        else -> "absent"
                    }
                )
                appendLine("  Profile: ${assessment.level}")
                assessment.findings.forEach { appendLine("  Finding: $it") }
                details["signature.${index + 1}.profile"] = assessment.level
                details["signature.${index + 1}.validationDataCovers"] = gaps.isEmpty().toString()
                if (network.check) {
                    val results = network.checker(dss, r.cmsCrls).check(r.chain)
                    appendLine("  Revocation (${network.policy.label}${if (network.offline) ", offline" else ""}):")
                    results.forEachIndexed { i, c ->
                        appendLine("    ${i + 1}. ${c.subject}: ${c.status.label}${c.source?.let { " (source: $it)" } ?: ""}${relative(c, r.time)}${c.cause?.let { " - $it" } ?: ""}")
                        if (c.status == RevocationStatus.REVOKED) failures += "signature ${index + 1} revoked: ${c.subject}${relative(c, r.time)}"
                        if (c.status == RevocationStatus.UNKNOWN && network.policy == RevocationPolicy.HARD_FAIL) {
                            failures += "revocation status of ${c.subject} could not be obtained: ${c.cause}"
                        }
                    }
                    val worst = when {
                        results.any { it.status == RevocationStatus.REVOKED } -> RevocationStatus.REVOKED
                        results.any { it.status == RevocationStatus.UNKNOWN } -> RevocationStatus.UNKNOWN
                        else -> RevocationStatus.GOOD
                    }
                    details["signature.${index + 1}.revocation"] = worst.label
                } else {
                    appendLine("  Revocation: not checked")
                    details["signature.${index + 1}.revocation"] = RevocationStatus.NOT_CHECKED.label
                }
            }
            stamps.forEachIndexed { i, s ->
                appendLine("Document timestamp ${i + 1}: ${if (s.valid) "valid, ${s.time?.toInstant()}" else "INVALID (${s.note})"}")
            }
        }
        val allOk = reports.all { it.digestOk && !trailing && it.chainTrusted != false } && failures.isEmpty()
        reports.forEachIndexed { i, r ->
            details["signature.${i + 1}.signer"] = r.signer
            details["signature.${i + 1}.digest"] = r.digestOk.toString()
            details["signature.${i + 1}.status"] = status(r, trailing)
        }
        val verdict = if (allOk) Verdict.VALID else Verdict.invalid(
            reports.firstNotNullOfOrNull { r -> if (!r.digestOk) "Signature digest does not match" else null }
                ?: if (trailing) "document changed after signing" else failures.firstOrNull() ?: "Certificate chain not trusted"
        )
        return text(body, details, verdict)
    }

    private fun relative(result: CertificateRevocation, signingTime: Date?): String {
        val at = result.revokedAt ?: return ""
        val reason = result.reason?.let { ", reason $it" } ?: ""
        val relation = signingTime?.let {
            val gap = java.time.Duration.between(minOf(it.toInstant(), at.toInstant()), maxOf(it.toInstant(), at.toInstant()))
            ", ${gap.toHours()} h ${if (at.before(it)) "before" else "after"} the signing time"
        } ?: ""
        return " at ${at.toInstant()}$reason$relation"
    }
    private fun status(report: SignatureReport, trailing: Boolean): String = when {
        !report.digestOk -> "document changed after signing"
        trailing -> "document changed after signing"
        report.coversWhole -> "unchanged since signing"
        else -> "unchanged; later signed revisions follow"
    }

    private fun analyse(
        name: String,
        signature: PDSignature,
        bytes: ByteArray,
        roots: List<X509Certificate>,
        extraPool: List<X509Certificate> = emptyList()
    ): SignatureReport {
        val range = signature.byteRange ?: IntArray(0)
        val valid = range.size == RANGE_SIZE && range[0] == 0 && range[1] >= 0 && range[2] >= range[1] &&
            range[3] >= 0 && range[2].toLong() + range[3] <= bytes.size
        val end = if (valid) range[2] + range[3] else 0
        val unreadable = { note: String ->
            SignatureReport(
                name, "unknown", signature.signDate?.time, range, false, end, false, note,
                "not checked", null, emptyList(), false, signature.subFilter
            )
        }
        if (!valid) return unreadable("byte range is invalid")
        val cms = try {
            val container = org.bouncycastle.asn1.ASN1InputStream(signature.getContents(bytes)).use { it.readObject() }
            CMSSignedData(
                CMSProcessableByteArray(signature.getSignedContent(bytes)),
                org.bouncycastle.asn1.cms.ContentInfo.getInstance(container)
            )
        } catch (e: Exception) {
            return unreadable("signature container unreadable: ${e.message}")
        }
        val signer = cms.signerInfos.signers.firstOrNull() ?: return unreadable("no signer information")
        val converter = JcaX509CertificateConverter()
        val certificates = cms.certificates.getMatches(null).map { converter.getCertificate(it as X509CertificateHolder) } + extraPool
        val holder = cms.certificates.getMatches(signer.sid as org.bouncycastle.util.Selector<X509CertificateHolder>).firstOrNull()
        val leaf = holder?.let { converter.getCertificate(it) } ?: return unreadable("signer certificate is not embedded")
        var digestNote: String? = null
        val digestOk = try {
            signer.verify(JcaSimpleSignerInfoVerifierBuilder().build(leaf))
        } catch (e: Exception) {
            digestNote = e.message
            false
        }
        val time = signer.signedAttributes?.get(CMSAttributes.signingTime)?.attrValues?.getObjectAt(0)
            ?.let { Time.getInstance(it).date } ?: signature.signDate?.time
        val tokenAttribute = signer.unsignedAttributes?.get(PKCSObjectIdentifiers.id_aa_signatureTimeStampToken)
        val timestamp = tokenAttribute != null
        val timestampChain = tokenAttribute?.let {
            runCatching { PdfTimestamping.chainOf(it.attrValues.getObjectAt(0).toASN1Primitive().encoded) }.getOrNull()
        }.orEmpty()
        val crls = cms.crLs.getMatches(null).map { (it as org.bouncycastle.cert.X509CRLHolder).encoded }
        val (status, trusted, chain) = buildChain(leaf, certificates, roots, time)
        return SignatureReport(
            name, commonNameOf(leaf), time, range,
            end == bytes.size, end, digestOk, digestNote, status, trusted, chain, timestamp, signature.subFilter,
            crls, timestampChain
        )
    }

    private fun buildChain(
        leaf: X509Certificate,
        pool: List<X509Certificate>,
        roots: List<X509Certificate>,
        time: Date?
    ): Triple<String, Boolean?, List<X509Certificate>> {
        if (roots.isEmpty()) {
            return Triple("not checked against trusted roots (none supplied)", null, orderedChain(leaf, pool))
        }
        return try {
            val params = PKIXBuilderParameters(roots.map { TrustAnchor(it, null) }.toSet(), X509CertSelector().also { it.certificate = leaf })
            params.isRevocationEnabled = false
            params.date = time ?: Date()
            params.addCertStore(CertStore.getInstance("Collection", CollectionCertStoreParameters(pool)))
            val result = CertPathBuilder.getInstance("PKIX").build(params) as PKIXCertPathBuilderResult
            val path = result.certPath.certificates.filterIsInstance<X509Certificate>() + result.trustAnchor.trustedCert
            Triple("trusted", true, path)
        } catch (e: java.security.GeneralSecurityException) {
            Triple("not trusted: ${e.message}", false, orderedChain(leaf, pool))
        }
    }

    private fun orderedChain(leaf: X509Certificate, pool: List<X509Certificate>): List<X509Certificate> {
        val chain = mutableListOf(leaf)
        while (chain.size <= pool.size) {
            val current = chain.last()
            if (current.issuerX500Principal == current.subjectX500Principal) break
            val next = pool.firstOrNull { it.subjectX500Principal == current.issuerX500Principal && it !in chain } ?: break
            chain += next
        }
        return chain
    }

    private fun save(document: PDDocument): ByteArray {
        val out = ByteArrayOutputStream()
        document.save(out, CompressParameters.NO_COMPRESSION)
        return out.toByteArray()
    }

    private fun pdf(bytes: ByteArray, details: Map<String, String>, warnings: List<String>, fileName: String) =
        UtilityResult(
            bytes, SyntaxStyle.NONE, details + ("fileName" to fileName), warnings, null,
            OutputKind.BINARY, "pdf", "application/pdf"
        )

    private fun text(body: String, details: Map<String, String>, verdict: Verdict? = null) =
        UtilityResult(body.toByteArray(Charsets.UTF_8), SyntaxStyle.NONE, details, emptyList(), null, verdict = verdict)

    private class OptionProblem(val key: String?, message: String) : RuntimeException(message)

    private class Closer : AutoCloseable {
        private val items = mutableListOf<AutoCloseable>()

        fun <T : AutoCloseable> add(item: T): T {
            items += item
            return item
        }

        override fun close() {
            items.asReversed().forEach { runCatching { it.close() } }
        }
    }

    companion object {
        const val ID = "pdf.security"
        const val ACTION = "action"
        const val ACTION_ENCRYPT = "encrypt"
        const val ACTION_DECRYPT = "decrypt"
        const val ACTION_CHANGE_PASSWORDS = "changePasswords"
        const val ACTION_PERMISSIONS = "permissions"
        const val ACTION_SIGN = "sign"
        const val ACTION_VERIFY = "verify"
        const val ACTION_ADD_VALIDATION = "addValidationData"
        const val ACTION_CLEAR_CACHE = "clearRevocationCache"
        val ACTIONS = listOf(
            ACTION_ENCRYPT, ACTION_DECRYPT, ACTION_CHANGE_PASSWORDS, ACTION_PERMISSIONS, ACTION_SIGN, ACTION_VERIFY,
            ACTION_ADD_VALIDATION, ACTION_CLEAR_CACHE
        )
        const val PROFILE = "profile"
        const val DOCUMENT_TIMESTAMP = "documentTimestamp"
        const val CHECK_REVOCATION = "checkRevocation"
        const val REVOCATION_POLICY = "revocationPolicy"
        const val OFFLINE = "offline"
        const val REVOCATION_TIMEOUT = "revocationTimeoutSeconds"
        const val CONFIRM_HTTP = "confirmPlainHttp"
        const val CONFIRM_PRIVATE = "confirmPrivateAddress"
        const val NEW_USER_PASSWORD = "newUserPassword"
        const val NEW_OWNER_PASSWORD = "newOwnerPassword"
        const val STRENGTH = "strength"
        const val STRENGTH_AES_128 = "AES-128"
        const val STRENGTH_AES_256 = "AES-256"
        val STRENGTHS = listOf(STRENGTH_AES_128, STRENGTH_AES_256)
        const val PERMISSIONS = "permissions"
        val PERMISSION_NAMES = listOf("print", "copy", "modify", "annotate", "fillForms", "accessibility", "assemble")
        const val KEYSTORE_PASSWORD = "keystorePassword"
        const val REASON = "reason"
        const val LOCATION = "location"
        const val CONTACT = "contact"
        const val VISIBLE = "visible"
        const val PAGE = "page"
        const val RECT = "rect"
        const val TSA_URL = "tsaUrl"
        const val TSA_TIMEOUT = "tsaTimeoutSeconds"
        const val TRUSTED_ROOTS = "trustedRoots"
        const val TARGET = "target"
        const val OVERWRITE = "overwrite"
        private const val DEFAULT_RECT = "50,50,220,60"
        private const val MAX_PAGE = 100_000
        private const val MAX_TIMEOUT = 120
        private const val DEFAULT_TIMEOUT = 30
        private const val MILLIS = 1000
        private const val KEY_128 = 128
        private const val KEY_256 = 256
        private const val RANDOM_PASSWORD_BYTES = 24
        private const val PAD = 18
        private const val EPS = 0.01f
        private const val TSA_SIGNATURE_SIZE = 32768
        private const val NONCE_BITS = 64
        private const val MAX_TSA_RESPONSE = 1 shl 20
        private const val HEAD_SIZE = 64
        private const val RANGE_SIZE = 4
        private const val PROGRESS_OPENED = 10
        private const val PROGRESS_DONE = 100
        private const val MIN_FONT = 6f
        private const val MAX_FONT = 10f
        private const val LEADING = 1.2f
        private const val TEXT_INSET = 4f
        private const val PRINTABLE_FIRST = 32
        private const val PRINTABLE_LAST = 126
        private val WHITESPACE = setOf(10, 13, 32, 9, 0)

        fun commonNameOf(certificate: X509Certificate): String {
            val name = X500Name(certificate.subjectX500Principal.name)
            val cn = name.getRDNs(BCStyle.CN).firstOrNull()?.first?.value
            return if (cn != null) IETFUtils.valueToString(cn) else certificate.subjectX500Principal.name
        }
    }
}
