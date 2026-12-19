package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.KitFile
import com.hereliesaz.geministrator.providers.cli.KitFileKind
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The opt-in kit in the person's own checkout (docs/MCP.md, "Role kit into your own checkout"): new files only, out of commits, gone on detach. */
class HostKitAttachmentsTest {
    private val skill = KitFile(".claude/skills/aive-x/SKILL.md", "skill\n", KitFileKind.Whole)
    private val agents = KitFile("AGENTS.md", "<!-- aive:begin x -->\nrules\n<!-- aive:end x -->\n", KitFileKind.Block)

    private fun git(dir: File, vararg a: String): String =
        ProcessBuilder(listOf("git") + a).directory(dir).redirectErrorStream(true).start().let { p -> p.inputStream.bufferedReader().readText().also { p.waitFor() } }

    private fun checkout(): File = Files.createTempDirectory("hostkit").toFile().canonicalFile.also {
        git(it, "init", "-q")
        File(it, "AGENTS.md").writeText("# mine\n")
        git(it, "add", "-A"); git(it, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "base")
    }

    private fun attachments(): HostKitAttachments = HostKitAttachments(File(Files.createTempDirectory("hostkit-manifest").toFile(), "kits.json"))

    @Test
    fun onlyTheTopOfAGitCheckoutIsAccepted() {
        val a = attachments()
        val dir = checkout()
        File(dir, "sub").mkdirs()
        assertFailsWith<IllegalArgumentException> { a.checkout(File(dir, "sub").path) }
        assertFailsWith<IllegalArgumentException> { a.checkout(File(dir, "missing").path) }
        assertFailsWith<IllegalArgumentException> { a.checkout(Files.createTempDirectory("plain").toFile().path) }
        assertEquals(dir, a.checkout(dir.path))
        assertTrue(a.preview(File(dir, "sub").path, listOf(skill)).single().contains("top folder"))
        dir.deleteRecursively()
    }

    @Test
    fun theKitIsNewFilesOnlyOutOfCommitsAndGoneOnDetach() {
        val a = attachments()
        val dir = checkout()
        val said = a.preview(dir.path, listOf(skill, agents))
        assertEquals(listOf("Will create ${skill.relativePath}", "Will skip AGENTS.md: a file of that name is already there"), said)
        val done = a.attach("sess-1", dir.path, "x", listOf(skill, agents))
        assertEquals(listOf(skill.relativePath), done.written)
        assertEquals("# mine\n", File(dir, "AGENTS.md").readText(), "the project's own file is untouched")
        assertEquals("", git(dir, "status", "--porcelain").trim(), "the new files are not offered to a commit")
        assertTrue(File(dir, skill.relativePath).exists())
        assertNotNull(a.detach("sess-1"))
        assertFalse(File(dir, skill.relativePath).exists())
        assertFalse(File(dir, ".claude").exists(), "the folders it made are gone too")
        assertEquals("", git(dir, "status", "--porcelain").trim())
        assertFalse(File(dir, ".git/info/exclude").readText().contains("aive-host-kit"), "the exclusion block is gone")
        assertNull(a.detach("sess-1"), "detaching twice is harmless")
        dir.deleteRecursively()
    }

    @Test
    fun aFileThePersonEditedIsLeftAsItIsAndSaid() {
        val a = attachments()
        val dir = checkout()
        a.attach("sess-1", dir.path, "x", listOf(skill))
        File(dir, skill.relativePath).writeText("my own changes\n")
        val said = a.detach("sess-1")!!
        assertEquals("my own changes\n", File(dir, skill.relativePath).readText())
        assertTrue("SKILL.md" in said && "left as they are" in said)
        dir.deleteRecursively()
    }

    @Test
    fun whatAnEarlierRunLeftBehindIsTakenOutAtTheNextStart() {
        val manifestDir = Files.createTempDirectory("hostkit-manifest").toFile()
        val dir = checkout()
        HostKitAttachments(File(manifestDir, "kits.json")).attach("sess-1", dir.path, "x", listOf(skill))
        assertTrue(File(dir, skill.relativePath).exists())
        // A new process: nothing in memory, only the manifest.
        assertEquals(1, HostKitAttachments(File(manifestDir, "kits.json")).sweepLeftovers())
        assertFalse(File(dir, skill.relativePath).exists())
        assertEquals("", git(dir, "status", "--porcelain").trim())
        dir.deleteRecursively()
    }
}
