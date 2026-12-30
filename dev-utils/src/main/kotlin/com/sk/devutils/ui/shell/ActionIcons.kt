package com.sk.devutils.ui.shell

import com.formdev.flatlaf.extras.FlatSVGIcon
import java.awt.Color
import java.util.concurrent.ConcurrentHashMap

object ActionIcons {
    const val RUN = "run"
    const val AUTO_RUN = "auto-run"
    const val CANCEL = "cancel"
    const val OPEN = "open"
    const val SAVE = "save"
    const val COPY = "copy"
    const val CLEAR = "clear"
    const val SWAP = "swap"
    const val PASTE = "paste"
    const val EXAMPLE = "example"
    const val PRESET_SAVE = "preset-save"
    const val PRESET_REVERT = "preset-revert"
    const val HELP = "help"
    const val INFO_NAME = "info"
    const val KEY = "key"
    const val GENERATE = "generate"
    const val SIDEBAR = "sidebar"
    const val CLOSE_ALL = "close-all"
    const val NEW_COLLECTION = "new-collection"
    const val NEW_FOLDER = "new-folder"
    const val NEW_REQUEST = "new-request"
    const val RENAME = "rename"
    const val SAVE_COLLECTION = "save-collection"
    const val UPDATE = "update"
    const val EXPORT = "export"
    const val IMPORT = "import"
    const val FIND = "find"
    const val REPLACE = "replace"
    const val GO_TO_LINE = "go-to-line"
    const val WORD_WRAP = "word-wrap"
    const val FORMAT = "format"
    const val ADD = "add"
    const val REMOVE = "remove"
    const val DELETE = "delete"
    const val MOVE = "move"
    const val REFRESH = "refresh"
    const val RESET = "reset"
    const val UNDO = "undo"
    const val PREVIOUS = "previous"
    const val NEXT = "next"
    const val PAUSE = "pause"
    const val LAP = "lap"
    const val FAVORITE = "favorite"
    const val CONNECT = "connect"
    const val DISCONNECT = "disconnect"
    const val SIDE_BY_SIDE = "side-by-side"
    const val INLINE = "inline"
    const val HEX = "hex"
    const val LINK = "link"
    const val CONSOLE = "console"
    const val FIT = "fit"
    const val ACTUAL_SIZE = "actual-size"
    const val BACK = "back"
    const val FORWARD = "forward"
    const val OUTPUT_TO_INPUT = "output-to-input"
    const val COPY_PUBLIC = "copy-public"
    const val COPY_PRIVATE = "copy-private"
    const val COPY_BASE64 = "copy-base64"
    const val COPY_DATA_URI = "copy-data-uri"
    const val COPY_IMAGE = "copy-image"
    const val ZOOM_IN = "zoom-in"
    const val ZOOM_OUT = "zoom-out"
    const val COLLECTION = "collection"
    const val FOLDER = "folder"
    const val REQUEST = "request"

    const val INFO = "icons/actions/info.svg"
    const val INLINE_SIZE = 14
    const val TOOLBAR_SIZE = 16

    private const val DIRECTORY = "icons/actions/"
    private const val EXTENSION = ".svg"
    private const val LIGHT_GREY = 0x6E6E6E
    private const val DARK_FOREGROUND = 0xBBBBBB

    val NAMES: List<String> = listOf(
        RUN, AUTO_RUN, CANCEL, OPEN, SAVE, COPY, CLEAR, SWAP, PASTE, EXAMPLE, PRESET_SAVE, PRESET_REVERT, HELP, INFO_NAME, KEY, GENERATE,
        SIDEBAR, CLOSE_ALL, NEW_COLLECTION, NEW_FOLDER, NEW_REQUEST, RENAME,
        SAVE_COLLECTION, UPDATE, EXPORT, IMPORT, FIND, REPLACE, GO_TO_LINE, WORD_WRAP, FORMAT,
        ADD, REMOVE, DELETE, MOVE, REFRESH, RESET, UNDO, PREVIOUS, NEXT, PAUSE, LAP, FAVORITE,
        CONNECT, DISCONNECT, SIDE_BY_SIDE, INLINE, HEX, LINK, CONSOLE, FIT, ACTUAL_SIZE, BACK, FORWARD,
        OUTPUT_TO_INPUT, COPY_PUBLIC, COPY_PRIVATE, COPY_BASE64,         COPY_DATA_URI, COPY_IMAGE, ZOOM_IN, ZOOM_OUT,
                COLLECTION, FOLDER, REQUEST
    )

    private val cache = ConcurrentHashMap<Pair<String, Int>, FlatSVGIcon>()

    fun resource(name: String): String = DIRECTORY + name + EXTENSION

    fun icon(name: String, size: Int = TOOLBAR_SIZE): FlatSVGIcon =
        cache.computeIfAbsent(name to size) { create(it.first, it.second) }

    fun info(): FlatSVGIcon = icon(INFO_NAME, INLINE_SIZE)

    fun run(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(RUN, size)

    fun autoRun(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(AUTO_RUN, size)

    fun cancel(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(CANCEL, size)

    fun open(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(OPEN, size)

    fun save(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(SAVE, size)

    fun copy(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(COPY, size)

    fun clear(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(CLEAR, size)

    fun swap(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(SWAP, size)

    fun paste(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(PASTE, size)

    fun example(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(EXAMPLE, size)

    fun presetSave(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(PRESET_SAVE, size)

    fun presetRevert(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(PRESET_REVERT, size)

    fun help(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(HELP, size)

    fun key(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(KEY, size)

    fun generate(size: Int = TOOLBAR_SIZE): FlatSVGIcon = icon(GENERATE, size)

    private fun create(name: String, size: Int): FlatSVGIcon {
        val icon = FlatSVGIcon(resource(name), size, size, ActionIcons::class.java.classLoader)
        icon.colorFilter = FlatSVGIcon.ColorFilter().add(Color(LIGHT_GREY), Color(LIGHT_GREY), Color(DARK_FOREGROUND))
        return icon
    }
}
