package com.sk.cryptoutils.persist.store

import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

data class DatabaseLocation(val directory: Path, val databaseFile: Path)

object StorageDirectory {

    private const val DIRECTORY_NAME = ".cryptographic_utils"
    private const val DATABASE_FILE_NAME = "cryptographic_utils.duckdb"
    private const val OWNER_ONLY_PERMISSIONS = "rwx------"
    private const val HIDDEN_ATTRIBUTE = "dos:hidden"
    private const val POSIX_VIEW = "posix"

    fun defaultLocation(): DatabaseLocation {
        val home = Path.of(System.getProperty("user.home"))
        return locationIn(home.resolve(DIRECTORY_NAME))
    }

    fun locationIn(directory: Path): DatabaseLocation =
        DatabaseLocation(directory, directory.resolve(DATABASE_FILE_NAME))

    fun prepare(directory: Path) {
        createOwnerOnly(directory)
        markHidden(directory)
    }

    private fun createOwnerOnly(directory: Path) {
        if (Files.exists(directory)) {
            return
        }
        Files.createDirectories(directory)
        if (supportsPosix()) {
            val permissions = PosixFilePermissions.fromString(OWNER_ONLY_PERMISSIONS)
            Files.setPosixFilePermissions(directory, permissions)
        }
    }

    private fun markHidden(directory: Path) {
        if (!isWindows()) {
            return
        }
        try {
            Files.setAttribute(directory, HIDDEN_ATTRIBUTE, true)
        } catch (ignored: IOException) {
        }
    }

    private fun supportsPosix(): Boolean =
        FileSystems.getDefault().supportedFileAttributeViews().contains(POSIX_VIEW)

    private fun isWindows(): Boolean =
        System.getProperty("os.name", "").lowercase().contains("windows")
}
