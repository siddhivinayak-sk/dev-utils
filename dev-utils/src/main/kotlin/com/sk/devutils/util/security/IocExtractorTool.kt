package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.inspect.RegexCancelledException
import com.sk.devutils.util.inspect.RegexGuard
import com.sk.devutils.util.inspect.RegexStackExhaustedError
import com.sk.devutils.util.inspect.RegexTimeoutException
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Locale

enum class IocType(val csvName: String, val caseInsensitive: Boolean) {
    URL("url", false),
    DOMAIN("domain", true),
    IPV4("ipv4", false),
    IPV6("ipv6", true),
    EMAIL("email", true),
    MD5("md5", true),
    SHA1("sha1", true),
    SHA256("sha256", true),
    SHA512("sha512", true)
}

data class IocIndicator(
    val type: IocType,
    val value: String,
    val original: String,
    val defanged: Boolean
)

class IocExtractorTool(private val timeoutMillis: Long? = null) : Utility {
    init {
        require(timeoutMillis == null || timeoutMillis > 0) { "timeoutMillis must be positive when set" }
    }

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = message("name"),
        category = UtilityCategory.SECURITY,
        summary = message("summary"),
        inputKind = InputKind.TEXT_OR_FILE,
        options = listOf(
            UtilityOption.Choice(EXPORT, message("option.$EXPORT"), EXPORT_VALUES, EXPORT_PLAIN),
            UtilityOption.Toggle(KEEP_DEFANGED, message("option.$KEEP_DEFANGED"), false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = true
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> = optionFindings(request.options)

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val export = request.options[EXPORT]?.trim() ?: EXPORT_PLAIN
        val keepDefanged = request.options[KEEP_DEFANGED]?.trim() == TRUE_VALUE
        val text = String(request.input, request.charset)
        val groups = extract(text, request.cancellation) { request.progress.report(it) }
        val all = groups.values.flatten()
        val output = if (export == EXPORT_CSV) csvOf(groups, keepDefanged) else plainOf(groups, keepDefanged)
        val warnings = if (all.isEmpty()) listOf(message("warning.none")) else emptyList()
        val previewGroups = LinkedHashMap<String, List<String>>()
        groups.forEach { (type, items) ->
            previewGroups[groupTitle(type, items.size)] = items.map { previewItem(it, keepDefanged) }
        }
        val preview = PreviewModel.GroupedLists(previewGroups)
        return UtilityResult(
            output.toByteArray(request.charset),
            SyntaxStyle.NONE,
            detailsOf(groups, all, export, keepDefanged),
            warnings,
            preview
        )
    }

    override fun supportsStreaming(): Boolean = false

    fun extract(
        text: String,
        cancellation: CancellationToken = CancellationToken.NEVER,
        progress: (Int) -> Unit = {}
    ): Map<IocType, List<IocIndicator>> {
        val deadline = timeoutMillis?.let { RegexGuard.deadlineAfter(it) }
        return try {
            IocScan(text, deadline, cancellation, progress).run()
        } catch (overflow: StackOverflowError) {
            throw RegexStackExhaustedError(overflow)
        }
    }

    private fun plainOf(groups: Map<IocType, List<IocIndicator>>, keepDefanged: Boolean): String =
        groups.filterValues { it.isNotEmpty() }.entries.joinToString(BLOCK_SEPARATOR) { (type, items) ->
            (listOf(groupTitle(type, items.size)) + items.map { shown(it, keepDefanged) }).joinToString(LINE_FEED)
        }

    private fun csvOf(groups: Map<IocType, List<IocIndicator>>, keepDefanged: Boolean): String {
        val rows = mutableListOf(CSV_HEADER)
        groups.values.flatten().forEach { rows += csvField(it.type.csvName) + "," + csvField(shown(it, keepDefanged)) }
        return rows.joinToString(LINE_FEED) + LINE_FEED
    }

    private fun csvField(value: String): String {
        val quote = value.any { it == ',' || it == '"' || it == '\r' || it == '\n' } ||
            value.startsWith(' ') || value.endsWith(' ')
        return if (quote) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }

    private fun shown(indicator: IocIndicator, keepDefanged: Boolean): String =
        if (keepDefanged) indicator.original else indicator.value

    private fun previewItem(indicator: IocIndicator, keepDefanged: Boolean): String = when {
        !indicator.defanged -> indicator.value
        keepDefanged -> message("preview.refanged", indicator.original, indicator.value)
        else -> message("preview.defanged", indicator.value, indicator.original)
    }

    private fun groupTitle(type: IocType, count: Int): String =
        message("group", message("type.${type.name}"), count.toString())

    private fun detailsOf(
        groups: Map<IocType, List<IocIndicator>>,
        all: List<IocIndicator>,
        export: String,
        keepDefanged: Boolean
    ): Map<String, String> {
        val details = linkedMapOf(
            DETAIL_TOTAL to all.size.toString(),
            DETAIL_DEFANGED to all.count { it.defanged }.toString(),
            DETAIL_EXPORT to export,
            DETAIL_KEEP_DEFANGED to keepDefanged.toString()
        )
        groups.forEach { (type, items) -> details[DETAIL_COUNT_PREFIX + type.csvName] = items.size.toString() }
        return details
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> {
        val findings = mutableListOf<UtilityFinding>()
        options[EXPORT]?.let {
            if (it.trim() !in EXPORT_VALUES) {
                findings += UtilityFinding(EXPORT, Messages.text("option.invalid.choice"), EXPORT_VALUES, null)
            }
        }
        options[KEEP_DEFANGED]?.let {
            if (it.trim() != TRUE_VALUE && it.trim() != FALSE_VALUE) {
                val allowed = listOf(TRUE_VALUE, FALSE_VALUE)
                findings += UtilityFinding(KEEP_DEFANGED, Messages.text("option.invalid.toggle"), allowed, null)
            }
        }
        return findings
    }

    companion object {
        const val ID = "ioc-extractor"
        const val EXPORT = "export"
        const val KEEP_DEFANGED = "keepDefanged"
        const val EXPORT_PLAIN = "PLAIN"
        const val EXPORT_CSV = "CSV"
        const val CSV_HEADER = "type,indicator"
        const val DETAIL_TOTAL = "total"
        const val DETAIL_DEFANGED = "defanged"
        const val DETAIL_EXPORT = "export"
        const val DETAIL_KEEP_DEFANGED = "keepDefanged"
        const val DETAIL_COUNT_PREFIX = "count."
        val EXPORT_VALUES: List<String> = listOf(EXPORT_PLAIN, EXPORT_CSV)
        private const val KEY_PREFIX = "utility.$ID"
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private const val LINE_FEED = "\n"
        private const val BLOCK_SEPARATOR = "\n\n"

        private fun message(suffix: String, vararg args: Any): String = Messages.text("$KEY_PREFIX.$suffix", *args)
    }
}

private class IocScan(
    private val source: String,
    private val deadline: Long?,
    private val cancellation: CancellationToken,
    private val progress: (Int) -> Unit
) {
    private val groups = LinkedHashMap<IocType, LinkedHashMap<String, IocIndicator>>().apply {
        IocType.entries.forEach { put(it, LinkedHashMap()) }
    }
    private lateinit var normalized: String
    private var startMap: IntArray? = null
    private var endMap: IntArray? = null
    private var polls = 0

    fun run(): Map<IocType, List<IocIndicator>> {
        poll(force = true)
        normalize()
        progress(PROGRESS_NORMALIZED)
        scanUrls()
        scanDomains()
        scanAddresses()
        scanEmails()
        scanHashes()
        progress(PROGRESS_COMPLETE)
        val result = LinkedHashMap<IocType, List<IocIndicator>>()
        groups.forEach { (type, items) -> result[type] = items.values.toList() }
        return result
    }

    private fun normalize() {
        val tokens = IocPatterns.DEFANG_TOKEN.findAll(guarded(source)).toList()
        if (tokens.isEmpty()) {
            normalized = source
            return
        }
        val builder = StringBuilder(source.length)
        val starts = IntArray(source.length)
        val ends = IntArray(source.length)
        var last = 0
        fun copy(until: Int) {
            for (index in last until until) {
                starts[builder.length] = index
                ends[builder.length] = index + 1
                builder.append(source[index])
            }
        }
        for (token in tokens) {
            poll()
            val tokenStart = token.range.first
            val tokenEnd = token.range.last + 1
            copy(tokenStart)
            for (char in refang(token.value)) {
                starts[builder.length] = tokenStart
                ends[builder.length] = tokenEnd
                builder.append(char)
            }
            last = tokenEnd
        }
        copy(source.length)
        normalized = builder.toString()
        startMap = starts
        endMap = ends
    }

    private fun refang(token: String): String {
        val lower = token.trim().lowercase(Locale.ROOT)
        return when {
            "//" in lower -> "://"
            '.' in lower || "dot" in lower -> "."
            '@' in lower || "at" in lower -> "@"
            lower.startsWith("h") -> "http"
            else -> "ftp"
        }
    }

    private fun scanUrls() {
        for (match in matches(IocPatterns.URL)) {
            val start = match.range.first
            val value = match.value.substring(0, trimmedLength(match.value))
            if (validUrl(value)) add(IocType.URL, start, start + value.length, value)
        }
        progress(PROGRESS_URLS)
    }

    private fun scanDomains() {
        for (match in matches(IocPatterns.DOMAIN)) {
            val start = match.range.first
            val end = match.range.last + 1
            if (IocPatterns.acceptsDomain(match.value, original(start, end) != match.value)) {
                add(IocType.DOMAIN, start, end, match.value)
            }
        }
        progress(PROGRESS_DOMAINS)
    }

    private fun scanAddresses() {
        val ipv6Ranges = mutableListOf<IntRange>()
        for (match in matches(IocPatterns.IPV6_CANDIDATE)) {
            val value = if (match.value.endsWith(":") && !match.value.endsWith("::")) match.value.dropLast(1) else match.value
            if (value.any { it.isDigit() } && IocPatterns.isIpv6(value)) {
                val start = match.range.first
                ipv6Ranges += start until start + value.length
                add(IocType.IPV6, start, start + value.length, value)
            }
        }
        var cursor = 0
        for (match in matches(IocPatterns.IPV4)) {
            while (cursor < ipv6Ranges.size && ipv6Ranges[cursor].last < match.range.first) cursor++
            val inside = cursor < ipv6Ranges.size && match.range.first >= ipv6Ranges[cursor].first &&
                match.range.last <= ipv6Ranges[cursor].last
            if (!inside) add(IocType.IPV4, match.range.first, match.range.last + 1, match.value)
        }
        progress(PROGRESS_ADDRESSES)
    }

    private fun scanEmails() {
        for (match in matches(IocPatterns.EMAIL)) {
            if (IocPatterns.acceptsDomain(match.value.substringAfterLast('@'), true)) {
                add(IocType.EMAIL, match.range.first, match.range.last + 1, match.value)
            }
        }
        progress(PROGRESS_EMAILS)
    }

    private fun scanHashes() {
        for (match in matches(IocPatterns.HASH)) {
            val type = when (match.value.length) {
                MD5_LENGTH -> IocType.MD5
                SHA1_LENGTH -> IocType.SHA1
                SHA256_LENGTH -> IocType.SHA256
                SHA512_LENGTH -> IocType.SHA512
                else -> null
            }
            if (type != null) add(type, match.range.first, match.range.last + 1, match.value)
        }
    }

    private fun matches(regex: Regex): Sequence<MatchResult> =
        regex.findAll(guarded(normalized)).onEach { poll() }

    private fun guarded(text: String): CharSequence = RegexGuard.guard(text, deadline, cancellation)

    private fun add(type: IocType, start: Int, end: Int, value: String) {
        val original = original(start, end)
        val defanged = original != value
        val key = if (type.caseInsensitive) value.lowercase(Locale.ROOT) else value
        val items = groups.getValue(type)
        val existing = items[key]
        if (existing == null) {
            items[key] = IocIndicator(type, value, original, defanged)
        } else if (defanged && !existing.defanged) {
            items[key] = existing.copy(original = original, defanged = true)
        }
    }

    private fun original(start: Int, end: Int): String {
        val starts = startMap ?: return source.substring(start, end)
        val ends = endMap ?: return source.substring(start, end)
        return source.substring(starts[start], ends[end - 1])
    }

    private fun trimmedLength(value: String): Int {
        var end = value.length
        while (end > 0) {
            val drop = when (val last = value[end - 1]) {
                ')' -> unbalanced(value, end, '(', last)
                ']' -> unbalanced(value, end, '[', last)
                else -> last in TRAILING_PUNCTUATION
            }
            if (!drop) break
            end--
        }
        return end
    }

    private fun unbalanced(value: String, end: Int, open: Char, close: Char): Boolean {
        var opened = 0
        var closed = 0
        for (index in 0 until end) {
            if (value[index] == open) opened++ else if (value[index] == close) closed++
        }
        return closed > opened
    }

    private fun validUrl(value: String): Boolean {
        val rest = value.substringAfter("://")
        val pathStart = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (pathStart < 0) rest else rest.substring(0, pathStart)
        val hostPort = authority.substringAfterLast('@')
        if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            if (close < 0 || !IocPatterns.isIpv6(hostPort.substring(1, close))) return false
            return validPort(hostPort.substring(close + 1).removePrefix(":"), hostPort.length > close + 1)
        }
        val host = hostPort.substringBefore(':')
        val hasPort = ':' in hostPort
        return IocPatterns.URL_HOST.matches(host) && validPort(hostPort.substringAfter(':', ""), hasPort)
    }

    private fun validPort(port: String, present: Boolean): Boolean =
        !present || (port.length <= MAX_PORT_DIGITS && port.all { it in '0'..'9' })

    private fun poll(force: Boolean = false) {
        polls++
        if (!force && (polls and POLL_MASK) != 0) return
        if (cancellation.cancelled) throw RegexCancelledException()
        val limit = deadline ?: return
        if (System.nanoTime() - limit > 0) throw RegexTimeoutException()
    }

    private companion object {
        const val TRAILING_PUNCTUATION = ".,;:!?'\"*"
        const val POLL_MASK = 0xFF
        const val MAX_PORT_DIGITS = 5
        const val MD5_LENGTH = 32
        const val SHA1_LENGTH = 40
        const val SHA256_LENGTH = 64
        const val SHA512_LENGTH = 128
        const val PROGRESS_NORMALIZED = 10
        const val PROGRESS_URLS = 30
        const val PROGRESS_DOMAINS = 50
        const val PROGRESS_ADDRESSES = 70
        const val PROGRESS_EMAILS = 85
        const val PROGRESS_COMPLETE = 100
    }
}

private object IocPatterns {
    private const val LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"
    private const val DOMAIN_BODY = "(?:$LABEL\\.)+(?:[A-Za-z]{2,63}|[Xx][Nn]--[A-Za-z0-9-]{1,59})"
    private const val DOMAIN_END = "(?![\\w-]|\\.[A-Za-z0-9])"
    private const val OCTET = "(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)"
    private const val IPV4_BODY = "(?:$OCTET\\.){3}$OCTET"
    private const val HOST_LABEL = "[\\p{L}\\p{N}](?:[\\p{L}\\p{N}_-]*[\\p{L}\\p{N}])?"

    val DEFANG_TOKEN = Regex(
        "\\[\\.]|\\(\\.\\)|\\{\\.}|" +
            " ?(?:\\[dot]|\\(dot\\)|\\{dot}) ?|" +
            "\\[://]|\\[:]//|" +
            "\\[@]|\\(@\\)|\\{@}|" +
            " ?(?:\\[at]|\\(at\\)|\\{at}) ?|" +
            "\\bhxxp(?=s?(?::|\\[:))|\\bfxp(?=s?(?::|\\[:))",
        RegexOption.IGNORE_CASE
    )
    val URL = Regex("\\b(?:https?|ftp)://[^\\s<>\"'`{}|\\\\^]+", RegexOption.IGNORE_CASE)
    val URL_HOST = Regex("$HOST_LABEL(?:\\.$HOST_LABEL)*\\.?")
    val DOMAIN = Regex("(?<![\\w.-])$DOMAIN_BODY$DOMAIN_END")
    val EMAIL = Regex("(?<![\\w.%+/-])[A-Za-z0-9_][A-Za-z0-9._%+-]{0,63}@$DOMAIN_BODY$DOMAIN_END")
    val IPV4 = Regex("(?<![\\w.])$IPV4_BODY(?!\\w|\\.\\d)")
    val IPV6_CANDIDATE = Regex("(?<![0-9A-Za-z:.])[0-9A-Fa-f:]{2,39}(?:(?:\\.\\d{1,3}){3})?(?![0-9A-Za-z:]|\\.\\d)")
    val HASH = Regex("(?<![0-9A-Za-z_])[0-9A-Fa-f]{32,}(?![0-9A-Za-z_])")
    private val IPV4_EXACT = Regex(IPV4_BODY)
    private val HEX_GROUP = Regex("[0-9A-Fa-f]{1,4}")

    private val GENERIC_TLDS = (
        "com net org info biz edu gov mil int arpa name pro mobi asia tel travel jobs museum aero coop cat post " +
            "app dev xyz top online site club shop store tech live cloud icu vip work link click space website fun " +
            "life today world email support services solutions digital network systems security zone page blog news " +
            "media agency company group global ltd llc inc one win bid loan download stream review party date racing " +
            "men trade science cricket accountant faith gdn rest bar buzz monster cyou sbs cfd quest lol mom rocks " +
            "ninja guru center host press run studio software tools team cc tv me io ai co uk eu su ac onion"
        ).split(' ').toSet()
    private val TLDS: Set<String> = GENERIC_TLDS + Locale.getISOCountries().map { it.lowercase(Locale.ROOT) }
    private val FILE_LIKE_TLDS = setOf("py", "sh", "md", "ps", "so", "mk", "ml")

    fun acceptsDomain(domain: String, defanged: Boolean): Boolean {
        val tld = domain.substringAfterLast('.').lowercase(Locale.ROOT)
        if (tld.startsWith("xn--")) return true
        if (tld !in TLDS) return false
        return defanged || tld !in FILE_LIKE_TLDS || domain.count { it == '.' } > 1
    }

    fun isIpv6(value: String): Boolean {
        if (value.count { it == ':' } < 2) return false
        val lastColon = value.lastIndexOf(':')
        val tail = value.substring(lastColon + 1)
        val expanded = if ('.' in tail) {
            if (!IPV4_EXACT.matches(tail)) return false
            value.substring(0, lastColon + 1) + "0:0"
        } else {
            value
        }
        val halves = expanded.split("::")
        if (halves.size > 2) return false
        val groups = halves.map { if (it.isEmpty()) emptyList() else it.split(':') }
        if (groups.flatten().any { !HEX_GROUP.matches(it) }) return false
        val count = groups.sumOf { it.size }
        return if (halves.size == 2) count <= 7 else count == 8
    }
}
