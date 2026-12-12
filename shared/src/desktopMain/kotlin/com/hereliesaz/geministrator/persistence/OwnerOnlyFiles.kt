package com.hereliesaz.geministrator.persistence

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * Keeps a desktop database (and the folder it lives in) readable by its owner alone. A SQLite file is created with the process's umask,
 * usually world-readable, and these hold the keeper's memory, plans and run history. Best effort: a file system without POSIX
 * permissions (Windows, some network drives) keeps its own access rules and nothing is changed or thrown.
 */
internal object OwnerOnlyFiles {
    private val file = PosixFilePermissions.fromString("rw-------")
    private val folder = PosixFilePermissions.fromString("rwx------")

    /** Restricts [database] and the SQLite side files beside it, and [folder] when it is the app's own (`.aive`) tree. */
    fun restrict(database: File?) {
        database ?: return
        for (suffix in SIDE_FILES) set(File(database.path + suffix), file)
        database.parentFile?.takeIf { it.isDirectory && isInAppTree(it) }?.let { set(it, folder) }
    }

    /** True for the app's own folders (any path with an `.aive` part), never a folder the caller chose elsewhere. */
    internal fun isInAppTree(directory: File): Boolean = generateSequence(directory) { it.parentFile }.any { it.name == ".aive" }

    private fun set(target: File, permissions: Set<java.nio.file.attribute.PosixFilePermission>) {
        if (!target.exists()) return
        runCatching { Files.setPosixFilePermissions(target.toPath(), permissions) }
    }

    private val SIDE_FILES = listOf("", "-wal", "-shm", "-journal")
}
