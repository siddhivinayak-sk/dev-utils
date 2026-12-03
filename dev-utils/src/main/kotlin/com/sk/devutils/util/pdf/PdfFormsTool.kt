package com.sk.devutils.util.pdf

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.JsonNodeFactory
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
import org.apache.pdfbox.Loader
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceEntry
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox
import org.apache.pdfbox.pdmodel.interactive.form.PDComboBox
import org.apache.pdfbox.pdmodel.interactive.form.PDField
import org.apache.pdfbox.pdmodel.interactive.form.PDListBox
import org.apache.pdfbox.pdmodel.interactive.form.PDNonTerminalField
import org.apache.pdfbox.pdmodel.interactive.form.PDPushButton
import org.apache.pdfbox.pdmodel.interactive.form.PDRadioButton
import org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField
import org.apache.pdfbox.pdfwriter.compress.CompressParameters
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class PdfFormsTool(private val limits: PdfDocumentLimits = PdfDocumentLimits.DEFAULT) : Utility {

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = "PDF Forms",
        category = UtilityCategory.PDF,
        summary = "List, fill, export, import, flatten and create PDF form fields",
        inputKind = InputKind.BINARY,
        options = listOf(
            UtilityOption.Choice(ACTION, "Action", ACTIONS, ACTION_LIST, rawLabels = true),
            UtilityOption.Choice(
                FORMAT, "Data format", FORMATS, FORMAT_JSON,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_EXPORT, ACTION_IMPORT), rawLabels = true
            ),
            UtilityOption.TextField(
                VALUES, "Field values as JSON object (name: value)", "", required = false, rows = 6,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_FILL)
            ),
            UtilityOption.TextField(
                FIELDS, "Fields to add, one per line as name|type|page|x,y,width,height|default|options (types text checkbox radio combo list button signature)",
                "", required = false, rows = 6, visibleWhen = OptionCondition.Equals(ACTION, ACTION_CREATE)
            ),
            UtilityOption.TextField(FILE_NAME, "File name used for output", "document", required = false),
            PdfPasswordOption.option("Password"),
            UtilityOption.TextField(TARGET, "Output file path (optional)", "", required = false),
            UtilityOption.Toggle(OVERWRITE, "Overwrite an existing output file", false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        sensitiveInput = false,
        secondaryInputOptional = true
    )

    override fun supportsStreaming(): Boolean = false

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val action = request.options[ACTION] ?: ACTION_LIST
        if (action !in ACTIONS) return listOf(UtilityFinding(ACTION, "Unknown action '$action'", ACTIONS, null))
        if (request.input.isEmpty()) return listOf(UtilityFinding(null, "No PDF input given", emptyList(), null))
        return try {
            Closer().use { plan(request, action, it) }
            emptyList()
        } catch (e: OptionProblem) {
            listOf(UtilityFinding(e.key, e.message.orEmpty(), emptyList(), null))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val action = request.options[ACTION] ?: ACTION_LIST
        val result = Closer().use { closer ->
            request.progress.report(PROGRESS_OPENED)
            plan(request, action, closer).invoke()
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
        val document = closer.add(
            when (val opened = PdfPasswordOption.open(request.input, PdfPasswordOption.passwordFrom(request), limits)) {
                is PdfOpenResult.Opened -> opened.document
                is PdfOpenResult.Rejected -> throw OptionProblem(opened.finding.optionKey, opened.finding.reason)
            }
        )
        val options = request.options
        return when (action) {
            ACTION_CREATE -> {
                val specs = parseFields(options[FIELDS].orEmpty(), document)
                return { create(document, specs) }
            }
            ACTION_FILL -> {
                val raw = options[VALUES].orEmpty().takeIf { it.isNotBlank() }?.toByteArray(Charsets.UTF_8)
                    ?: request.secondaryInput?.takeIf { it.isNotEmpty() }
                    ?: throw OptionProblem(VALUES, "Enter the field values as a JSON object")
                val values = parseValues(raw)
                return { fill(document, values, ACTION_FILL) }
            }
            ACTION_IMPORT -> {
                val raw = request.secondaryInput?.takeIf { it.isNotEmpty() }
                    ?: throw OptionProblem(null, "Supply the FDF, XFDF or JSON data as the second input")
                val values = parseValues(raw)
                return { fill(document, values, ACTION_IMPORT) }
            }
            ACTION_EXPORT -> {
                val format = options[FORMAT] ?: FORMAT_JSON
                if (format !in FORMATS) throw OptionProblem(FORMAT, "Unknown format '$format'")
                return { export(document, format) }
            }
            ACTION_FLATTEN -> return { flatten(document) }
            else -> return { list(document) }
        }
    }

    private fun formOf(document: PDDocument): PDAcroForm? =
        document.documentCatalog.acroForm?.takeIf { terminals(it).isNotEmpty() }

    private fun terminals(form: PDAcroForm): List<PDField> =
        form.fieldTree.filter { it !is PDNonTerminalField }

    private fun typeOf(field: PDField): String = when (field) {
        is PDCheckBox -> TYPE_CHECKBOX
        is PDRadioButton -> TYPE_RADIO
        is PDComboBox -> TYPE_COMBO
        is PDListBox -> TYPE_LIST
        is PDPushButton -> TYPE_BUTTON
        is PDSignatureField -> TYPE_SIGNATURE
        is PDTextField -> TYPE_TEXT
        else -> field.fieldType ?: "unknown"
    }

    private fun optionsOf(field: PDField): List<String> = when (field) {
        is PDComboBox -> field.optionsExportValues.ifEmpty { field.optionsDisplayValues }
        is PDListBox -> field.optionsExportValues.ifEmpty { field.optionsDisplayValues }
        is PDRadioButton -> field.onValues.toList()
        is PDCheckBox -> listOf(field.onValue, OFF)
        else -> emptyList()
    }

    private fun valueNode(field: PDField): JsonNode {
        val factory = JsonNodeFactory.instance
        return when (field) {
            is PDCheckBox -> factory.booleanNode(field.isChecked)
            is PDRadioButton -> factory.textNode(field.value.orEmpty().ifEmpty { OFF })
            is PDListBox -> {
                val selected = field.value
                if (field.isMultiSelect) factory.arrayNode().also { a -> selected.forEach { a.add(it) } }
                else factory.textNode(selected.firstOrNull().orEmpty())
            }
            is PDComboBox -> factory.textNode(field.value.firstOrNull().orEmpty())
            is PDTextField -> factory.textNode(field.value.orEmpty())
            is PDPushButton, is PDSignatureField -> factory.textNode("")
            else -> factory.textNode(field.valueAsString.orEmpty())
        }
    }

    private fun noForm(document: PDDocument, empty: Boolean): UtilityResult {
        val raw = document.documentCatalog.acroForm
        val details = mapOf("fields" to "0", "xfa" to (raw?.hasXFA() == true).toString())
        val warnings = listOf(NO_FORM) + commonWarnings(document, raw, false)
        return if (empty) {
            UtilityResult("[]".toByteArray(), SyntaxStyle.JSON, details, warnings, null)
        } else {
            pdf(save(document), details, warnings)
        }
    }

    private fun commonWarnings(document: PDDocument, form: PDAcroForm?, modifying: Boolean): List<String> {
        val warnings = mutableListOf<String>()
        if (form != null && form.hasXFA()) {
            warnings += XFA_WARNING
        }
        if (modifying && document.signatureDictionaries.isNotEmpty()) {
            warnings += SIGNED_WARNING
        }
        return warnings
    }

    private fun list(document: PDDocument): UtilityResult {
        val form = formOf(document) ?: return noForm(document, true)
        val array = JsonNodeFactory.instance.arrayNode()
        val fields = terminals(form)
        fields.forEach { field ->
            val node = array.addObject()
            node.put("name", field.fullyQualifiedName)
            node.put("type", typeOf(field))
            node.set<JsonNode>("value", valueNode(field))
            node.put("required", field.isRequired)
            node.put("readOnly", field.isReadOnly)
            val choices = optionsOf(field)
            if (choices.isNotEmpty()) node.set<JsonNode>("options", mapper.valueToTree(choices))
        }
        val details = mapOf("fields" to fields.size.toString(), "xfa" to form.hasXFA().toString())
        return UtilityResult(
            mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(array), SyntaxStyle.JSON, details,
            commonWarnings(document, form, false), null
        )
    }

    private fun export(document: PDDocument, format: String): UtilityResult {
        val form = formOf(document) ?: return list(document)
        val warnings = commonWarnings(document, form, false)
        val fields = terminals(form)
        val details = mapOf("fields" to fields.size.toString(), "xfa" to form.hasXFA().toString())
        return when (format) {
            FORMAT_FDF -> form.exportFDF().use { fdf ->
                val out = ByteArrayOutputStream()
                fdf.save(out)
                UtilityResult(out.toByteArray(), SyntaxStyle.NONE, details + ("fileName" to "fields.fdf"), warnings, null, OutputKind.BINARY, "fdf", "application/vnd.fdf")
            }
            FORMAT_XFDF -> form.exportFDF().use { fdf ->
                val writer = StringWriter()
                fdf.writeXML(writer)
                UtilityResult(writer.toString().toByteArray(Charsets.UTF_8), SyntaxStyle.XML, details, warnings, null)
            }
            else -> {
                val root = JsonNodeFactory.instance.objectNode()
                fields.filter { it !is PDPushButton && it !is PDSignatureField }
                    .forEach { root.set<JsonNode>(it.fullyQualifiedName, valueNode(it)) }
                UtilityResult(mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(root), SyntaxStyle.JSON, details, warnings, null)
            }
        }
    }

    private fun fill(document: PDDocument, values: Map<String, JsonNode>, label: String): UtilityResult {
        val form = formOf(document) ?: return noForm(document, false)
        val byName = terminals(form).associateBy { it.fullyQualifiedName }
        val warnings = commonWarnings(document, form, true).toMutableList()
        val unmatched = values.keys.filter { it !in byName }
        if (unmatched.isNotEmpty()) warnings += "No field matches the key(s): ${unmatched.joinToString(", ")}"
        var filled = 0
        values.forEach { (name, node) ->
            val field = byName[name] ?: return@forEach
            val problem = apply(field, node)
            if (problem == null) {
                filled++
            } else {
                warnings += problem
            }
        }
        val details = mapOf(
            "action" to label, "filled" to filled.toString(), "unmatched" to unmatched.joinToString(","),
            "xfa" to form.hasXFA().toString()
        )
        return pdf(save(document), details, warnings)
    }

    private fun disallowed(field: PDField, reason: String, allowed: List<String>): String =
        "Field '${field.fullyQualifiedName}' left unchanged: $reason" +
            if (allowed.isEmpty()) "" else "; allowed values: ${allowed.joinToString(", ")}"

    private fun apply(field: PDField, node: JsonNode): String? {
        if (field.isReadOnly) return disallowed(field, "the field is read-only", emptyList())
        if (node.isObject) return disallowed(field, "the value must be text, a number, a boolean or a list", emptyList())
        return try {
            when (field) {
                is PDCheckBox -> applyCheckBox(field, node)
                is PDRadioButton -> applyChoice(field, node, field.onValues.toList() + OFF) { field.setValue(it) }
                is PDComboBox -> applyCombo(field, node)
                is PDListBox -> applyList(field, node)
                is PDTextField -> applyText(field, node)
                is PDPushButton -> disallowed(field, "push buttons hold no value", emptyList())
                is PDSignatureField -> disallowed(field, "signature fields cannot be filled", emptyList())
                else -> disallowed(field, "unsupported field type", emptyList())
            }
        } catch (e: Exception) {
            disallowed(field, e.message ?: e.javaClass.simpleName, emptyList())
        }
    }

    private fun scalar(node: JsonNode): String? = if (node.isArray) null else if (node.isNull) "" else node.asText()

    private fun applyText(field: PDTextField, node: JsonNode): String? {
        val text = scalar(node) ?: return disallowed(field, "a list is not allowed for a text field", emptyList())
        if (field.maxLen > 0 && text.length > field.maxLen) {
            return disallowed(field, "the value is ${text.length} characters, longer than the maximum of ${field.maxLen}", emptyList())
        }
        field.value = text
        return null
    }

    private fun applyCheckBox(field: PDCheckBox, node: JsonNode): String? {
        val allowed = listOf("true", "false", field.onValue, OFF)
        val text = scalar(node) ?: return disallowed(field, "a list is not allowed for a checkbox", allowed)
        when {
            text == "true" || text == field.onValue -> field.check()
            text == "false" || text == OFF -> field.unCheck()
            else -> return disallowed(field, "'$text' is not allowed", allowed)
        }
        return null
    }

    private fun applyChoice(field: PDField, node: JsonNode, allowed: List<String>, set: (String) -> Unit): String? {
        val text = scalar(node) ?: return disallowed(field, "a list is not allowed here", allowed)
        if (text !in allowed) return disallowed(field, "'$text' is not allowed", allowed)
        set(text)
        return null
    }

    private fun applyCombo(field: PDComboBox, node: JsonNode): String? {
        if (field.isEdit) {
            val text = scalar(node) ?: return disallowed(field, "a list is not allowed for a combo box", emptyList())
            field.setValue(text)
            return null
        }
        return applyChoice(field, node, optionsOf(field)) { field.setValue(it) }
    }

    private fun applyList(field: PDListBox, node: JsonNode): String? {
        val allowed = optionsOf(field)
        val chosen = if (node.isArray) node.map { it.asText() } else listOf(scalar(node).orEmpty())
        if (chosen.size > 1 && !field.isMultiSelect) return disallowed(field, "the list box allows one selection", allowed)
        chosen.firstOrNull { it.isNotEmpty() && it !in allowed }?.let { return disallowed(field, "'$it' is not allowed", allowed) }
        field.value = chosen.filter { it.isNotEmpty() }
        return null
    }

    private fun flatten(document: PDDocument): UtilityResult {
        val form = formOf(document) ?: return noForm(document, false)
        val warnings = commonWarnings(document, form, true)
        val count = terminals(form).size
        form.flatten()
        return pdf(save(document), mapOf("flattenedFields" to count.toString(), "xfa" to form.hasXFA().toString()), warnings)
    }

    private fun create(document: PDDocument, specs: List<FieldSpec>): UtilityResult {
        val existing = document.documentCatalog.acroForm
        val form = existing ?: PDAcroForm(document).also { document.documentCatalog.acroForm = it }
        if (form.defaultResources == null) form.defaultResources = PDResources()
        val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
        form.defaultResources.put(COSName.getPDFName(FONT_NAME), font)
        if (form.defaultAppearance.isNullOrEmpty()) form.defaultAppearance = DEFAULT_APPEARANCE
        val warnings = commonWarnings(document, existing, true).toMutableList()
        specs.forEach { addField(document, form, it) }
        return pdf(save(document), mapOf("created" to specs.size.toString(), "fields" to specs.joinToString(",") { it.name }), warnings)
    }

    private fun addField(document: PDDocument, form: PDAcroForm, spec: FieldSpec) {
        val page = document.getPage(spec.page - 1)
        val rect = PDRectangle(spec.x, spec.y, spec.width, spec.height)
        fun widget(box: PDRectangle = rect): PDAnnotationWidget =
            PDAnnotationWidget().also {
                it.rectangle = box
                it.page = page
                it.isPrinted = true
                page.annotations.add(it)
            }
        val field: PDField = when (spec.type) {
            TYPE_TEXT -> PDTextField(form).also {
                it.partialName = spec.name
                it.defaultAppearance = DEFAULT_APPEARANCE
                it.widgets = listOf(widget())
                form.fields.add(it)
                if (spec.default.isNotEmpty()) it.setValue(spec.default)
            }
            TYPE_COMBO -> PDComboBox(form).also {
                it.partialName = spec.name
                it.defaultAppearance = DEFAULT_APPEARANCE
                it.options = spec.options
                it.widgets = listOf(widget())
                form.fields.add(it)
                if (spec.default.isNotEmpty()) it.setValue(spec.default)
            }
            TYPE_LIST -> PDListBox(form).also {
                it.partialName = spec.name
                it.defaultAppearance = DEFAULT_APPEARANCE
                it.options = spec.options
                it.widgets = listOf(widget())
                form.fields.add(it)
                if (spec.default.isNotEmpty()) it.value = listOf(spec.default)
            }
            TYPE_CHECKBOX -> PDCheckBox(form).also {
                it.partialName = spec.name
                val w = widget()
                appearances(document, w, "Yes", rect)
                it.widgets = listOf(w)
                form.fields.add(it)
                if (spec.default == "true" || spec.default == "Yes") it.check() else it.unCheck()
            }
            TYPE_RADIO -> PDRadioButton(form).also {
                it.partialName = spec.name
                it.setRadiosInUnison(false)
                val widgets = spec.options.mapIndexed { i, option ->
                    val box = PDRectangle(spec.x + i * (spec.width + RADIO_GAP), spec.y, spec.width, spec.height)
                    widget(box).also { w -> appearances(document, w, option, box) }
                }
                it.widgets = widgets
                it.exportValues = spec.options
                form.fields.add(it)
                if (spec.default.isNotEmpty()) it.setValue(spec.default)
            }
            TYPE_BUTTON -> PDPushButton(form).also {
                it.partialName = spec.name
                it.widgets = listOf(widget())
                form.fields.add(it)
            }
            else -> PDSignatureField(form).also {
                it.partialName = spec.name
                it.widgets = listOf(widget())
                form.fields.add(it)
            }
        }
        check(field.fullyQualifiedName == spec.name)
    }

    private fun appearances(document: PDDocument, widget: PDAnnotationWidget, onName: String, box: PDRectangle) {
        val width = box.width
        val height = box.height
        fun stream(draw: String): PDAppearanceStream {
            val appearance = PDAppearanceStream(document)
            appearance.bBox = PDRectangle(width, height)
            appearance.resources = PDResources()
            appearance.contentStream.createOutputStream().use { it.write(draw.toByteArray(Charsets.US_ASCII)) }
            return appearance
        }
        val frame = "q 0 G 1 w 0.5 0.5 ${width - 1} ${height - 1} re S Q"
        val mark = "q 0 G 1.5 w 2 2 m ${width - 2} ${height - 2} l ${width - 2} 2 m 2 ${height - 2} l S Q"
        val dictionary = PDAppearanceDictionary()
        val entry = org.apache.pdfbox.cos.COSDictionary()
        entry.setItem(COSName.getPDFName(onName), stream("$frame $mark").cosObject)
        entry.setItem(COSName.getPDFName(OFF), stream(frame).cosObject)
        dictionary.setNormalAppearance(PDAppearanceEntry(entry))
        widget.appearance = dictionary
        widget.setAppearanceState(OFF)
    }

    private fun parseValues(raw: ByteArray): Map<String, JsonNode> {
        val text = String(raw, Charsets.UTF_8).trimStart('\uFEFF').trim()
        return when {
            text.startsWith("%FDF") -> fdfValues { Loader.loadFDF(ByteArrayInputStream(raw)) }
            text.startsWith("<") -> fdfValues { Loader.loadXFDF(ByteArrayInputStream(raw)) }
            else -> jsonValues(text)
        }
    }

    private fun jsonValues(text: String): Map<String, JsonNode> {
        val tree = try {
            mapper.readTree(text)
        } catch (e: Exception) {
            throw OptionProblem(VALUES, "The field values are not valid JSON: ${e.message?.lineSequence()?.firstOrNull()}")
        }
        if (tree == null || !tree.isObject) throw OptionProblem(VALUES, "The field values must be a JSON object of name and value pairs")
        val result = LinkedHashMap<String, JsonNode>()
        tree.fields().forEach { (key, value) -> result[key] = value }
        return result
    }

    private fun fdfValues(open: () -> org.apache.pdfbox.pdmodel.fdf.FDFDocument): Map<String, JsonNode> {
        val result = LinkedHashMap<String, JsonNode>()
        try {
            open().use { fdf ->
                val fields = fdf.catalog.fdf?.fields.orEmpty()
                fun walk(prefix: String, field: org.apache.pdfbox.pdmodel.fdf.FDFField) {
                    val name = listOfNotNull(prefix.ifEmpty { null }, field.partialFieldName).joinToString(".")
                    val kids = field.kids.orEmpty()
                    if (kids.isNotEmpty()) kids.forEach { walk(name, it) }
                    val value = field.value
                    if (value != null) {
                        result[name] = if (value is List<*>) {
                            ArrayNode(JsonNodeFactory.instance).also { a -> value.forEach { a.add(it.toString()) } }
                        } else {
                            JsonNodeFactory.instance.textNode(value.toString())
                        }
                    }
                }
                fields.forEach { walk("", it) }
            }
        } catch (e: java.io.IOException) {
            throw OptionProblem(null, "The FDF or XFDF data is not readable: ${e.message}")
        }
        return result
    }

    private class FieldSpec(
        val name: String, val type: String, val page: Int,
        val x: Float, val y: Float, val width: Float, val height: Float,
        val default: String, val options: List<String>
    )

    private fun parseFields(text: String, document: PDDocument): List<FieldSpec> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) throw OptionProblem(FIELDS, "Enter at least one field as name|type|page|x,y,width,height|default|options")
        val taken = document.documentCatalog.acroForm?.let { form -> form.fieldTree.map { it.fullyQualifiedName }.toMutableSet() } ?: mutableSetOf()
        return lines.map { line ->
            val parts = line.split('|').map { it.trim() }
            val bad = { reason: String -> OptionProblem(FIELDS, "Field '$line': $reason") }
            if (parts.size < 4) throw bad("expected name|type|page|x,y,width,height")
            val name = parts[0]
            if (name.isEmpty() || '.' in name) throw bad("the name must be non-empty and contain no dot")
            if (!taken.add(name)) throw bad("a field named '$name' already exists")
            val type = parts[1].lowercase()
            if (type !in FIELD_TYPES) throw bad("unknown type '${parts[1]}'; use ${FIELD_TYPES.joinToString(", ")}")
            val page = parts[2].toIntOrNull() ?: throw bad("the page must be a number")
            if (page !in 1..document.numberOfPages) throw bad("page $page is outside the document, which has ${document.numberOfPages} pages")
            val rect = parts[3].split(',').map { it.trim().toFloatOrNull() }
            if (rect.size != 4 || rect.any { it == null } || rect[2]!! <= 0f || rect[3]!! <= 0f) {
                throw bad("the rectangle must be x,y,width,height with positive width and height")
            }
            val options = parts.getOrElse(5) { "" }.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            if (type in listOf(TYPE_COMBO, TYPE_LIST, TYPE_RADIO) && options.isEmpty()) throw bad("the type '$type' needs options separated by ;")
            val default = parts.getOrElse(4) { "" }
            if (default.isNotEmpty() && type in listOf(TYPE_COMBO, TYPE_LIST, TYPE_RADIO) && default !in options) {
                throw bad("the default '$default' is not one of the options: ${options.joinToString(", ")}")
            }
            FieldSpec(name, type, page, rect[0]!!, rect[1]!!, rect[2]!!, rect[3]!!, default, options)
        }
    }

    private fun save(document: PDDocument): ByteArray {
        val out = ByteArrayOutputStream()
        document.save(out, CompressParameters.NO_COMPRESSION)
        return out.toByteArray()
    }

    private fun pdf(bytes: ByteArray, details: Map<String, String>, warnings: List<String> = emptyList()) =
        UtilityResult(
            bytes, SyntaxStyle.NONE, details + ("fileName" to "forms.pdf"), warnings, null,
            OutputKind.BINARY, "pdf", "application/pdf"
        )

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
        const val ID = "pdf.forms"
        const val ACTION = "action"
        const val FORMAT = "format"
        const val VALUES = "values"
        const val FIELDS = "fields"
        const val FILE_NAME = "fileName"
        const val TARGET = "target"
        const val OVERWRITE = "overwrite"

        const val ACTION_LIST = "list"
        const val ACTION_FILL = "fill"
        const val ACTION_EXPORT = "export"
        const val ACTION_IMPORT = "import"
        const val ACTION_FLATTEN = "flatten"
        const val ACTION_CREATE = "create"
        val ACTIONS: List<String> = listOf(ACTION_LIST, ACTION_FILL, ACTION_EXPORT, ACTION_IMPORT, ACTION_FLATTEN, ACTION_CREATE)

        const val FORMAT_JSON = "json"
        const val FORMAT_FDF = "fdf"
        const val FORMAT_XFDF = "xfdf"
        val FORMATS: List<String> = listOf(FORMAT_JSON, FORMAT_FDF, FORMAT_XFDF)

        const val TYPE_TEXT = "text"
        const val TYPE_CHECKBOX = "checkbox"
        const val TYPE_RADIO = "radio"
        const val TYPE_COMBO = "combo"
        const val TYPE_LIST = "list"
        const val TYPE_BUTTON = "button"
        const val TYPE_SIGNATURE = "signature"
        val FIELD_TYPES: List<String> =
            listOf(TYPE_TEXT, TYPE_CHECKBOX, TYPE_RADIO, TYPE_COMBO, TYPE_LIST, TYPE_BUTTON, TYPE_SIGNATURE)

        const val NO_FORM = "The document has no form fields"
        const val XFA_WARNING = "The document contains XFA form data, which is not supported; only AcroForm fields are processed"
        const val SIGNED_WARNING = "The document is signed; changing it invalidates the existing signatures"

        private const val OFF = "Off"
        private const val FONT_NAME = "Helv"
        private const val DEFAULT_APPEARANCE = "/Helv 12 Tf 0 g"
        private const val RADIO_GAP = 4f
        private const val PROGRESS_OPENED = 10
        private const val PROGRESS_DONE = 100

        private val mapper = ObjectMapper()
    }
}
