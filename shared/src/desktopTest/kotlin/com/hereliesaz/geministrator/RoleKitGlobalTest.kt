package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.providers.cli.OneRunKit
import com.hereliesaz.geministrator.providers.cli.RoleKit
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoleKitGlobalTest {
    private val role = RoleDefinition(RoleDefinitionId("code-reviewer"), "Code reviewer", "Reads a change.", "Look for bugs.")
    private val slug = RoleKit.slugOf(role)
    private fun home() = Files.createTempDirectory("kithome").toFile()
    private fun engine(home: File) = RoleKitGlobal(home = home, vendorFolders = emptyMap(), manifestFile = File(home, ".aive/manifest.json"))

    @Test
    fun onlyCliWithAVerifiedUserLevelPlaceGetTargetsAndNothingIsWrittenByAskingWhatWouldHappen() {
        val h = home(); val e = engine(h)
        val t = e.targets(role, listOf("cli-claude", "cli-codex", "cli-gemini", "cli-qwen", "cli-goose", "cli-copilot", "cli-crush", "cli-cursor"))
        assertEquals(
            listOf(
                ".claude/skills/aive-code-reviewer/SKILL.md", ".claude/agents/aive-code-reviewer.md", ".codex/AGENTS.md",
                ".gemini/GEMINI.md", ".config/goose/.goosehints", ".qwen/QWEN.md", ".copilot/copilot-instructions.md", ".config/crush/CRUSH.md",
            ).sorted(),
            t.map { it.file.relativeTo(h.canonicalFile).invariantSeparatorsPath }.sorted(),
        )
        assertTrue(e.describe(t).all { it.contains(h.canonicalPath) || it.contains(h.path) })
        assertEquals(emptyList(), h.walkTopDown().filter { it.isFile }.toList(), "describing writes nothing")
        h.deleteRecursively()
    }

    @Test
    fun installRecordsAManifestAndRemoveDeletesExactlyIt() {
        val h = home(); val e = engine(h)
        File(h, ".gemini").mkdirs()
        File(h, ".gemini/GEMINI.md").writeText("# my own notes\n")
        File(h, ".claude/skills/mine").mkdirs()
        File(h, ".claude/skills/mine/SKILL.md").writeText("mine")
        e.install(slug, e.targets(role, listOf("cli-claude", "cli-gemini", "cli-qwen")))
        assertTrue(File(h, ".claude/skills/aive-code-reviewer/SKILL.md").isFile)
        assertTrue(File(h, ".gemini/GEMINI.md").readText().startsWith("# my own notes\n"))
        assertEquals(setOf(slug), e.installedRoles())
        assertTrue(e.check(slug).all { it.endsWith(": ok") }, e.check(slug).toString())
        e.remove(slug)
        assertEquals("# my own notes\n", File(h, ".gemini/GEMINI.md").readText(), "the keeper's own text is exactly as it was")
        assertEquals("mine", File(h, ".claude/skills/mine/SKILL.md").readText())
        assertFalse(File(h, ".claude/skills/aive-code-reviewer").exists())
        assertFalse(File(h, ".qwen/QWEN.md").exists(), "a file the app made, once empty, goes")
        assertEquals(emptySet(), e.installedRoles())
        h.deleteRecursively()
    }

    @Test
    fun aFileOfTheSameNameThatTheAppDidNotWriteIsNeverOverwritten() {
        val h = home(); val e = engine(h)
        File(h, ".claude/agents").mkdirs()
        File(h, ".claude/agents/aive-code-reviewer.md").writeText("theirs")
        val said = e.install(slug, e.targets(role, listOf("cli-claude")))
        assertEquals("theirs", File(h, ".claude/agents/aive-code-reviewer.md").readText())
        assertTrue(said.any { it.contains("left alone") })
        e.remove(slug)
        assertEquals("theirs", File(h, ".claude/agents/aive-code-reviewer.md").readText(), "not in the manifest, so Remove does not touch it")
        h.deleteRecursively()
    }

    @Test
    fun checkReportsEditedAndMissingFiles() {
        val h = home(); val e = engine(h)
        e.install(slug, e.targets(role, listOf("cli-claude", "cli-gemini")))
        File(h, ".claude/agents/aive-code-reviewer.md").appendText("edited")
        File(h, ".gemini/GEMINI.md").delete()
        val report = e.check(slug)
        assertTrue(report.any { it.contains("aive-code-reviewer.md") && it.endsWith("changed") }, report.toString())
        assertTrue(report.any { it.contains("GEMINI.md") && it.endsWith("missing") }, report.toString())
        h.deleteRecursively()
    }

    @Test
    fun aFolderTheirEnvironmentMovedIsWhereTheKitGoes() {
        val h = home(); val moved = File(h, "elsewhere")
        val folders = RoleKitGlobal.movedFolders(mapOf("COPILOT_HOME" to File(moved, "cop").path, "XDG_CONFIG_HOME" to File(moved, "xdg").path, "CODEX_HOME" to " "))
        val e = RoleKitGlobal(home = h, vendorFolders = folders, manifestFile = File(h, "m.json"))
        assertEquals(
            listOf("elsewhere/cop/copilot-instructions.md", ".codex/AGENTS.md", "elsewhere/xdg/crush/CRUSH.md").sorted(),
            e.targets(role, listOf("cli-copilot", "cli-codex", "cli-crush")).map { it.file.relativeTo(h.canonicalFile).invariantSeparatorsPath }.sorted(),
        )
        h.deleteRecursively()
    }

    @Test
    fun aKitForOneRunStaysWhileAnyStepHoldsItAndLeavesAnInstalledOneAlone() {
        val h = home(); val e = engine(h); val once = OneRunHomeKits(e)
        val kit = OneRunKit("Code reviewer", slug) { cli, mayEdit, _ -> RoleKit.globalFilesFor(cli, role, mayEdit) }
        val files = kit.files("cli-gemini", false, OneRunKit.Place.Home)
        assertTrue(once.hold(kit, "cli-gemini", files) != null && once.hold(kit, "cli-gemini", files) != null)
        once.release(kit)
        assertTrue(File(h, ".gemini/GEMINI.md").isFile, "another step still uses it")
        once.release(kit)
        assertFalse(File(h, ".gemini/GEMINI.md").exists())
        e.install(slug, e.targets(role, listOf("cli-gemini")))
        assertEquals(null, once.hold(kit, "cli-gemini", files), "it is installed already")
        assertTrue(File(h, ".gemini/GEMINI.md").isFile)
        h.deleteRecursively()
    }

    @Test
    fun installingTwiceChangesNothing() {
        val h = home(); val e = engine(h)
        val t = e.targets(role, listOf("cli-gemini"))
        e.install(slug, t); val once = File(h, ".gemini/GEMINI.md").readText()
        e.install(slug, t)
        assertEquals(once, File(h, ".gemini/GEMINI.md").readText())
        e.remove(slug)
        assertFalse(File(h, ".gemini/GEMINI.md").exists())
        h.deleteRecursively()
    }
}
