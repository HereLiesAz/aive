package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.KitFile
import com.hereliesaz.geministrator.providers.cli.KitFileKind
import com.hereliesaz.geministrator.providers.cli.PluginFile
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoleKitWorktreeTest {
    private fun tree(): File = Files.createTempDirectory("rolekit").toFile()
    private val whole = KitFile(".claude/skills/aive-x/SKILL.md", "skill\n", KitFileKind.Whole)
    private val block = KitFile("AGENTS.md", "<!-- aive:begin x -->\nrules\n<!-- aive:end x -->\n", KitFileKind.Block)

    @Test
    fun writesTheKitAndRemoveLeavesNothingBehind() {
        val dir = tree()
        val kit = RoleKitWorktree.install(dir, "x", listOf(whole, block))
        assertEquals("skill\n", File(dir, whole.relativePath).readText())
        assertTrue(File(dir, "AGENTS.md").exists())
        kit.remove()
        assertEquals(emptyList(), dir.walkTopDown().filter { it != dir }.toList(), "files and the folders it made are gone")
        dir.deleteRecursively()
    }

    @Test
    fun anExistingFileIsNeverOverwrittenAndABlockIsAppendedAndThenRestoredExactly() {
        val dir = tree()
        File(dir, "AGENTS.md").writeText("# mine\n")
        File(dir, ".claude/skills/aive-x").mkdirs()
        File(dir, whole.relativePath).writeText("theirs")
        val kit = RoleKitWorktree.install(dir, "x", listOf(whole, block))
        assertEquals("theirs", File(dir, whole.relativePath).readText(), "skipped, not overwritten")
        assertTrue(kit.skipped.single().contains("already there"))
        assertTrue(File(dir, "AGENTS.md").readText().startsWith("# mine\n"))
        assertTrue(File(dir, "AGENTS.md").readText().contains("aive:begin x"))
        kit.remove()
        assertEquals("# mine\n", File(dir, "AGENTS.md").readText())
        assertEquals("theirs", File(dir, whole.relativePath).readText())
        dir.deleteRecursively()
    }

    @Test
    fun whatAScriptLeavesInTheKitsOwnFolderGoesWithItAndALinksTargetStays() {
        val dir = tree(); val outside = tree()
        File(outside, "mine.txt").writeText("mine")
        val kit = RoleKitWorktree.install(dir, "x", listOf(KitFile(".claude/skills/aive-x/scripts/go.py", "", KitFileKind.Whole, PluginFile(byteArrayOf(-1), executable = true))))
        val scripts = File(dir, ".claude/skills/aive-x/scripts")
        assertTrue(File(scripts, "go.py").readBytes().contentEquals(byteArrayOf(-1)))
        File(scripts, "__pycache__").mkdirs()
        File(scripts, "__pycache__/go.pyc").writeText("x")
        Files.createSymbolicLink(File(scripts, "out").toPath(), outside.toPath())
        kit.remove()
        assertEquals(emptyList(), dir.walkTopDown().filter { it != dir }.toList())
        assertEquals("mine", File(outside, "mine.txt").readText())
        dir.deleteRecursively(); outside.deleteRecursively()
    }

    @Test
    fun aPathThatLeavesTheWorkingCopyIsRefused() {
        val dir = tree()
        val kit = RoleKitWorktree.install(dir, "x", listOf(KitFile("../escape.md", "x", KitFileKind.Whole)))
        assertTrue(kit.written.isEmpty() && kit.skipped.single().contains("outside"))
        assertFalse(File(dir.parentFile, "escape.md").exists())
        dir.deleteRecursively()
    }

    @Test
    fun afterRemoveGitSeesNothingToCommit() {
        val dir = tree()
        fun git(vararg a: String) = ProcessBuilder(listOf("git") + a).directory(dir).redirectErrorStream(true).start().let { p -> p.inputStream.bufferedReader().readText().also { p.waitFor() } }
        git("init", "-q")
        File(dir, "AGENTS.md").writeText("# mine\n")
        git("add", "-A"); git("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "base")
        val kit = RoleKitWorktree.install(dir, "x", listOf(whole, block))
        assertTrue(git("status", "--porcelain").isNotBlank(), "the kit is there while the CLI runs")
        kit.remove()
        assertEquals("", git("status", "--porcelain").trim(), "nothing for `git add -A` to pick up")
        dir.deleteRecursively()
    }

    @Test
    fun createOnlyNeverAddsABlockToAFileThatIsThere_andPreviewSaysSoWithoutWriting() {
        val dir = tree()
        File(dir, "AGENTS.md").writeText("# mine\n")
        val said = RoleKitWorktree.preview(dir, listOf(whole, block), createOnly = true)
        assertEquals(listOf("Will create ${whole.relativePath}", "Will skip AGENTS.md: a file of that name is already there"), said)
        assertFalse(File(dir, whole.relativePath).exists(), "a preview writes nothing")
        val kit = RoleKitWorktree.install(dir, "x", listOf(whole, block), createOnly = true)
        assertEquals("# mine\n", File(dir, "AGENTS.md").readText(), "the tracked file is untouched")
        assertEquals(listOf(whole.relativePath), kit.written)
        assertTrue(kit.createdPaths.single().endsWith("SKILL.md"))
        kit.remove()
        assertEquals("# mine\n", File(dir, "AGENTS.md").readText())
        assertFalse(File(dir, whole.relativePath).exists())
        dir.deleteRecursively()
    }
}
