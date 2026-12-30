package com.hereliesaz.geministrator

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream

/** Extracts a .tar.gz into [destination], refusing any entry, or link, that would land outside it. Programs stay programs. */
internal fun extractTarGzSafely(archive: File, destination: File) {
    val root = destination.canonicalFile
    TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(FileInputStream(archive)))).use { tar ->
        while (true) {
            val entry = tar.nextEntry ?: break
            val output = File(root, entry.name).canonicalFile
            requireInside(root, output, entry.name)
            when {
                entry.isDirectory -> output.mkdirs()
                entry.isSymbolicLink -> {
                    output.parentFile?.mkdirs()
                    requireInside(root, File(output.parentFile, entry.linkName).canonicalFile, "${entry.name} -> ${entry.linkName}")
                    check(!File(entry.linkName).isAbsolute) { "Unsafe archive entry: ${entry.name} -> ${entry.linkName}" }
                    Files.createSymbolicLink(output.toPath(), Path.of(entry.linkName))
                }
                entry.isLink -> error("Unsupported archive entry: ${entry.name}")
                entry.isFile -> {
                    output.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(output)).use { tar.copyTo(it) }
                    if (entry.mode and OWNER_EXECUTE != 0) output.setExecutable(true)
                }
            }
        }
    }
}

/** Extracts a .zip into [destination], refusing any entry that would land outside it. */
internal fun extractZipSafely(archive: File, destination: File) {
    val root = destination.canonicalFile
    ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            val output = File(root, entry.name).canonicalFile
            requireInside(root, output, entry.name)
            if (entry.isDirectory) {
                output.mkdirs()
            } else {
                output.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(output)).use { zip.copyTo(it) }
            }
        }
    }
}

private const val OWNER_EXECUTE = 0b001_000_000

private fun requireInside(root: File, output: File, name: String) =
    check(output.path == root.path || output.path.startsWith(root.path + File.separator)) { "Unsafe archive entry: $name" }
