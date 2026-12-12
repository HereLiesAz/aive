package com.hereliesaz.geministrator.persistence

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OwnerOnlyFilesTest {
    private fun posix(file: File) = PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath()))

    @Test
    fun aDatabaseInTheAppTreeAndItsFolderAreOwnerOnly() {
        val root = Files.createTempDirectory("aive-perms").toFile()
        try {
            val folder = File(root, ".aive/memory").also { it.mkdirs() }
            val db = File(folder, "memory.db").also { it.writeText("x") }
            Files.setPosixFilePermissions(db.toPath(), PosixFilePermissions.fromString("rw-r--r--"))
            Files.setPosixFilePermissions(folder.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"))

            OwnerOnlyFiles.restrict(db)

            assertEquals("rw-------", posix(db))
            assertEquals("rwx------", posix(folder))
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
            Files.setPosixFilePermissions(folder.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"))

            OwnerOnlyFiles.restrict(db)

            assertEquals("rw-------", posix(db))
            assertEquals("rwxr-xr-x", posix(folder))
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
