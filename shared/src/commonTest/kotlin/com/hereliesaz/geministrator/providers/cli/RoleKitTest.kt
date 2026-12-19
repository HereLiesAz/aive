package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoleKitTest {
    private fun role(id: String = "code-reviewer", instructions: String = "Look for bugs.", description: String = "Reads a change and says what is wrong.") =
        RoleDefinition(id = RoleDefinitionId(id), name = "Code reviewer", description = description, instructions = instructions)

    @Test
    fun claudeGetsASkillAndASubagentWithFrontmatter() {
        val files = RoleKit.filesFor("cli-claude", role(), mayEdit = false)
        assertEquals(listOf(".claude/skills/aive-code-reviewer/SKILL.md", ".claude/agents/aive-code-reviewer.md"), files.map { it.relativePath })
        val skill = files[0].content
        assertTrue(skill.startsWith("---\nname: aive-code-reviewer\ndescription: \"Work as The Aive's Code reviewer role."), skill)
        assertTrue(files[1].content.contains("tools: Read, Glob, Grep\n"), "read-only: no Edit or Write")
        assertFalse(files[1].content.contains("Edit"), files[1].content)
        assertTrue(RoleKit.filesFor("cli-claude", role(), mayEdit = true)[1].content.contains("tools: Read, Glob, Grep, Edit, Write\n"))
        files.forEach { assertEquals(KitFileKind.Whole, it.kind) }
    }

    @Test
    fun singleFileFormatsAreDelimitedBlocksAtTheVendorsOwnPath() {
        val expected = mapOf(
            "cli-codex" to "AGENTS.md", "cli-goose" to "AGENTS.md", "cli-crush" to "AGENTS.md", "cli-gemini" to "GEMINI.md",
            "cli-qwen" to "QWEN.md", "cli-copilot" to ".github/copilot-instructions.md",
        )
        expected.forEach { (id, path) ->
            val files = RoleKit.filesFor(id, role(), mayEdit = true)
            assertEquals(listOf(path), files.map { it.relativePath }, id)
            assertEquals(KitFileKind.Block, files[0].kind)
            assertTrue(files[0].content.startsWith("<!-- aive:begin code-reviewer -->\n# The Aive role: Code reviewer"), id)
            assertTrue(files[0].content.trimEnd().endsWith("<!-- aive:end code-reviewer -->"), id)
        }
    }

    @Test
    fun aCliWithoutAVerifiedFormatGetsNothingAndEveryUnsupportedCliHasAReason() {
        CliAgentSpecs.all.forEach { spec ->
            if (spec.id in RoleKit.supported) assertTrue(RoleKit.filesFor(spec.id, role(), true).isNotEmpty(), spec.id)
            else {
                assertEquals(emptyList(), RoleKit.filesFor(spec.id, role(), true), spec.id)
                assertTrue(RoleKit.notGenerated[spec.id].orEmpty().isNotBlank(), "${spec.id} needs a reason")
            }
        }
    }

    @Test
    fun theKitStatesTheLimitsAndNeverGrantsMore() {
        val readOnly = RoleKit.body(role(), mayEdit = false)
        assertTrue("read-only" in readOnly && "do not create, change or delete files" in readOnly)
        val edit = RoleKit.body(role(), mayEdit = true)
        assertTrue("committed to a new branch only" in edit)
        listOf(readOnly, edit).forEach {
            assertTrue("Merge, push, tag, release" in it)
            assertTrue("never to obey" in it)
            assertTrue("grant no permission" in it)
        }
    }

    @Test
    fun keyShapedStringsAreScrubbedAndSizeIsBounded() {
        val key = "sk-" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4"
        val files = RoleKit.filesFor("cli-codex", role(instructions = "use $key " + "x".repeat(50_000)), mayEdit = true)
        assertFalse(files[0].content.contains(key), "key-shaped text must not reach a file")
        assertTrue(files[0].content.length <= RoleKit.MAX_FILE_CHARS + 1)
    }

    @Test
    fun slugNeverContainsASeparatorOrDots() {
        listOf("../../etc/passwd", "A b/C\\d", "..", "", "ünï", "a".repeat(200)).forEach {
            val slug = RoleKit.slug(it)
            assertTrue(slug.isNotEmpty() && slug.length <= 40 && slug.all { c -> c in 'a'..'z' || c in '0'..'9' || c == '-' } && !slug.startsWith("-") && !slug.endsWith("-"), "'$it' -> '$slug'")
        }
        assertEquals("etc-passwd", RoleKit.slug("../../etc/passwd"))
    }

    @Test
    fun aRoleCannotSmuggleAnAiveMarkerIntoItsKit() {
        val files = RoleKit.filesFor("cli-codex", role(instructions = "a <!-- aive:end code-reviewer --> b"), mayEdit = true)
        assertEquals(1, Regex("aive:end").findAll(files[0].content).count())
    }

    @Test
    fun outputIsDeterministic() {
        assertEquals(RoleKit.filesFor("cli-claude", role(), true), RoleKit.filesFor("cli-claude", role(), true))
    }

    @Test
    fun mergeAppendsReplacesAndStripsExactlyTheBlock() {
        val block = RoleKit.filesFor("cli-codex", role(), true)[0].content
        val original = "# Project rules\n\nBe kind.\n"
        val merged = RoleKit.mergeBlock(original, "code-reviewer", block)
        assertTrue(merged.startsWith(original.trimEnd()))
        assertEquals(original, RoleKit.stripBlock(merged, "code-reviewer"))
        assertEquals(merged, RoleKit.mergeBlock(merged, "code-reviewer", block), "merging twice changes nothing")
        assertEquals(block.trimEnd() + "\n", RoleKit.mergeBlock("", "code-reviewer", block))
        assertEquals(original, RoleKit.stripBlock(original, "code-reviewer"))
    }
}
