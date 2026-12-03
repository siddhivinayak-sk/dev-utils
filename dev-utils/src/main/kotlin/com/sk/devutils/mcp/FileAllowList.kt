package com.sk.devutils.mcp

import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

sealed interface FileAccess {
    data class Allowed(val path: Path) : FileAccess
    data class Refused(val reason: String) : FileAccess
}

class FileAllowList(
    readDirectories: List<String>,
    writeDirectories: List<String> = readDirectories
) {

    private val readRoots: List<Path> = realRoots(readDirectories)
    private val writeRoots: List<Path> = realRoots(writeDirectories)

    val isEmpty: Boolean
        get() = readRoots.isEmpty() && writeRoots.isEmpty()

    val canRead: Boolean
        get() = readRoots.isNotEmpty()

    val canWrite: Boolean
        get() = writeRoots.isNotEmpty()

    fun firstWriteRoot(): Path? = writeRoots.firstOrNull()

    fun resolveRead(raw: String): FileAccess {
        if (readRoots.isEmpty()) return FileAccess.Refused(EMPTY)
        val parsed = parse(raw) ?: return FileAccess.Refused(NOT_ABSOLUTE)
        val real = try {
            parsed.toRealPath()
        } catch (_: IOException) {
            return FileAccess.Refused(MISSING)
        }
        return if (readRoots.any { real.startsWith(it) }) FileAccess.Allowed(real) else FileAccess.Refused(OUTSIDE)
    }

    fun resolveWrite(raw: String): FileAccess {
        if (writeRoots.isEmpty()) return FileAccess.Refused(EMPTY)
        val parsed = parse(raw) ?: return FileAccess.Refused(NOT_ABSOLUTE)
        val name = parsed.fileName?.toString()
        if (name == null || name == ".." || name == ".") return FileAccess.Refused(NOT_A_FILE)
        val real = try {
            if (Files.exists(parsed)) {
                parsed.toRealPath()
            } else {
                val parent = parsed.parent ?: return FileAccess.Refused(NOT_A_FILE)
                parent.toRealPath().resolve(name)
            }
        } catch (_: IOException) {
            return FileAccess.Refused(MISSING_DIRECTORY)
        }
        if (Files.isDirectory(real)) return FileAccess.Refused(NOT_A_FILE)
        return if (writeRoots.any { real.startsWith(it) }) FileAccess.Allowed(real) else FileAccess.Refused(OUTSIDE)
    }

    private fun parse(raw: String): Path? {
        if (raw.isBlank() || raw.indexOf('\u0000') >= 0) return null
        val path = try {
            Path.of(raw)
        } catch (_: InvalidPathException) {
            return null
        }
        return if (path.isAbsolute) path else null
    }

    companion object {
        const val EMPTY = "no directory is in the file allow-list"
        const val NOT_ABSOLUTE = "must be an absolute path"
        const val MISSING = "does not name an existing file"
        const val MISSING_DIRECTORY = "parent directory does not exist"
        const val NOT_A_FILE = "must name a file"
        const val OUTSIDE = "is outside the file allow-list"

        private fun realRoots(directories: List<String>): List<Path> =
            directories.mapNotNull { directory ->
                try {
                    val path = Path.of(directory.trim())
                    if (directory.isBlank() || !path.isAbsolute || !Files.isDirectory(path)) null else path.toRealPath()
                } catch (_: InvalidPathException) {
                    null
                } catch (_: IOException) {
                    null
                }
            }
    }
}
