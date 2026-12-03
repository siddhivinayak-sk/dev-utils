package com.sk.devutils.util.pdf

import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import org.apache.fontbox.ttf.TTFParser
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSObject
import org.apache.pdfbox.cos.COSStream
import org.apache.pdfbox.io.RandomAccessReadBuffer
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDDocumentInformation
import org.apache.pdfbox.pdmodel.PDDocumentCatalog
import org.apache.pdfbox.pdmodel.common.PDMetadata
import org.apache.pdfbox.pdmodel.common.PDStream
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor
import org.apache.pdfbox.pdmodel.documentinterchange.logicalstructure.PDMarkInfo
import org.apache.pdfbox.pdmodel.graphics.color.PDOutputIntent
import org.apache.pdfbox.pdfwriter.compress.CompressParameters
import org.apache.xmpbox.XMPMetadata
import org.apache.xmpbox.schema.PDFAIdentificationSchema
import org.apache.xmpbox.xml.XmpSerializer
import java.awt.color.ColorSpace
import java.awt.color.ICC_Profile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Collections
import java.util.IdentityHashMap
import java.util.zip.ZipInputStream

class PdfARepairerTool(
    private val limits: PdfDocumentLimits = PdfDocumentLimits.DEFAULT,
    private val validator: PdfAValidatorTool = PdfAValidatorTool(limits)
) : Utility {

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = "PDF/A Repairer",
        category = UtilityCategory.PDF,
        summary = "Repair PDF structure and PDF/A metadata on a best-effort basis and report what stays non-compliant",
        inputKind = InputKind.BINARY,
        options = listOf(
            UtilityOption.Choice(ACTION, "Action", ACTIONS, ACTION_PLAN, rawLabels = true),
            UtilityOption.Choice(FLAVOUR, "Target flavour", FLAVOURS.keys.toList(), DEFAULT_FLAVOUR, rawLabels = true),
            UtilityOption.MultiChoice(FIXES, "Fixes to apply", FIX_IDS, FIX_IDS, rawLabels = true),
            UtilityOption.Toggle(ADD_SRGB, "Add sRGB output intent", true),
            UtilityOption.TextField(LANGUAGE, "Document language (for example en-US)", "", required = false),
            PdfPasswordOption.option("Password"),
            UtilityOption.TextField(SOURCE_PATH, "Input file path (optional, protects the input from being overwritten)", "", required = false),
            UtilityOption.TextField(TARGET, "Output file path (optional)", "", required = false),
            UtilityOption.Toggle(OVERWRITE, "Overwrite an existing output file", false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        sensitiveInput = false
    )

    override fun supportsStreaming(): Boolean = false

    override fun readiness(): UtilityReadiness = validator.readiness()

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        if (request.input.isEmpty()) return listOf(UtilityFinding(null, "No PDF input given", emptyList(), null))
        return try {
            val settings = parseSettings(request)
            when (val opened = PdfPasswordOption.open(request.input, settings.password, limits)) {
                is PdfOpenResult.Rejected -> listOf(opened.finding)
                is PdfOpenResult.Opened -> {
                    opened.document.close()
                    emptyList()
                }
            }
        } catch (e: OptionProblem) {
            listOf(UtilityFinding(e.key, e.message.orEmpty(), emptyList(), null))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val settings = parseSettings(request)
        val fonts = fontFiles(request.secondaryInput)
        request.progress.report(PROGRESS_START)
        val before = check(request.input, settings)
        request.progress.report(PROGRESS_VALIDATED)
        val plan = openDocument(request.input, settings).use { copy ->
            fixesOf(copy, settings, fonts).map { PlannedFix(it.id, it.label, it.visible, it.run()) }
        }
        if (settings.action == ACTION_PLAN) return planResult(settings, before, plan)
        return repair(request, settings, fonts, before)
    }

    private fun parseSettings(request: UtilityRequest): Settings {
        val options = request.options
        val action = options[ACTION] ?: ACTION_PLAN
        if (action !in ACTIONS) throw OptionProblem(ACTION, "Unknown action '$action'")
        val flavourName = options[FLAVOUR] ?: DEFAULT_FLAVOUR
        val flavour = FLAVOURS[flavourName] ?: throw OptionProblem(FLAVOUR, "Unknown flavour '$flavourName'")
        val multi = descriptor.options.filterIsInstance<UtilityOption.MultiChoice>().first { it.key == FIXES }
        val raw = options[FIXES]
        val selected = if (raw == null) {
            FIX_IDS
        } else {
            multi.unknownEntries(raw).firstOrNull()?.let { throw OptionProblem(FIXES, "Unknown fix '$it'") }
            multi.selectionOf(raw)
        }
        val language = options[LANGUAGE].orEmpty().trim()
        if (language.isNotEmpty() && !LANGUAGE_TAG.matches(language)) {
            throw OptionProblem(LANGUAGE, "Language must be a tag such as en or en-US")
        }
        val source = options[SOURCE_PATH].orEmpty().trim().takeIf { it.isNotEmpty() }?.let { Paths.get(it) }
        val target = options[TARGET].orEmpty().trim().takeIf { it.isNotEmpty() }?.let { Paths.get(it) }
        if (action == ACTION_REPAIR && target != null) {
            if (source != null && samePath(source, target)) {
                throw OptionProblem(TARGET, "The output path equals the input path; repair always writes a new file")
            }
            if (Files.exists(target) && options[OVERWRITE] != "true") {
                throw OptionProblem(TARGET, "Output file '$target' already exists; choose another name or enable overwrite")
            }
        }
        return Settings(
            action, flavourName, flavour, selected.toSet(), options[ADD_SRGB] != "false", language,
            PdfPasswordOption.passwordFrom(request), target
        )
    }

    private fun samePath(a: Path, b: Path): Boolean =
        try {
            if (Files.exists(a) && Files.exists(b)) Files.isSameFile(a, b)
            else a.toAbsolutePath().normalize() == b.toAbsolutePath().normalize()
        } catch (e: IOException) {
            a.toAbsolutePath().normalize() == b.toAbsolutePath().normalize()
        }

    private fun openDocument(bytes: ByteArray, settings: Settings): PDDocument =
        (PdfPasswordOption.open(bytes, settings.password, limits) as PdfOpenResult.Opened).document

    private fun check(bytes: ByteArray, settings: Settings, password: String = settings.password): Check {
        val options = mapOf(
            PdfAValidatorTool.FLAVOUR to settings.flavourName,
            PdfAValidatorTool.MAX_PER_RULE to "1",
            PdfAValidatorTool.FORMAT to PdfAValidatorTool.FORMAT_TEXT,
            PdfPasswordOption.KEY to password
        )
        val result = validator.run(
            UtilityRequest(bytes, null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
        )
        val table = result.preview as? PreviewModel.Table
        val rules = LinkedHashMap<String, Rule>()
        table?.rows?.forEach { row -> rules["${row[0]}/${row[1]}"] = Rule("${row[0]} test ${row[1]}", row[2], row[3].toIntOrNull() ?: 1) }
        return Check(result.verdict?.valid == true, rules, result.warnings.firstOrNull())
    }

    private fun fontFiles(secondary: ByteArray?): List<FontFile> {
        if (secondary == null || secondary.isEmpty()) return emptyList()
        val blobs = if (secondary.size > 3 && secondary[0] == 'P'.code.toByte() && secondary[1] == 'K'.code.toByte()) {
            val found = ArrayList<ByteArray>()
            try {
                ZipInputStream(ByteArrayInputStream(secondary)).use { zip ->
                    var entry = zip.nextEntry
                    var total = 0L
                    while (entry != null && found.size < MAX_FONT_FILES) {
                        if (!entry.isDirectory && entry.name.lowercase().let { it.endsWith(".ttf") || it.endsWith(".otf") }) {
                            val bytes = zip.readNBytes(MAX_FONT_BYTES)
                            total += bytes.size
                            if (total <= limits.maxBytes) found += bytes
                        }
                        entry = zip.nextEntry
                    }
                }
            } catch (e: IOException) {
                return emptyList()
            }
            found
        } else {
            listOf(secondary)
        }
        return blobs.mapNotNull { bytes ->
            try {
                TTFParser().parse(RandomAccessReadBuffer(bytes)).use { ttf ->
                    if (ttf.name.isNullOrBlank() || ttf.header == null) null else FontFile(normalizeName(ttf.name), bytes)
                }
            } catch (e: IOException) {
                null
            }
        }
    }

    private fun repair(request: UtilityRequest, settings: Settings, fonts: List<FontFile>, before: Check): UtilityResult {
        val document = openDocument(request.input, settings)
        document.use {
            val pagesBefore = document.numberOfPages
            val warnings = mutableListOf<String>()
            if (document.signatureDictionaries.isNotEmpty()) warnings += "The input has digital signatures; the repair invalidates them"
            val applied = fixesOf(document, settings, fonts).filter { it.id in settings.selected }.mapNotNull { fix ->
                val count = fix.run()
                if (count > 0) fix.label to count else null
            }
            request.progress.report(PROGRESS_REPAIRED)
            val identified = settings.selected.contains(FIX_METADATA)
            val part = settings.flavour.part
            val first = save(document, part)
            var bytes = first
            var after = check(first, settings, "")
            var identifiedOutput = identified && after.compliant
            if (identified && !after.compliant) {
                writeXmp(document, settings.flavour, identify = false)
                bytes = save(document, part)
                after = check(bytes, settings, "")
                identifiedOutput = false
            }
            request.progress.report(PROGRESS_REVALIDATED)
            val pagesAfter = PdfPasswordOption.open(bytes, "", limits).let { opened ->
                if (opened is PdfOpenResult.Opened) opened.document.use { it.numberOfPages } else pagesBefore
            }
            val fixedRules = before.rules.keys - after.rules.keys
            val unfixable = after.rules.values.toList()
            val verdictWord = when {
                after.compliant -> VERDICT_COMPLIANT
                applied.isNotEmpty() || fixedRules.isNotEmpty() -> VERDICT_PARTIAL
                else -> VERDICT_NOT_REPAIRABLE
            }
            if (!after.compliant) warnings += "The output is not PDF/A; the PDF/A identification was left out"
            after.error?.let { warnings += "Re-validation: $it" }
            fonts.takeIf { false }
            unfixableFonts(bytes, fonts).forEach { warnings += "Font '$it' is not embedded and no matching font file is available; not fixable" }
            val target = settings.target
            if (target != null) Files.write(target, bytes)
            val report = reportText(settings, before, after, applied, fixedRules, verdictWord, pagesBefore, pagesAfter)
            val details = linkedMapOf(
                "verdict" to verdictWord,
                "flavour" to settings.flavourName,
                "pagesBefore" to pagesBefore.toString(),
                "pagesAfter" to pagesAfter.toString(),
                "failedRulesBefore" to before.rules.size.toString(),
                "failedRulesAfter" to after.rules.size.toString(),
                "fixedRules" to fixedRules.size.toString(),
                "fixesApplied" to applied.joinToString("; ") { "${it.first} (${it.second})" },
                "pdfaIdentified" to identifiedOutput.toString(),
                "report" to report,
                "fileName" to "repaired.pdf"
            )
            val rows = (before.rules.keys + after.rules.keys).distinct().map { key ->
                val rule = before.rules[key] ?: after.rules.getValue(key)
                listOf(rule.name, rule.description, if (key in before.rules) "failed" else "ok", if (key in after.rules) "failed" else "ok")
            }
            val preview = PreviewModel.Table(listOf("Rule", "Description", "Before", "After"), rows)
            return UtilityResult(
                bytes, SyntaxStyle.NONE, details, warnings, preview, OutputKind.BINARY, "pdf", "application/pdf",
                if (after.compliant) Verdict.VALID else Verdict.invalid("not PDF/A: $verdictWord")
            ).also { unfixable.size }
        }
    }

    private fun save(document: PDDocument, part: Int): ByteArray {
        val out = ByteArrayOutputStream()
        if (part == 1) document.save(out, CompressParameters.NO_COMPRESSION) else document.save(out)
        return out.toByteArray()
    }

    private fun planResult(settings: Settings, before: Check, plan: List<PlannedFix>): UtilityResult {
        val text = buildString {
            appendLine("Target flavour: ${settings.flavourName}")
            appendLine("Verdict before repair: ${if (before.compliant) VERDICT_COMPLIANT else "non-compliant"}")
            before.error?.let { appendLine("Note: $it") }
            appendLine("Failed rules: ${before.rules.size}")
            before.rules.values.forEach { appendLine("  ${it.name}: ${it.description} (${it.count})") }
            appendLine()
            appendLine("Planned fixes:")
            val active = plan.filter { it.id in settings.selected && it.count > 0 }
            if (active.isEmpty()) appendLine("  none")
            active.forEach { appendLine("  ${it.label}${if (it.visible) " [changes or removes content]" else ""} (${it.count})") }
        }.trimEnd()
        val rows = plan.map { listOf(it.label, if (it.visible) "yes" else "no", it.count.toString(), if (it.id in settings.selected) "selected" else "cleared") }
        val details = mapOf(
            "verdict" to if (before.compliant) VERDICT_COMPLIANT else "non-compliant",
            "flavour" to settings.flavourName,
            "failedRulesBefore" to before.rules.size.toString(),
            "plannedFixes" to plan.count { it.id in settings.selected && it.count > 0 }.toString()
        )
        return UtilityResult(
            text.toByteArray(Charsets.UTF_8), SyntaxStyle.NONE, details, emptyList(),
            PreviewModel.Table(listOf("Fix", "Changes content", "Occurrences", "State"), rows)
        )
    }

    private fun reportText(
        settings: Settings,
        before: Check,
        after: Check,
        applied: List<Pair<String, Int>>,
        fixed: Set<String>,
        verdict: String,
        pagesBefore: Int,
        pagesAfter: Int
    ): String = buildString {
        appendLine("Verdict: $verdict (${settings.flavourName})")
        appendLine("Pages: $pagesBefore before, $pagesAfter after")
        appendLine("Failed rules: ${before.rules.size} before, ${after.rules.size} after")
        appendLine("Fixes applied: ${if (applied.isEmpty()) "none" else applied.joinToString("; ") { "${it.first} (${it.second})" }}")
        appendLine("Fixed rules:")
        before.rules.filterKeys { it in fixed }.values.forEach { appendLine("  ${it.name}: ${it.description}") }
        appendLine("Not fixed:")
        after.rules.values.forEach { appendLine("  ${it.name}: ${it.description} (${it.count})") }
    }.trimEnd()

    private fun unfixableFonts(bytes: ByteArray, fonts: List<FontFile>): List<String> {
        val opened = PdfPasswordOption.open(bytes, "", limits) as? PdfOpenResult.Opened ?: return emptyList()
        val missing = LinkedHashSet<String>()
        opened.document.use { document ->
            walk(document.documentCatalog.cosObject) { dict ->
                if (isFont(dict) && unembedded(dict)) missing += dict.getNameAsString(COSName.BASE_FONT).orEmpty()
            }
        }
        return missing.filter { it.isNotEmpty() }
    }

    private fun fixesOf(document: PDDocument, settings: Settings, fonts: List<FontFile>): List<Fix> {
        val catalog = document.documentCatalog
        val flavour = settings.flavour
        val root = catalog.cosObject
        val fixes = ArrayList<Fix>()
        fixes += Fix(FIX_ENCRYPTION, "Remove encryption", true) {
            if (document.isEncrypted) {
                document.isAllSecurityToBeRemoved = true
                1
            } else {
                0
            }
        }
        fixes += Fix(FIX_JAVASCRIPT, "Remove JavaScript and non-permitted actions", true) { removeActions(catalog, root) }
        if (flavour.part <= 2 || (flavour.part == 4 && flavour.conformance.isEmpty())) {
            fixes += Fix(FIX_ATTACHMENTS, "Remove embedded files", true) { removeAttachments(document, root) }
        }
        fixes += Fix(FIX_LZW, "Re-encode LZW streams with Flate", false) { reencodeLzw(root) }
        if (flavour.part == 1) {
            fixes += Fix(FIX_TRANSPARENCY, "Remove transparency", true) { removeTransparency(root) }
        }
        fixes += Fix(FIX_FONTS, "Embed fonts from the supplied font files", false) { embedFonts(root, document, fonts) }
        if (flavour.conformance == "a") {
            fixes += Fix(FIX_MARKED, "Set the Marked flag", false) {
                val info = catalog.markInfo
                if (info != null && info.isMarked) {
                    0
                } else {
                    catalog.markInfo = PDMarkInfo().also { it.setMarked(true) }
                    1
                }
            }
        }
        if (settings.language.isNotEmpty()) {
            fixes += Fix(FIX_LANGUAGE, "Set the document language", false) {
                if (catalog.language == settings.language) {
                    0
                } else {
                    catalog.language = settings.language
                    1
                }
            }
        }
        if (settings.addSrgb) {
            fixes += Fix(FIX_OUTPUT_INTENT, "Add sRGB output intent", false) {
                if (catalog.outputIntents.isNotEmpty()) {
                    0
                } else {
                    val profile = ICC_Profile.getInstance(ColorSpace.CS_sRGB).data
                    val intent = PDOutputIntent(document, ByteArrayInputStream(profile))
                    intent.info = SRGB_NAME
                    intent.outputCondition = SRGB_NAME
                    intent.outputConditionIdentifier = SRGB_NAME
                    intent.registryName = "http://www.color.org"
                    catalog.addOutputIntent(intent)
                    1
                }
            }
        }
        fixes += Fix(FIX_METADATA, "Synchronise XMP metadata and set the PDF/A identification", false) {
            writeXmp(document, flavour, identify = true)
            1
        }
        return fixes.filter { it.id in settings.selected }.let { selected ->
            if (settings.action == ACTION_PLAN) fixes else selected
        }
    }

    private fun writeXmp(document: PDDocument, flavour: Flavour, identify: Boolean) {
        val info: PDDocumentInformation = document.documentInformation
        val xmp = XMPMetadata.createXMPMetadata()
        val dc = xmp.createAndAddDublinCoreSchema()
        info.title?.takeIf { it.isNotBlank() }?.let { dc.setTitle(it) }
        info.author?.takeIf { it.isNotBlank() }?.let { dc.addCreator(it) }
        info.subject?.takeIf { it.isNotBlank() }?.let { dc.setDescription(it) }
        val pdf = xmp.createAndAddAdobePDFSchema()
        info.producer?.takeIf { it.isNotBlank() }?.let { pdf.setProducer(it) }
        info.keywords?.takeIf { it.isNotBlank() }?.let { pdf.setKeywords(it) }
        val basic = xmp.createAndAddXMPBasicSchema()
        info.creator?.takeIf { it.isNotBlank() }?.let { basic.setCreatorTool(it) }
        info.creationDate?.let { basic.setCreateDate(it) }
        info.modificationDate?.let { basic.setModifyDate(it) }
        if (identify) {
            val id = xmp.createAndAddPDFAIdentificationSchema()
            id.setPart(flavour.part)
            if (flavour.conformance.isNotEmpty()) {
                val conformance = flavour.conformance.uppercase()
                if (conformance in XMPBOX_CONFORMANCE) {
                    id.setConformance(conformance)
                } else {
                    id.setTextPropertyValueAsSimple(PDFAIdentificationSchema.CONFORMANCE, conformance)
                }
            }
            if (flavour.part == 4) id.setRev(PDFA4_REVISION)
        }
        val out = ByteArrayOutputStream()
        XmpSerializer().serialize(xmp, out, true)
        val stream = PDMetadata(document, ByteArrayInputStream(out.toByteArray()))
        document.documentCatalog.metadata = stream
    }

    private fun walk(root: COSBase, visit: (COSDictionary) -> Unit) {
        val seen = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
        val stack = ArrayDeque<COSBase>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            var item = stack.removeLast()
            if (item is COSObject) item = item.getObject() ?: continue
            if (!seen.add(item)) continue
            when (item) {
                is COSDictionary -> {
                    visit(item)
                    item.entrySet().forEach { stack.addLast(it.value) }
                }
                is COSArray -> item.toList().forEach { stack.addLast(it) }
                else -> Unit
            }
        }
    }

    private fun removeActions(catalog: PDDocumentCatalog, root: COSDictionary): Int {
        var count = 0
        val names = catalog.cosObject.getDictionaryObject(COSName.NAMES) as? COSDictionary
        if (names != null && names.containsKey(JAVASCRIPT_NAME)) {
            names.removeItem(JAVASCRIPT_NAME)
            count++
        }
        walk(root) { dict ->
            for (key in ACTION_KEYS) {
                val action = dict.getDictionaryObject(key) as? COSDictionary ?: continue
                if (dict.getNameAsString(COSName.S) != null && key == COSName.A) continue
                if (action.getNameAsString(COSName.S) in FORBIDDEN_ACTIONS) {
                    dict.removeItem(key)
                    count++
                }
            }
            if (dict.containsKey(COSName.AA)) {
                dict.removeItem(COSName.AA)
                count++
            }
        }
        return count
    }

    private fun removeAttachments(document: PDDocument, root: COSDictionary): Int {
        var count = 0
        val names = document.documentCatalog.cosObject.getDictionaryObject(COSName.NAMES) as? COSDictionary
        if (names != null && names.containsKey(COSName.EMBEDDED_FILES)) {
            names.removeItem(COSName.EMBEDDED_FILES)
            count++
        }
        walk(root) { dict ->
            if (dict.containsKey(AF_NAME)) {
                dict.removeItem(AF_NAME)
                count++
            }
        }
        for (page in document.pages) {
            val annotations = page.annotations
            val kept = annotations.filter { it.subtype != "FileAttachment" }
            if (kept.size != annotations.size) {
                count += annotations.size - kept.size
                page.annotations = kept
            }
        }
        return count
    }

    private fun reencodeLzw(root: COSDictionary): Int {
        var count = 0
        walk(root) { dict ->
            if (dict is COSStream && usesLzw(dict)) {
                val data = try {
                    dict.createInputStream().use { it.readAllBytes() }
                } catch (e: IOException) {
                    null
                }
                if (data != null) {
                    dict.removeItem(COSName.DECODE_PARMS)
                    dict.removeItem(COSName.getPDFName("DP"))
                    dict.createOutputStream(COSName.FLATE_DECODE).use { it.write(data) }
                    count++
                }
            }
        }
        return count
    }

    private fun usesLzw(stream: COSStream): Boolean {
        val filters = stream.getFilters()
        val names = when (filters) {
            is COSName -> listOf(filters)
            is COSArray -> filters.toList().filterIsInstance<COSName>()
            else -> emptyList()
        }
        return names.any { it == COSName.LZW_DECODE || it.name == "LZW" } &&
            names.none { it.name in IMAGE_FILTERS }
    }

    private fun removeTransparency(root: COSDictionary): Int {
        var count = 0
        fun fixState(state: COSDictionary) {
            val mask = state.getDictionaryObject(COSName.SMASK)
            if (mask != null && !(mask is COSName && mask.name == "None")) {
                state.setItem(COSName.SMASK, COSName.getPDFName("None"))
                count++
            }
            for (key in listOf(COSName.CA, COSName.CA_NS)) {
                val value = state.getFloat(key, 1f)
                if (value != 1f) {
                    state.setFloat(key, 1f)
                    count++
                }
            }
            val mode = state.getDictionaryObject(COSName.BM)
            val modeName = when (mode) {
                is COSName -> mode.name
                is COSArray -> (mode.firstOrNull() as? COSName)?.name
                else -> null
            }
            if (modeName != null && modeName != "Normal" && modeName != "Compatible") {
                state.setItem(COSName.BM, COSName.NORMAL)
                count++
            }
        }
        walk(root) { dict ->
            val states = dict.getDictionaryObject(COSName.EXT_G_STATE) as? COSDictionary
            states?.entrySet()?.forEach { entry -> (entry.value.let { if (it is COSObject) it.getObject() else it } as? COSDictionary)?.let(::fixState) }
            if (dict.getNameAsString(COSName.TYPE) == "ExtGState") fixState(dict)
            if (dict.getNameAsString(COSName.SUBTYPE) == "Image") {
                for (key in listOf(COSName.SMASK, COSName.getPDFName("SMaskInData"))) {
                    if (dict.containsKey(key)) {
                        dict.removeItem(key)
                        count++
                    }
                }
            }
            val group = dict.getDictionaryObject(COSName.GROUP) as? COSDictionary
            if (group != null && group.getNameAsString(COSName.S) == "Transparency") {
                dict.removeItem(COSName.GROUP)
                count++
            }
        }
        return count
    }

    private fun isFont(dict: COSDictionary): Boolean =
        dict.getNameAsString(COSName.TYPE) == "Font" &&
            dict.getNameAsString(COSName.SUBTYPE) in setOf("Type1", "TrueType", "MMType1", "CIDFontType0", "CIDFontType2")

    private fun unembedded(dict: COSDictionary): Boolean {
        val standard = dict.getNameAsString(COSName.SUBTYPE) in setOf("Type1", "MMType1") && !dict.containsKey(COSName.FONT_DESC)
        if (standard) return true
        val descriptor = dict.getDictionaryObject(COSName.FONT_DESC) as? COSDictionary ?: return true
        return !descriptor.containsKey(COSName.FONT_FILE) && !descriptor.containsKey(COSName.FONT_FILE2) &&
            !descriptor.containsKey(COSName.FONT_FILE3)
    }

    private fun embedFonts(root: COSDictionary, document: PDDocument, fonts: List<FontFile>): Int {
        if (fonts.isEmpty()) return 0
        var count = 0
        walk(root) { dict ->
            if (isFont(dict) && dict.getNameAsString(COSName.SUBTYPE) == "TrueType" && unembedded(dict)) {
                val descriptor = dict.getDictionaryObject(COSName.FONT_DESC) as? COSDictionary
                val name = normalizeName(dict.getNameAsString(COSName.BASE_FONT).orEmpty())
                val match = fonts.firstOrNull { it.name == name }
                if (descriptor != null && match != null) {
                    val stream = PDStream(document, ByteArrayInputStream(match.bytes), COSName.FLATE_DECODE)
                    stream.cosObject.setInt(COSName.LENGTH1, match.bytes.size)
                    PDFontDescriptor(descriptor).fontFile2 = stream
                    count++
                }
            }
        }
        return count
    }

    private fun normalizeName(raw: String): String =
        raw.replace(SUBSET_PREFIX, "").filter { it.isLetterOrDigit() }.lowercase().removeSuffix("mt")

    private data class Settings(
        val action: String,
        val flavourName: String,
        val flavour: Flavour,
        val selected: Set<String>,
        val addSrgb: Boolean,
        val language: String,
        val password: String,
        val target: Path?
    )

    private data class Rule(val name: String, val description: String, val count: Int)

    private data class Check(val compliant: Boolean, val rules: Map<String, Rule>, val error: String?)

    private class Fix(val id: String, val label: String, val visible: Boolean, val run: () -> Int)

    private data class PlannedFix(val id: String, val label: String, val visible: Boolean, val count: Int)

    private class FontFile(val name: String, val bytes: ByteArray)

    data class Flavour(val part: Int, val conformance: String)

    private class OptionProblem(val key: String?, message: String) : RuntimeException(message)

    companion object {
        const val ID = "pdf.pdfa-repairer"
        const val ACTION = "action"
        const val FLAVOUR = "flavour"
        const val FIXES = "fixes"
        const val ADD_SRGB = "addSrgb"
        const val LANGUAGE = "language"
        const val SOURCE_PATH = "sourcePath"
        const val TARGET = "target"
        const val OVERWRITE = "overwrite"
        const val ACTION_PLAN = "Plan"
        const val ACTION_REPAIR = "Repair"
        const val FIX_ENCRYPTION = "encryption"
        const val FIX_JAVASCRIPT = "javascript"
        const val FIX_ATTACHMENTS = "attachments"
        const val FIX_LZW = "lzw"
        const val FIX_TRANSPARENCY = "transparency"
        const val FIX_FONTS = "fonts"
        const val FIX_MARKED = "marked"
        const val FIX_LANGUAGE = "language"
        const val FIX_OUTPUT_INTENT = "output-intent"
        const val FIX_METADATA = "metadata"
        const val VERDICT_COMPLIANT = "compliant"
        const val VERDICT_PARTIAL = "partially repaired"
        const val VERDICT_NOT_REPAIRABLE = "not repairable"
        const val DEFAULT_FLAVOUR = "PDF/A-2b"
        private val XMPBOX_CONFORMANCE = setOf("A", "B", "U")
        private const val PROGRESS_START = 5
        private const val PROGRESS_VALIDATED = 30
        private const val PROGRESS_REPAIRED = 60
        private const val PROGRESS_REVALIDATED = 100
        private const val MAX_FONT_FILES = 50
        private const val MAX_FONT_BYTES = 30 * 1024 * 1024
        private const val PDFA4_REVISION = 2020
        private const val SRGB_NAME = "sRGB IEC61966-2.1"
        val ACTIONS = listOf(ACTION_PLAN, ACTION_REPAIR)
        val FIX_IDS = listOf(
            FIX_ENCRYPTION, FIX_JAVASCRIPT, FIX_ATTACHMENTS, FIX_LZW, FIX_TRANSPARENCY, FIX_FONTS,
            FIX_MARKED, FIX_LANGUAGE, FIX_OUTPUT_INTENT, FIX_METADATA
        )
        val FLAVOURS: Map<String, Flavour> = linkedMapOf(
            "PDF/A-1a" to Flavour(1, "a"),
            "PDF/A-1b" to Flavour(1, "b"),
            "PDF/A-2a" to Flavour(2, "a"),
            "PDF/A-2b" to Flavour(2, "b"),
            "PDF/A-2u" to Flavour(2, "u"),
            "PDF/A-3a" to Flavour(3, "a"),
            "PDF/A-3b" to Flavour(3, "b"),
            "PDF/A-3u" to Flavour(3, "u"),
            "PDF/A-4" to Flavour(4, ""),
            "PDF/A-4e" to Flavour(4, "e"),
            "PDF/A-4f" to Flavour(4, "f")
        )
        private val LANGUAGE_TAG = Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*")
        private val SUBSET_PREFIX = Regex("^[A-Z]{6}\\+")
        private val JAVASCRIPT_NAME = COSName.getPDFName("JavaScript")
        private val AF_NAME = COSName.getPDFName("AF")
        private val ACTION_KEYS = listOf(COSName.A, COSName.getPDFName("OpenAction"))
        private val IMAGE_FILTERS = setOf("DCTDecode", "DCT", "JPXDecode", "CCITTFaxDecode", "CCF", "JBIG2Decode")
        private val FORBIDDEN_ACTIONS = setOf(
            "JavaScript", "Launch", "Sound", "Movie", "ResetForm", "ImportData", "Hide", "SetState", "NOP",
            "Rendition", "Trans", "GoTo3DView", "SetOCGState"
        )
    }
}
