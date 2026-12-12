package com.sk.devutils.util.spi

import java.time.Instant
import java.time.ZoneId

sealed interface PreviewModel {

    data class Image(
        val pngBytes: ByteArray,
        val width: Int,
        val height: Int,
        val format: String
    ) : PreviewModel {

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Image) return false
            return pngBytes.contentEquals(other.pngBytes) &&
                width == other.width &&
                height == other.height &&
                format == other.format
        }

        override fun hashCode(): Int {
            var result = pngBytes.contentHashCode()
            result = 31 * result + width
            result = 31 * result + height
            result = 31 * result + format.hashCode()
            return result
        }
    }

    data class ImageSide(val image: Image, val byteSize: Long) {
        init {
            require(byteSize >= 0) { "A size cannot be negative" }
        }
    }

    data class ImageComparison(val before: ImageSide, val after: ImageSide) : PreviewModel

    data class HtmlDocument(val html: String) : PreviewModel

    data class KeyValueTable(val rows: List<Pair<String, String>>) : PreviewModel

    data class TimeZoneTimeline(
        val instant: Instant,
        val zones: List<ZoneId>,
        val rows: List<Pair<String, String>>
    ) : PreviewModel

    data class Table(val headers: List<String>, val rows: List<List<String>>) : PreviewModel {
        init {
            require(headers.isNotEmpty()) { "A table needs at least one column" }
            require(rows.all { it.size == headers.size }) { "Every row must have one cell per column" }
        }
    }

    data class GroupedLists(val groups: Map<String, List<String>>) : PreviewModel

    data class DiffResult(val added: Int, val removed: Int, val changed: Int) : PreviewModel
}
