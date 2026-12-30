package com.hereliesaz.geministrator

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * Small text files only this user can read, for the tokens of the servers that listen on this computer: mode 0600 in a 0700 folder, or the
 * user's own profile folder on Windows.
 */
object OwnerOnlyText {
    /** The token kept in [file], made on first use. */
    fun loadOrCreateToken(file: File): String =
        runCatching { file.readText().trim() }.getOrNull()?.takeIf { it.length >= 32 } ?: createToken(file)

    /** A fresh token, kept in [file] in place of any other. */
    fun createToken(file: File): String = A2aHttpServing.newToken().also { write(file, it) }

    fun write(file: File, text: String) {
        val dir = file.absoluteFile.parentFile
        dir.mkdirs()
        runCatching { Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwx------")) }
        val tmp = File(dir, file.name + ".tmp")
        runCatching { Files.deleteIfExists(tmp.toPath()) }
        val posix = runCatching {
            Files.createFile(tmp.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        }.isSuccess
        if (!posix) {
            tmp.createNewFile()
            tmp.setReadable(false, false); tmp.setWritable(false, false)
            tmp.setReadable(true, true); tmp.setWritable(true, true)
        }
        tmp.writeText(text)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
