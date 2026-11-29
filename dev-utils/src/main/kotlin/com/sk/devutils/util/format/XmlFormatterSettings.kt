package com.sk.devutils.util.format

enum class XmlFormatterMode { FORMAT, MINIFY }

enum class XmlFormatterIndent { SPACES, TABS }

data class XmlFormatterSettings(
    val mode: XmlFormatterMode = XmlFormatterMode.FORMAT,
    val indentStyle: XmlFormatterIndent = XmlFormatterIndent.SPACES,
    val indentWidth: Int = 2,
    val attributePerLine: Boolean = false,
    val attributeThreshold: Int = 3
) {
    init {
        require(indentWidth >= 0) { "indentWidth must not be negative" }
        require(attributeThreshold >= 0) { "attributeThreshold must not be negative" }
    }
}
