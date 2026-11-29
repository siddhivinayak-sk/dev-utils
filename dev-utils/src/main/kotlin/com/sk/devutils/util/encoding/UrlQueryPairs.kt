package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.nio.charset.Charset

internal class UrlQueryBuild(val query: String, val pairs: List<Pair<String, String>>)

internal object UrlQueryPairs {
    private const val SCHEME_MARKER = "://"

    fun parse(text: String, charset: Charset, cancellation: CancellationToken): List<Pair<String, String>> {
        val (start, end) = queryBounds(text)
        val pairs = mutableListOf<Pair<String, String>>()
        var segmentStart = start
        while (segmentStart < end) {
            UrlPercentCodec.checkCancelled(cancellation)
            val separator = text.indexOf('&', segmentStart)
            val segmentEnd = if (separator in segmentStart until end) separator else end
            if (segmentEnd > segmentStart) pairs += pairAt(text, segmentStart, segmentEnd, charset, cancellation)
            segmentStart = segmentEnd + 1
        }
        return pairs
    }

    fun render(pairs: List<Pair<String, String>>): String =
        pairs.joinToString("\n") { (name, value) -> "$name=$value" }

    fun build(text: String, charset: Charset, cancellation: CancellationToken): UrlQueryBuild {
        val pairs = mutableListOf<Pair<String, String>>()
        val encoded = mutableListOf<String>()
        for (rawLine in text.split('\n')) {
            UrlPercentCodec.checkCancelled(cancellation)
            val line = rawLine.removeSuffix("\r")
            if (line.isBlank()) continue
            val separator = line.indexOf('=')
            val name = if (separator < 0) line else line.substring(0, separator)
            val value = if (separator < 0) "" else line.substring(separator + 1)
            pairs += name to value
            val encodedName = UrlPercentCodec.encodeComponent(name, charset, cancellation)
            encoded += if (separator < 0) {
                encodedName
            } else {
                encodedName + "=" + UrlPercentCodec.encodeComponent(value, charset, cancellation)
            }
        }
        return UrlQueryBuild(encoded.joinToString("&"), pairs)
    }

    private fun pairAt(
        text: String,
        start: Int,
        end: Int,
        charset: Charset,
        cancellation: CancellationToken
    ): Pair<String, String> {
        val separator = text.indexOf('=', start)
        val nameEnd = if (separator in start until end) separator else end
        val name = decodePart(text, start, nameEnd, charset, cancellation)
        val value = if (nameEnd < end) decodePart(text, nameEnd + 1, end, charset, cancellation) else ""
        return name to value
    }

    private fun decodePart(text: String, start: Int, end: Int, charset: Charset, cancellation: CancellationToken): String =
        UrlPercentCodec.decodeOrThrow(text.substring(start, end), charset, true, cancellation, text, start)

    private fun queryBounds(text: String): Pair<Int, Int> {
        var start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0) return 0 to 0
        var end = text.indexOfLast { !it.isWhitespace() } + 1
        val question = text.indexOf('?', start)
        if (question in start until end) {
            start = question + 1
        } else if (text.substring(start, end).contains(SCHEME_MARKER)) {
            return end to end
        }
        val fragment = text.indexOf('#', start)
        if (fragment in start until end) end = fragment
        return start to end
    }
}
