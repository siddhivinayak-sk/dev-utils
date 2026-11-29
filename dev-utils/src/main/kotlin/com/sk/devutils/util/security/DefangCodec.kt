package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.inspect.RegexCancelledException
import com.sk.devutils.util.inspect.RegexGuard
import java.util.Locale
import java.util.regex.Matcher
import java.util.regex.Pattern

enum class DefangMode { DEFANG, REFANG }

enum class DefangIndicatorType { URL, EMAIL, IPV4, IPV6, DOMAIN, OTHER }

data class DefangOutcome(
    val text: String,
    val found: Int,
    val changedByType: Map<DefangIndicatorType, Int>
) {
    val changed: Int get() = changedByType.values.sum()
}

object DefangCodec {
    const val DOT_MARK = "[.]"
    const val AT_MARK = "[@]"
    const val COLON_MARK = "[:]"
    const val SCHEME_MARK = "[://]"

    private enum class Shape { URL, EMAIL, IPV6, DOTTED }

    private class Rewrite(val text: String, val type: DefangIndicatorType)

    private class UrlParts(val scheme: String, val userInfo: String, val host: String, val tail: String)

    private const val DOT_VARIANTS = """\[\.\]|\(\.\)|\{\.\}|(?i:\[dot\]|\(dot\)|\{dot\})"""
    private const val DOT = """(?:\.|$DOT_VARIANTS)"""
    private const val LABEL = """[A-Za-z0-9_-]++"""
    private const val HOST_RUN = """$LABEL(?:$DOT$LABEL)+"""
    private const val AT = """(?:@|\[@\]|(?i:\[at\]|\(at\)))"""
    private const val LOCAL_PART = """[A-Za-z0-9_%+-]++(?:$DOT[A-Za-z0-9_%+-]++)*"""
    private const val URL_SHAPE =
        """(?<![A-Za-z0-9])(?i:h(?:tt|xx)ps?|f[tx]ps?)(?:://|\[://\]|\[:\]//)[^\s<>"'`]*"""
    private const val EMAIL_SHAPE = """(?<![A-Za-z0-9._%+-])$LOCAL_PART$AT$HOST_RUN"""
    private const val IPV6_SHAPE =
        """(?<![0-9A-Za-z:])(?:[0-9A-Fa-f]{0,4}(?::|\[:\])){2,8}[0-9A-Fa-f]{0,4}(?![0-9A-Za-z:]|\[:\]|\.[0-9])"""
    private const val DOTTED_SHAPE = """(?<![A-Za-z0-9_-])$HOST_RUN"""
    private const val GROUP_URL = "url"
    private const val GROUP_EMAIL = "email"
    private const val GROUP_IPV6 = "ipv6"
    private const val SCHEME_SEPARATOR = "://"
    private const val URL_TRAILING = ".,;:!?"
    private const val MAX_LABEL = 63
    private const val MAX_DOMAIN = 253
    private const val MAX_OCTET = 255
    private const val OCTET_DIGITS = 3
    private const val IPV4_PARTS = 4
    private const val IPV6_GROUPS = 8
    private const val IPV6_GROUP_DIGITS = 4

    private val TOKEN: Pattern = Pattern.compile(
        "(?<$GROUP_URL>$URL_SHAPE)|(?<$GROUP_EMAIL>$EMAIL_SHAPE)|(?<$GROUP_IPV6>$IPV6_SHAPE)|$DOTTED_SHAPE"
    )
    private val DOT_VARIANT_PATTERN = Regex(DOT_VARIANTS)
    private val AT_VARIANT_PATTERN = Regex("""\[@\]|(?i:\[at\]|\(at\))""")
    private val SCHEME_VARIANT_PATTERN = Regex("""\[://\]|\[:\]//""")

    private val GENERIC_TLDS = (
        "com net org edu gov mil int arpa info biz name pro mobi asia tel travel jobs cat coop aero museum " +
            "xxx post app dev xyz top online site club shop store tech space website live life world today " +
            "news blog cloud link click download zip mov icu vip win bid loan work party review stream " +
            "racing date men gdn kim science trade webcam email group support digital network page best fun " +
            "buzz rest bar host press monster cyou sbs cfd lol uno bond quest"
        ).split(' ').toSet()

    private val COUNTRY_TLDS = (
        "ac ad ae af ag ai al am ao aq ar as at au aw ax az ba bb bd be bf bg bh bi bj bm bn bo br bs bt " +
            "bw by bz ca cc cd cf cg ch ci ck cl cm cn co cr cu cv cw cx cy cz de dj dk dm do dz ec ee eg " +
            "er es et eu fi fj fk fm fo fr ga gd ge gf gg gh gi gl gm gn gp gq gr gs gt gu gw gy hk hm hn " +
            "hr ht hu id ie il im in io iq ir is it je jm jo jp ke kg kh ki km kn kp kr kw ky kz la lb lc " +
            "li lk lr ls lt lu lv ly ma mc md me mg mh mk ml mm mn mo mp mq mr ms mt mu mv mw mx my mz na " +
            "nc ne nf ng ni nl no np nr nu nz om pa pe pf pg ph pk pl pm pn pr ps pt pw py qa re ro rs ru " +
            "rw sa sb sc sd se sg sh si sk sl sm sn so sr ss st su sv sx sy sz tc td tf tg th tj tk tl tm " +
            "tn to tr tt tv tw tz ua ug uk us uy uz va vc ve vg vi vn vu wf ws ye yt za zm zw"
        ).split(' ').toSet()

    val TOP_LEVEL_DOMAINS: Set<String> = GENERIC_TLDS + COUNTRY_TLDS

    val FILE_EXTENSION_TLDS: Set<String> =
        "zip mov md py sh rs pl ps so mk am ml tf pm cc sc gs".split(' ').toSet()

    fun defang(text: String, cancellation: CancellationToken = CancellationToken.NEVER): String =
        transform(text, DefangMode.DEFANG, cancellation).text

    fun refang(text: String, cancellation: CancellationToken = CancellationToken.NEVER): String =
        transform(text, DefangMode.REFANG, cancellation).text

    fun transform(
        text: String,
        mode: DefangMode,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): DefangOutcome {
        val matcher = TOKEN.matcher(RegexGuard.guard(text, null, cancellation))
        val output = StringBuilder(text.length + text.length / IPV6_GROUPS)
        val changed = LinkedHashMap<DefangIndicatorType, Int>()
        var found = 0
        var copied = 0
        while (matcher.find()) {
            if (cancellation.cancelled) throw RegexCancelledException()
            val shape = shapeOf(matcher)
            val start = matcher.start()
            val matched = text.substring(start, matcher.end())
            val token = if (shape == Shape.URL) trimUrl(matched) else matched
            val rewrite = rewrite(token, shape, mode) ?: continue
            found++
            if (rewrite.text == token) continue
            output.append(text, copied, start).append(rewrite.text)
            copied = start + token.length
            changed.merge(rewrite.type, 1, Int::plus)
        }
        output.append(text, copied, text.length)
        return DefangOutcome(output.toString(), found, changed)
    }

    private fun shapeOf(matcher: Matcher): Shape = when {
        matcher.group(GROUP_URL) != null -> Shape.URL
        matcher.group(GROUP_EMAIL) != null -> Shape.EMAIL
        matcher.group(GROUP_IPV6) != null -> Shape.IPV6
        else -> Shape.DOTTED
    }

    private fun rewrite(token: String, shape: Shape, mode: DefangMode): Rewrite? {
        val plain = plainOf(token, shape)
        if (mode == DefangMode.REFANG) {
            return if (plain == token) null else Rewrite(plain, typeOf(plain, shape) ?: DefangIndicatorType.OTHER)
        }
        val type = typeOf(plain, shape) ?: return null
        return Rewrite(defanged(plain, type), type)
    }

    private fun plainOf(token: String, shape: Shape): String {
        val schemeFanged = if (shape == Shape.URL) refangScheme(token) else token
        val separators = SCHEME_VARIANT_PATTERN.replace(schemeFanged, SCHEME_SEPARATOR)
        val dots = DOT_VARIANT_PATTERN.replace(separators, ".")
        return AT_VARIANT_PATTERN.replace(dots, "@").replace(COLON_MARK, ":")
    }

    private fun typeOf(plain: String, shape: Shape): DefangIndicatorType? = when (shape) {
        Shape.URL -> if (urlParts(plain) != null) DefangIndicatorType.URL else null
        Shape.EMAIL -> if (isEmail(plain)) DefangIndicatorType.EMAIL else null
        Shape.IPV6 -> if (isIpv6(plain)) DefangIndicatorType.IPV6 else null
        Shape.DOTTED -> dottedType(plain, true)
    }

    private fun defanged(plain: String, type: DefangIndicatorType): String = when (type) {
        DefangIndicatorType.URL -> defangUrl(plain)
        DefangIndicatorType.EMAIL -> {
            val at = plain.lastIndexOf('@')
            plain.substring(0, at) + AT_MARK + bracketDots(plain.substring(at + 1))
        }
        DefangIndicatorType.IPV6 -> plain.replace(":", COLON_MARK)
        DefangIndicatorType.IPV4, DefangIndicatorType.DOMAIN, DefangIndicatorType.OTHER -> bracketDots(plain)
    }

    private fun bracketDots(value: String): String = value.replace(".", DOT_MARK)

    private fun defangUrl(plain: String): String {
        val parts = requireNotNull(urlParts(plain))
        val host = if (parts.host.startsWith("[")) parts.host else bracketDots(parts.host)
        return defangScheme(parts.scheme) + SCHEME_MARK + parts.userInfo + host + parts.tail
    }

    private fun defangScheme(scheme: String): String = scheme.map {
        when (it) {
            't' -> 'x'
            'T' -> 'X'
            else -> it
        }
    }.joinToString("")

    private fun refangScheme(token: String): String {
        val end = token.indexOfFirst { !it.isLetter() }.let { if (it < 0) token.length else it }
        val lowerLead = token.first().isLowerCase()
        val scheme = token.substring(0, end).map {
            when (it) {
                'x' -> 't'
                'X' -> if (lowerLead) 't' else 'T'
                else -> it
            }
        }.joinToString("")
        return scheme + token.substring(end)
    }

    private fun trimUrl(token: String): String {
        var end = token.length
        while (end > 0 && trailingOutside(token, end)) end--
        return token.substring(0, end)
    }

    private fun trailingOutside(token: String, end: Int): Boolean = when (val last = token[end - 1]) {
        in URL_TRAILING -> true
        ')' -> unbalanced(token, end, '(', last)
        ']' -> unbalanced(token, end, '[', last)
        '}' -> unbalanced(token, end, '{', last)
        else -> false
    }

    private fun unbalanced(token: String, end: Int, open: Char, close: Char): Boolean {
        var depth = 0
        for (index in 0 until end) {
            when (token[index]) {
                open -> depth++
                close -> depth--
            }
        }
        return depth < 0
    }

    private fun urlParts(plain: String): UrlParts? {
        val separator = plain.indexOf(SCHEME_SEPARATOR)
        if (separator <= 0) return null
        val rest = plain.substring(separator + SCHEME_SEPARATOR.length)
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
        val hostStart = if (authorityEnd == 0) 0 else rest.lastIndexOf('@', authorityEnd - 1) + 1
        val hostEnd = hostEndOf(rest, hostStart, authorityEnd)
        if (hostEnd <= hostStart) return null
        return UrlParts(
            plain.substring(0, separator),
            rest.substring(0, hostStart),
            rest.substring(hostStart, hostEnd),
            rest.substring(hostEnd)
        )
    }

    private fun hostEndOf(rest: String, start: Int, end: Int): Int {
        if (start < end && rest[start] == '[') {
            val close = rest.indexOf(']', start)
            return if (close in start until end) close + 1 else end
        }
        val colon = rest.indexOf(':', start)
        return if (colon in start until end) colon else end
    }

    private fun isEmail(plain: String): Boolean {
        val at = plain.lastIndexOf('@')
        if (at <= 0) return false
        val type = dottedType(plain.substring(at + 1), false)
        return type == DefangIndicatorType.DOMAIN || type == DefangIndicatorType.IPV4
    }

    private fun dottedType(plain: String, bare: Boolean): DefangIndicatorType? {
        val labels = plain.split('.')
        if (labels.any { it.isEmpty() }) return null
        if (labels.all { label -> label.all { it in '0'..'9' } }) {
            return if (isIpv4(labels)) DefangIndicatorType.IPV4 else null
        }
        return if (isDomain(plain, labels, bare)) DefangIndicatorType.DOMAIN else null
    }

    private fun isIpv4(labels: List<String>): Boolean =
        labels.size == IPV4_PARTS && labels.all { it.length <= OCTET_DIGITS && it.toInt() <= MAX_OCTET }

    private fun isDomain(plain: String, labels: List<String>, bare: Boolean): Boolean {
        if (plain.length > MAX_DOMAIN || !labels.all(::isHostLabel)) return false
        val tld = labels.last()
        val lower = tld.lowercase(Locale.ROOT)
        if (!tld.all { it in 'a'..'z' || it in 'A'..'Z' } || lower !in TOP_LEVEL_DOMAINS) return false
        if (!bare) return true
        val uniformCase = tld == lower || tld == tld.uppercase(Locale.ROOT)
        return uniformCase && !(labels.size == 2 && lower in FILE_EXTENSION_TLDS)
    }

    private fun isHostLabel(label: String): Boolean =
        label.length <= MAX_LABEL && !label.startsWith('-') && !label.endsWith('-') &&
            label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }

    private fun isIpv6(plain: String): Boolean {
        if (plain.none { it != ':' }) return false
        val halves = plain.split("::")
        if (halves.size > 2) return false
        val head = ipv6Groups(halves[0]) ?: return false
        if (halves.size == 1) return head.size == IPV6_GROUPS
        val tail = ipv6Groups(halves[1]) ?: return false
        return head.size + tail.size < IPV6_GROUPS
    }

    private fun ipv6Groups(half: String): List<String>? {
        if (half.isEmpty()) return emptyList()
        val groups = half.split(':')
        val valid = groups.all { group ->
            group.length in 1..IPV6_GROUP_DIGITS && group.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        }
        return if (valid) groups else null
    }
}
