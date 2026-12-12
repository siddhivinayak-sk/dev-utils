package com.sk.devutils.util.keywords

internal object ExpansionToolKeywords {

    val all: Map<String, List<String>> = mapOf(
        "jwks-convert" to listOf("jwks", "json web key set", "jwk to pem", "openid discovery", "public key", "spki", "thumbprint"),
        "text-suite" to listOf(
            "uppercase", "lowercase", "sort lines", "remove duplicates", "duplicate line detector",
            "text delimiter", "trim", "line endings", "text transform"
        ),
        "http-client" to listOf("http", "rest", "api", "request", "curl", "get", "post", "response"),
        "notes" to listOf("note", "notepad", "scratchpad", "memo", "todo", "checklist", "markdown note"),
        "pdf.creator" to listOf("create pdf", "text to pdf", "markdown to pdf", "html to pdf", "images to pdf", "render page", "pdf"),
        "pdf.extractor" to listOf("extract text", "pdf text", "pdf images", "attachments", "bookmarks", "metadata", "pdf"),
        "pdf.organizer" to listOf("merge pdf", "split pdf", "rotate pages", "reorder pages", "watermark", "page numbers", "pdf"),
        "pdf.forms" to listOf("pdf form", "fill form", "acroform", "form fields", "xfdf", "fdf", "pdf"),
        "pdf.security" to listOf("encrypt pdf", "decrypt pdf", "pdf password", "sign pdf", "verify signature", "pades", "pdf"),
        "pdf.pdfa-validator" to listOf("pdf/a", "verapdf", "archival pdf", "pdf/ua", "conformance", "validate pdf", "pdf"),
        "pdf.redactor" to listOf("redact pdf", "black out", "remove text", "sanitize pdf", "confidential", "irreversible", "pdf"),
        "pdf.ocr" to listOf("ocr", "tesseract", "scanned pdf", "searchable pdf", "recognize text", "image to text", "pdf"),
        "pdf.pdfa-repairer" to listOf("repair pdf", "fix pdf/a", "pdf/a conversion", "output intent", "xmp metadata", "archival", "pdf")
    )
}
