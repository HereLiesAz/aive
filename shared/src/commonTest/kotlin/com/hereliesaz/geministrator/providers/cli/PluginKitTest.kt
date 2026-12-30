package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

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
    fun onlySkillsAgentsAndCommandsThatCarryNothingThatRunsAreCopied() {
        val found = PluginKit.inspect(files, otherPaths = listOf("scripts/format.sh", "bin/tool"))
        assertEquals("deploy-tools", found.name)
        assertEquals(listOf("review", "checker", "status").sorted(), found.copiedItems.map { it.name }.sorted())
        val refused = found.items.filterNot { it.copied }.associate { it.name to it.why.orEmpty() }
        assertTrue("allowed-tools" in refused.getValue("deploy"))
        assertTrue("command injection" in refused.getValue("inject"))
        assertTrue("hooks" in refused.getValue("wired"))
    }

    @Test
    fun hooksAndServersAreShownWholeAndInstalledOnlyWhenApproved() {
        val found = PluginKit.inspect(files, listOf("scripts/format.sh", "bin/tool"))
        val hooks = found.runners.filter { it.kind == PluginRunnerKind.Hook }
        val servers = found.runners.filter { it.kind == PluginRunnerKind.Server }
        assertTrue(hooks.any { it.approvable && it.line == "PostToolUse: ./scripts/format.sh (when: Write)" }, hooks.toString())
        assertTrue(hooks.any { it.line.startsWith("PreToolUse:") && "own files" in it.why.orEmpty() }, "it needs a file that is not copied")
        assertTrue(servers.any { it.line == "api (runs \"node\" with server.js)" } && servers.any { it.line == "web (connects to https://example.com/mcp)" }, servers.toString())
        assertTrue(found.notCopied.any { it.startsWith("bin/tool") })
        val said = found.lines().joinToString("\n")
        assertTrue("will NOT be installed, because it needs the plugin's own files" in said && "installed only if you approve it: web" in said, said)
        assertTrue(PluginKit.filesFor(found, "cli-claude").none { "hook" in it.relativePath || "mcp" in it.relativePath })
        assertEquals(emptyList(), PluginKit.runnerFiles(found, emptySet()))
        assertEquals(emptyList(), PluginKit.runnerFiles(found, hooks.filterNot { it.approvable }.map { it.id }.toSet()), "approving cannot override a refusal")
    }

    @Test
    fun theApprovedOnesAndNoOthersAreWrittenAsAPluginOfTheAppsOwn() {
        val found = PluginKit.inspect(files)
        val chosen = found.runners.filter { it.approvable && (it.kind == PluginRunnerKind.Hook || it.name == "web") }.map { it.id }.toSet()
        val written = PluginKit.runnerFiles(found, chosen).associate { it.relativePath.removePrefix(".claude/skills/aive-plug-deploy-tools/") to it.content }
        assertEquals(setOf(".claude-plugin/plugin.json", "hooks/hooks.json", ".mcp.json"), written.keys)
        assertEquals(
            Json.parseToJsonElement("""{"hooks":{"PostToolUse":[{"matcher":"Write","hooks":[{"type":"command","command":"./scripts/format.sh"}]}]}}"""),
            Json.parseToJsonElement(written.getValue("hooks/hooks.json")),
        )
        assertEquals(Json.parseToJsonElement("""{"mcpServers":{"web":{"url":"https://example.com/mcp"}}}"""), Json.parseToJsonElement(written.getValue(".mcp.json")))
    }

    @Test
    fun aRunnerWithAKeyAHiddenCharacterOrASettingThatWouldBeLostCannotBeApproved() {
        val key = "sk-" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4"
        val found = PluginKit.inspect(
            mapOf(
                ".mcp.json" to """{"mcpServers":{"keyed":{"command":"x","env":{"K":"$key"}},"odd":{"command":"x\u202Ey"},"long":{"command":"${"a".repeat(2_000)}"}}}""",
                "hooks/hooks.json" to """{"hooks":{"Stop":[{"if":"never","hooks":[{"type":"command","command":"x"}]}]}}""",
            ),
        )
        assertEquals(4, found.runners.size)
        assertTrue(found.runners.none { it.approvable }, found.runners.toString())
        assertTrue(found.lines().none { key in it })
    }

    @Test
    fun aGeminiExtensionGoesToGeminisFoldersAndItsServersCannotBeApproved() {
        val found = PluginKit.inspect(
            mapOf(
                "gemini-extension.json" to """{"name":"notes","version":"1.0.0","mcpServers":{"n":{"command":"node"}}}""",
                "skills/tidy/SKILL.md" to "---\nname: tidy\n---\n\nTidy.\n",
                "agents/helper.md" to "---\nname: helper\n---\n\nHelp.\n",
                "commands/git/log.toml" to "description = \"Log\"\nprompt = \"Say what changed.\"\n",
                "commands/sh.toml" to "prompt = \"!{git diff}\"\n",
                "commands/spelled.toml" to "prompt = \"\\u0021{git diff}\"\n",
                "commands/other.md" to "Not a Gemini command.",
            ),
        )
        assertEquals(setOf("cli-gemini"), found.clis)
        assertEquals(
            listOf(".gemini/skills/aive-plug-notes-tidy/SKILL.md", ".gemini/agents/aive-plug-notes-helper.md", ".gemini/commands/aive-plug-notes-git-log.toml").sorted(),
            PluginKit.filesFor(found, "cli-gemini").map { it.relativePath }.sorted(),
        )
        assertEquals(setOf("sh", "spelled", "other"), found.items.filterNot { it.copied }.map { it.name }.toSet())
        assertFalse(found.runners.single().approvable)
        assertEquals(emptyList(), PluginKit.filesFor(found, "cli-claude"), "it is not written for Claude Code")
    }

    @Test
    fun aPortablePluginIsForCodexAndCopilotAndWritesASharedSkillOnce() {
        val found = PluginKit.inspect(mapOf("plugin.json" to """{"name":"both"}""", "skills/s/SKILL.md" to "# s", "agents/a.agent.md" to "# a"))
        assertEquals(setOf("cli-codex", "cli-copilot"), found.clis)
        assertEquals(listOf(".agents/skills/aive-plug-both-s/SKILL.md"), PluginKit.filesFor(found, "cli-codex").map { it.relativePath })
        assertEquals(listOf(".agents/skills/aive-plug-both-s/SKILL.md", ".copilot/agents/aive-plug-both-a.agent.md"), PluginKit.filesFor(found, "cli-copilot").map { it.relativePath })
        val copilotOnly = PluginKit.inspect(mapOf(".plugin/plugin.json" to """{"name":"c"}""", "skills/s/SKILL.md" to "# s"))
        assertEquals(listOf(".github/skills/aive-plug-c-s/SKILL.md"), PluginKit.filesFor(copilotOnly, "cli-copilot", project = true).map { it.relativePath })
    }

    @Test
    fun filesAreNamespacedUnderAivePlugAndStayInsideClaudesFolders() {
        val paths = PluginKit.filesFor(PluginKit.inspect(files), "cli-claude").map { it.relativePath }.sorted()
        assertEquals(listOf(".claude/agents/aive-plug-deploy-tools-checker.md", ".claude/skills/aive-plug-deploy-tools-review/SKILL.md", ".claude/skills/aive-plug-deploy-tools-status/SKILL.md"), paths)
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
        assertTrue("hooks" in PluginKit.refusal("---\n\"hooks\": {}\n---\n")!!, "a quoted key is the same key")
        assertTrue(PluginKit.refusal("---\n{hooks: {}}\n---\n") != null)
        assertTrue(PluginKit.refusal("x".repeat(PluginKit.MAX_FILE_CHARS + 1))!!.contains("longer"))
    }

    @Test
    fun aBrokenManifestDoesNotStopTheInspection() {
        val found = PluginKit.inspect(mapOf(".claude-plugin/plugin.json" to "{not json", "skills/a/SKILL.md" to "# a"))
        assertEquals("plugin", found.name)
        assertEquals(1, found.copiedItems.size)
    }
}
