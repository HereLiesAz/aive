package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.KitFile
import com.hereliesaz.geministrator.providers.cli.KitFileKind
import com.hereliesaz.geministrator.providers.cli.RoleKit
import java.io.File

/**
 * Writes a role kit into one run's own worktree before the CLI starts and takes it out again before anything is committed, so the kit is
 * never part of the branch and nothing outside the worktree is touched. An existing file is never overwritten: a block-style file gets a
 * delimited block appended (and the original text is put back on removal); a file of the kit's own that already exists is skipped.
 */
internal class RoleKitWorktree private constructor(
    private val root: File,
    private val created: List<File>,
    private val merged: List<Pair<File, String>>,
    private val createdDirectories: List<File>,
    /** What was skipped, and why, in plain words. */
    val skipped: List<String>,
    /** The relative paths written (created or merged into). */
    val written: List<String>,
) {
    /** Puts the worktree back as it was before [install]. Safe to call twice. */
    fun remove() {
        merged.forEach { (file, original) -> runCatching { file.writeText(original) } }
        created.forEach { runCatching { it.delete() } }
        createdDirectories.sortedByDescending { it.path.length }.forEach { dir -> runCatching { if (dir.list()?.isEmpty() == true) dir.delete() } }
    }

    companion object {
        fun install(worktree: File, slug: String, files: List<KitFile>): RoleKitWorktree {
            val base = worktree.canonicalFile
            val created = mutableListOf<File>()
            val merged = mutableListOf<Pair<File, String>>()
            val dirs = mutableListOf<File>()
            val skipped = mutableListOf<String>()
            val written = mutableListOf<String>()
            for (file in files) {
                val target = File(base, file.relativePath)
                val inside = runCatching { target.canonicalFile.toPath().startsWith(base.toPath()) }.getOrDefault(false)
                if (file.relativePath.contains("..") || !inside) { skipped += "${file.relativePath}: outside the working copy"; continue }
                if (java.nio.file.Files.isSymbolicLink(target.toPath())) { skipped += "${file.relativePath}: is a symbolic link"; continue }
                var ancestor = target.parentFile
                if (ancestor != null && ancestor.canonicalFile.toPath().let { !it.startsWith(base.toPath()) }) { skipped += "${file.relativePath}: outside the working copy"; continue }
                if (target.exists()) {
                    if (file.kind == KitFileKind.Block && target.isFile) {
                        val original = target.readText()
                        target.writeText(RoleKit.mergeBlock(original, slug, file.content))
                        merged += target to original
                        written += file.relativePath
                    } else {
                        skipped += "${file.relativePath}: a file of that name is already there"
                    }
                    continue
                }
                val newDirs = mutableListOf<File>()
                while (ancestor != null && !ancestor.exists() && ancestor.toPath().startsWith(base.toPath())) { newDirs += ancestor; ancestor = ancestor.parentFile }
                target.parentFile?.mkdirs()
                dirs += newDirs
                target.writeText(file.content)
                created += target
                written += file.relativePath
            }
            return RoleKitWorktree(base, created, merged, dirs, skipped, written)
        }
    }
}
