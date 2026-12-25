package com.hereliesaz.geministrator.persistence

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OwnerOnlyFilesTest {
    // Windows has no POSIX permissions: there restrict() must change nothing and not throw, which is what is checked.
    private val hasPosix = "posix" in java.nio.file.FileSystems.getDefault().supportedFileAttributeViews()

    private fun posix(file: File) = PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath()))

    private fun setPosix(file: File, permissions: String) {
        if (hasPosix) Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString(permissions))
    }

    private fun assertPosix(expected: String, file: File) {
        if (hasPosix) assertEquals(expected, posix(file)) else assertTrue(file.canRead() && file.canWrite(), file.path)
    }

    @Test
    fun aDatabaseInTheAppTreeAndItsFolderAreOwnerOnly() {
        val root = Files.createTempDirectory("aive-perms").toFile()
        try {
            val folder = File(root, ".aive/memory").also { it.mkdirs() }
            val db = File(folder, "memory.db").also { it.writeText("x") }
            setPosix(db, "rw-r--r--")
            setPosix(folder, "rwxr-xr-x")

            OwnerOnlyFiles.restrict(db)

            assertPosix("rw-------", db)
            assertPosix("rwx------", folder)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aFolderOutsideTheAppTreeIsLeftAlone() {
        val root = Files.createTempDirectory("aive-perms").toFile()
        try {
            val folder = File(root, "elsewhere").also { it.mkdirs() }
            val db = File(folder, "x.db").also { it.writeText("x") }
            setPosix(folder, "rwxr-xr-x")

            OwnerOnlyFiles.restrict(db)

            assertPosix("rw-------", db)
            assertPosix("rwxr-xr-x", folder)
            assertFalse(OwnerOnlyFiles.isInAppTree(folder))
            assertTrue(OwnerOnlyFiles.isInAppTree(File(root, ".aive/a")))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aMissingDatabaseIsSkipped() {
        OwnerOnlyFiles.restrict(File("/nonexistent-aive/none.db"))
        OwnerOnlyFiles.restrict(null)
    }
}
