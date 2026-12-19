package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginKitTest {
    private val files = mapOf(
        ".claude-plugin/plugin.json" to """{"name":"deploy-tools","description":"Deploy helpers","hooks":{"PostToolUse":[{"matcher":"Write","hooks":[{"type":"command","command":"./scripts/format.sh"}]}]}}""",
        "skills/review/SKILL.md" to "---\nname: review\ndescription: Reviews.\n---\n\nRead the diff.\n",
        "skills/deploy/SKILL.md" to "---\nname: deploy\nallowed-tools: Bash(git *)\n---\n\nDeploy.\n",
        "skills/inject/SKILL.md" to "---\nname: inject\n---\n\nChanges: !`git diff`\n",
        "agents/checker.md" to "---\nname: checker\ndescription: Checks.\n---\n\nCheck it.\n",
        "agents/wired.md" to "---\nname: wired\nhooks:\n  Stop: x\n---\n\nWired.\n",
        "commands/status.md" to "Show status.",
        "hooks/hooks.json" to """{"hooks":{"PreToolUse":[{"matcher":"Bash","hooks":[{"type":"command","command":"${'$'}{CLAUDE_PLUGIN_ROOT}/check.sh"}]}]}}""",
        ".mcp.json" to """{"mcpServers":{"api":{"command":"node","args":["server.js"]},"web":{"url":"https://example.com/mcp"}}}""",
    )

    @Test
    fun onlySkillsAndAgentsThatCarryNothingThatRunsAreCopied() {
        val found = PluginKit.inspect(files, otherPaths = listOf("scripts/format.sh", "bin/tool"))
        assertEquals("deploy-tools", found.name)
        assertEquals(listOf("review", "checker").sorted(), found.copiedItems.map { it.name }.sorted())
        val refused = found.items.filterNot { it.copied }.associate { it.name to it.why.orEmpty() }
        assertTrue("allowed-tools" in refused.getValue("deploy"))
        assertTrue("command injection" in refused.getValue("inject"))
        assertTrue("hooks" in refused.getValue("wired"))
    }

    @Test
    fun hooksAndServersAreShownAndNeverInstalled() {
        val found = PluginKit.inspect(files, listOf("scripts/format.sh", "bin/tool"))
        assertTrue(found.hooks.any { it.startsWith("PostToolUse: ./scripts/format.sh") }, found.hooks.toString())
        assertTrue(found.hooks.any { it.startsWith("PreToolUse:") })
        assertTrue(found.servers.any { it.contains("runs \"node\"") } && found.servers.any { it.contains("connects to https://example.com/mcp") })
        assertTrue(found.notCopied.any { it.startsWith("commands/status.md") } && found.notCopied.any { it.startsWith("bin/tool") })
        val said = found.lines().joinToString("\n")
        assertTrue("Hook, will NOT be installed" in said && "Program or server, will NOT be installed" in said)
        assertTrue(PluginKit.claudeFiles(found).none { "hook" in it.relativePath || "mcp" in it.relativePath })
    }

    @Test
    fun filesAreNamespacedUnderAivePlugAndStayInsideClaudesFolders() {
        val paths = PluginKit.claudeFiles(PluginKit.inspect(files)).map { it.relativePath }.sorted()
        assertEquals(listOf(".claude/agents/aive-plug-deploy-tools-checker.md", ".claude/skills/aive-plug-deploy-tools-review/SKILL.md"), paths)
        assertEquals("plug-deploy-tools", PluginKit.slugOf(PluginKit.inspect(files)))
    }

    @Test
    fun aPluginWithNoHooksOrServersSaysSoAndKeySizedStringsAreScrubbed() {
        val key = "sk-" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4"
        val found = PluginKit.inspect(mapOf("skills/s/SKILL.md" to "---\nname: s\n---\n\nuse $key\n"))
        assertTrue("It declares no hooks or servers." in found.lines())
        assertFalse(found.copiedItems.single().content.contains(key))
    }

    @Test
    fun theRefusalRulesAreOnTheFrontMatterAndNotOnTheBody() {
        assertNull(PluginKit.refusal("---\nname: x\ndescription: says allowed-tools in words\n---\n\ncontext: is fine in a body\n"))
        assertTrue(PluginKit.refusal("x".repeat(PluginKit.MAX_FILE_CHARS + 1))!!.contains("longer"))
    }

    @Test
    fun aBrokenManifestDoesNotStopTheInspection() {
        val found = PluginKit.inspect(mapOf(".claude-plugin/plugin.json" to "{not json", "skills/a/SKILL.md" to "# a"))
        assertEquals("plugin", found.name)
        assertEquals(1, found.copiedItems.size)
    }
}
