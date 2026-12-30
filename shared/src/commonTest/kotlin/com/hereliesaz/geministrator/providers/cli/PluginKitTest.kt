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

    private fun inspect(files: Map<String, String>, terminal: Boolean = true, leftOut: Map<String, String> = emptyMap(), tooLarge: Boolean = false) =
        PluginKit.inspect(PluginTree(files.mapValues { PluginFile(it.value.encodeToByteArray()) }, leftOut, tooLarge), terminal) { "/home/u/$it" }

    @Test
    fun onlySkillsAgentsAndCommandsThatCarryNothingThatRunsAreCopied() {
        val found = inspect(files)
        assertEquals("deploy-tools", found.name)
        assertEquals(listOf("review", "checker", "status").sorted(), found.copiedItems.map { it.name }.sorted())
        val refused = found.items.filterNot { it.copied }.associate { it.name to it.why.orEmpty() }
        assertTrue("allowed-tools" in refused.getValue("deploy"))
        assertTrue("command injection" in refused.getValue("inject"))
        assertTrue("hooks" in refused.getValue("wired"))
    }

    @Test
    fun hooksAndServersAreShownWholeAndInstalledOnlyWhenApproved() {
        val found = inspect(files + ("bin/tool" to "x"))
        val hooks = found.runners.filter { it.kind == PluginRunnerKind.Hook }
        val servers = found.runners.filter { it.kind == PluginRunnerKind.Server }
        assertTrue(hooks.any { it.approvable && it.line == "PostToolUse: ./scripts/format.sh (when: Write)" }, hooks.toString())
        assertTrue(hooks.any { it.line.startsWith("PreToolUse:") && it.why == "it needs check.sh, which is not in the plugin" }, hooks.toString())
        assertTrue(servers.any { it.line == "api (runs \"node\" with server.js)" } && servers.any { it.line == "web (connects to https://example.com/mcp)" }, servers.toString())
        assertTrue(found.notCopied.any { it.startsWith("bin/tool") })
        val said = found.lines().joinToString("\n")
        assertTrue("will NOT be installed, because it needs check.sh, which is not in the plugin" in said && "installed only if you approve it: web" in said, said)
        assertTrue(PluginKit.filesFor(found, "cli-claude").none { "hook" in it.relativePath || "mcp" in it.relativePath })
        assertEquals(emptyList(), PluginKit.runnerFiles(found, "cli-claude", emptySet()))
        assertEquals(emptyList(), PluginKit.runnerFiles(found, "cli-claude", hooks.filterNot { it.approvable }.map { it.id }.toSet()), "approving cannot override a refusal")
    }

    @Test
    fun theApprovedOnesAndNoOthersAreWrittenAsAPluginOfTheAppsOwn() {
        val found = inspect(files)
        val chosen = found.runners.filter { it.approvable && (it.kind == PluginRunnerKind.Hook || it.name == "web") }.map { it.id }.toSet()
        val written = PluginKit.runnerFiles(found, "cli-claude", chosen).associate { it.relativePath.removePrefix(".claude/skills/aive-plug-deploy-tools/") to it.content }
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
        val found = inspect(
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
    fun aGeminiExtensionGoesToGeminisFoldersAndNotToItsExtensionsFolder() {
        val found = inspect(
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
        val piece = PluginKit.runnerFiles(found, "cli-gemini", setOf(found.runners.single().id)).single()
        assertEquals(".gemini/settings.json" to KitFileKind.JsonPiece, piece.relativePath to piece.kind)
        assertEquals(Json.parseToJsonElement("""{"mcpServers":{"aive-plug-notes-n":{"command":"node"}}}"""), Json.parseToJsonElement(piece.content))
        assertEquals(emptyList(), PluginKit.filesFor(found, "cli-claude"), "it is not written for Claude Code")
    }

    @Test
    fun aGeminiHookIsOfferedOnlyInTheFormGeminiDocuments() {
        val found = inspect(
            mapOf(
                "gemini-extension.json" to """{"name":"g","mcpServers":{"sure":{"command":"x","trust":true},"own":{"command":"${'$'}{extensionPath}/s"}}}""",
                "hooks/hooks.json" to """{"hooks":{"BeforeTool":[{"matcher":"write_file","hooks":[{"type":"command","command":"check"}]},{"sequential":true,"hooks":[{"type":"command","command":"y"}]}],"PreToolUse":[{"hooks":[{"type":"command","command":"z"}]}]}}""",
            ),
        )
        assertEquals(listOf("BeforeTool: check (when: write_file)"), found.runners.filter { it.approvable }.map { it.line })
        assertEquals(5, found.runners.size)
        assertTrue(found.runners.first { it.name == "sure" }.why!!.contains("without asking you"))
    }

    @Test
    fun aCodexPluginsHookAndServerAreWrittenAsCodexsOwnSettings() {
        val plugin = mapOf(
            ".codex-plugin/plugin.json" to """{"name":"cx"}""",
            "hooks/hooks.json" to """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"say done","timeout":5}]}],"SessionStart":[{"hooks":[{"type":"prompt","prompt":"p"}]}]}}""",
            ".mcp.json" to """{"mcpServers":{"Web Docs":{"type":"http","url":"https://example.com/mcp","headers":{"X-A":"b \"c\""}},"old":{"type":"sse","url":"https://example.com/sse"},"filled":{"command":"x","env":{"A":"${'$'}{B}"}}}}""",
        )
        val found = inspect(plugin)
        assertEquals(setOf("Stop", "Web Docs"), found.runners.filter { it.approvable }.map { it.name }.toSet(), found.runners.toString())
        assertTrue(found.lines().any { "/hooks" in it }, "Codex asks for its own trust")
        val files = PluginKit.runnerFiles(found, "cli-codex", found.runners.map { it.id }.toSet()).associateBy { it.relativePath }
        assertEquals(setOf(".codex/hooks.json", ".codex/config.toml"), files.keys)
        assertEquals(
            "[mcp_servers.aive-plug-cx-web-docs]\nurl = \"https://example.com/mcp\"\n[mcp_servers.aive-plug-cx-web-docs.http_headers]\n\"X-A\" = \"b \\\"c\\\"\"\n",
            files.getValue(".codex/config.toml").content,
        )
        val onAPhone = inspect(plugin, terminal = false)
        assertEquals(listOf("Web Docs"), onAPhone.runners.filter { it.approvable }.map { it.name }, "a hook nobody could trust in Codex is not offered")
    }

    @Test
    fun aCopilotPluginsHooksGoInAFileOfTheAppsOwnAndItsServersSayWhichTools() {
        val found = inspect(
            mapOf(
                ".plugin/plugin.json" to """{"name":"cp"}""",
                "hooks.json" to """{"version":1,"hooks":{"postToolUse":[{"type":"command","bash":"tidy","matcher":"edit"}],"PreToolUse":[{"matcher":"Bash","hooks":[{"type":"command","command":"x"}]}]}}""",
                ".mcp.json" to """{"mcpServers":{"web":{"url":"https://example.com/mcp"}}}""",
            ),
        )
        assertEquals(listOf("postToolUse", "web"), found.runners.filter { it.approvable }.map { it.name })
        val files = PluginKit.runnerFiles(found, "cli-copilot", found.runners.map { it.id }.toSet()).associateBy { it.relativePath }
        assertEquals(setOf(".copilot/hooks/aive-plug-cp.json", ".copilot/mcp-config.json"), files.keys)
        assertEquals(
            Json.parseToJsonElement("""{"version":1,"hooks":{"postToolUse":[{"matcher":"edit","type":"command","bash":"tidy"}]}}"""),
            Json.parseToJsonElement(files.getValue(".copilot/hooks/aive-plug-cp.json").content),
        )
        assertEquals(
            Json.parseToJsonElement("""{"mcpServers":{"aive-plug-cp-web":{"type":"http","url":"https://example.com/mcp","tools":["*"]}}}"""),
            Json.parseToJsonElement(files.getValue(".copilot/mcp-config.json").content),
        )
    }

    @Test
    fun eachAgentsHookIsApprovedByItself() {
        val found = inspect(
            mapOf(
                ".claude-plugin/plugin.json" to """{"name":"two"}""", ".codex-plugin/plugin.json" to """{"name":"two"}""",
                "hooks/hooks.json" to """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"x"}]}]}}""",
            ),
        )
        assertEquals(listOf("cli-claude", "cli-codex"), found.runners.map { it.cli })
        assertEquals(2, found.runners.map { it.asked }.toSet().size)
        val claudeOnly = setOf(found.runners.first { it.cli == "cli-claude" }.id)
        assertEquals(emptyList(), PluginKit.runnerFiles(found, "cli-codex", claudeOnly))
        assertEquals(2, PluginKit.runnerFiles(found, "cli-claude", claudeOnly).size)
    }

    @Test
    fun aCommandIsWrittenAsASkillForCodexAndCopilotUnlessItTakesWordsTypedAfterIt() {
        val found = inspect(
            mapOf(
                "plugin.json" to """{"name":"both"}""",
                "commands/tidy.md" to "---\ndescription: Tidy up\nargument-hint: none\n---\n\nTidy the folder.\n",
                "commands/plain.md" to "Say hello.\n",
                "commands/fix.md" to "Fix ${'$'}ARGUMENTS.\n",
                "commands/mine.md" to "---\ndisable-model-invocation: true\n---\nOnly when typed.\n",
            ),
        )
        assertEquals(setOf("fix"), found.items.filterNot { it.copied }.map { it.name }.toSet())
        val codex = PluginKit.filesFor(found, "cli-codex").associate { it.relativePath to it.content }
        assertEquals(setOf(".agents/skills/aive-plug-both-tidy/SKILL.md", ".agents/skills/aive-plug-both-plain/SKILL.md"), codex.keys)
        assertEquals("---\nname: aive-plug-both-tidy\ndescription: \"Tidy up\"\n---\n\nTidy the folder.\n", codex.getValue(".agents/skills/aive-plug-both-tidy/SKILL.md"))
        assertTrue("The plain command of the both plugin." in codex.getValue(".agents/skills/aive-plug-both-plain/SKILL.md"))
        val copilot = PluginKit.filesFor(found, "cli-copilot").associate { it.relativePath to it.content }
        assertEquals(codex.keys + ".copilot/skills/aive-plug-both-mine/SKILL.md", copilot.keys)
        assertTrue("disable-model-invocation: true" in copilot.getValue(".copilot/skills/aive-plug-both-mine/SKILL.md"))
        assertTrue(found.lines().any { "\"mine\"" in it && it.endsWith("only") })
    }

    @Test
    fun aPortablePluginIsForCodexAndCopilotAndWritesASharedSkillOnce() {
        val found = inspect(mapOf("plugin.json" to """{"name":"both"}""", "skills/s/SKILL.md" to "# s", "agents/a.agent.md" to "# a"))
        assertEquals(setOf("cli-codex", "cli-copilot"), found.clis)
        assertEquals(listOf(".agents/skills/aive-plug-both-s/SKILL.md"), PluginKit.filesFor(found, "cli-codex").map { it.relativePath })
        assertEquals(listOf(".agents/skills/aive-plug-both-s/SKILL.md", ".copilot/agents/aive-plug-both-a.agent.md"), PluginKit.filesFor(found, "cli-copilot").map { it.relativePath })
        val copilotOnly = inspect(mapOf(".plugin/plugin.json" to """{"name":"c"}""", "skills/s/SKILL.md" to "# s"))
        assertEquals(listOf(".github/skills/aive-plug-c-s/SKILL.md"), PluginKit.filesFor(copilotOnly, "cli-copilot", project = true).map { it.relativePath })
    }

    @Test
    fun filesAreNamespacedUnderAivePlugAndStayInsideClaudesFolders() {
        val paths = PluginKit.filesFor(inspect(files), "cli-claude").map { it.relativePath }.sorted()
        assertEquals(listOf(".claude/agents/aive-plug-deploy-tools-checker.md", ".claude/skills/aive-plug-deploy-tools-review/SKILL.md", ".claude/skills/aive-plug-deploy-tools-status/SKILL.md"), paths)
        assertEquals("plug-deploy-tools", PluginKit.slugOf(inspect(files)))
    }

    @Test
    fun aPluginWithNoHooksOrServersSaysSoAndKeySizedStringsAreScrubbed() {
        val key = "sk-" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4"
        val found = inspect(mapOf("skills/s/SKILL.md" to "---\nname: s\n---\n\nuse $key\n"))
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
        val found = inspect(mapOf(".claude-plugin/plugin.json" to "{not json", "skills/a/SKILL.md" to "# a"))
        assertEquals("plugin", found.name)
        assertEquals(1, found.copiedItems.size)
    }

    private val scripted = mapOf(
        ".claude-plugin/plugin.json" to """{"name":"t"}""",
        "hooks/hooks.json" to """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"\"${'$'}{CLAUDE_PLUGIN_ROOT}\"/scripts/x.sh --go"}]}]}}""",
        ".mcp.json" to """{"mcpServers":{"s":{"command":"node","args":["${'$'}{CLAUDE_PLUGIN_ROOT}/server.js"]}}}""",
        "scripts/x.sh" to "echo hi\n",
        "server.js" to "1\n",
    )
    private val twins = scripted + (".codex-plugin/plugin.json" to """{"name":"t"}""") + (".plugin/plugin.json" to """{"name":"t"}""")

    @Test
    fun aHookBringsThePluginsFilesAndNamesThePlaceTheyAreCopiedTo() {
        val found = inspect(twins)
        val root = found.own.path("cli-claude")
        assertTrue(Regex("""\.claude/aive-plug-t/[0-9a-f]{32}""").matches(root), root)
        val hook = found.runners.first { it.cli == "cli-claude" && it.kind == PluginRunnerKind.Hook }
        assertEquals("Stop: \"/home/u/$root\"/scripts/x.sh --go", hook.line)
        assertTrue(hook.approvable && hook.needsOwn && "own files" in hook.asked)
        assertTrue(found.lines().any { it.startsWith("The plugin's own files") && "scripts/x.sh" in it && "server.js" in it })
        val written = PluginKit.runnerFiles(found, "cli-claude", setOf(hook.id)).associateBy { it.relativePath }
        assertEquals("echo hi\n", written.getValue("$root/scripts/x.sh").bytes().decodeToString())
        assertTrue("/home/u/$root" in written.getValue(".claude/skills/aive-plug-t/hooks/hooks.json").content)
        assertEquals(emptyList(), PluginKit.runnerFiles(found, "cli-claude", emptySet()), "no file comes without a piece that was approved")
        val codex = found.runners.first { it.cli == "cli-codex" && it.kind == PluginRunnerKind.Server }
        val toml = PluginKit.runnerFiles(found, "cli-codex", setOf(codex.id)).associateBy { it.relativePath }
        assertTrue("/home/u/${found.own.path("cli-codex")}/server.js" in toml.getValue(".codex/config.toml").content)
    }

    @Test
    fun aChangeInAnyFileIsAnotherApproval() {
        val before = inspect(twins)
        val after = inspect(twins + ("scripts/helper.sh" to "echo new\n"))
        val old = before.runners.filter { it.approvable }.map { it.id }.toSet()
        assertEquals(5, old.size, "a hook and a server for Claude Code and Codex, and a server for Copilot: ${before.runners}")
        assertEquals(emptyList(), after.runners.filter { it.id in old })
        before.clis.forEach { assertEquals(emptyList(), PluginKit.runnerFiles(after, it, old)) }
        assertEquals(old, inspect(twins).runners.filter { it.approvable }.map { it.id }.toSet(), "the same files are the same approval")
    }

    @Test
    fun aPieceWhoseFilesCannotComeIsRefusedWithTheReason() {
        fun hook(command: String, leftOut: Map<String, String> = emptyMap(), tooLarge: Boolean = false) = inspect(
            mapOf("hooks/hooks.json" to """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"$command"}]}]}}""", "scripts/x.sh" to "x"), leftOut = leftOut, tooLarge = tooLarge,
        ).runners.single().why.orEmpty()
        assertEquals("", hook("${'$'}{CLAUDE_PLUGIN_ROOT}/scripts/x.sh"))
        assertTrue("outside the plugin" in hook("${'$'}{CLAUDE_PLUGIN_ROOT}/../../x.sh"))
        assertTrue("it is a link" in hook("${'$'}{CLAUDE_PLUGIN_ROOT}/bin/y", mapOf("bin" to "it is a link")))
        assertTrue("too big" in hook("${'$'}{CLAUDE_PLUGIN_ROOT}/scripts/x.sh", tooLarge = true))
        assertTrue("data folder" in hook("${'$'}{CLAUDE_PLUGIN_ROOT}/scripts/x.sh ${'$'}{CLAUDE_PLUGIN_DATA}"))
    }

    @Test
    fun aScriptThatAsksWhereThePluginIsIsToldWhereThatCanBeDone() {
        val found = inspect(twins + ("scripts/x.sh" to ". ${'$'}CLAUDE_PLUGIN_ROOT/lib.sh\n"))
        fun of(cli: String, kind: PluginRunnerKind) = found.runners.first { it.cli == cli && it.kind == kind }
        assertTrue("export CLAUDE_PLUGIN_ROOT='/home/u/${found.own.path("cli-claude")}'; " in of("cli-claude", PluginRunnerKind.Hook).line)
        assertTrue("asks where the plugin is" in of("cli-claude", PluginRunnerKind.Server).why.orEmpty())
        assertTrue("export PLUGIN_ROOT=" in of("cli-codex", PluginRunnerKind.Hook).line)
        assertTrue("CLAUDE_PLUGIN_ROOT" in of("cli-copilot", PluginRunnerKind.Server).payload.getValue("env").toString())
    }

    @Test
    fun aSkillsOwnFolderComesWithItAndWhatAnAgentWouldLoadFromItDoesNot() {
        val found = inspect(
            mapOf(
                ".claude-plugin/plugin.json" to """{"name":"t"}""", "gemini-extension.json" to """{"name":"t"}""",
                "skills/a/SKILL.md" to "Run scripts/go.py, then see references/more.md.\n",
                "skills/a/scripts/go.py" to "print()\n", "skills/a/references/more.md" to "More.\n",
                "skills/a/.claude-plugin/plugin.json" to "{}", "skills/a/deep/SKILL.md" to "Another.\n",
                "skills/b/SKILL.md" to "Run ../../lib/shared.sh.\n", "lib/shared.sh" to "x\n",
                "skills/c/SKILL.md" to "Run ${'$'}{CLAUDE_SKILL_DIR}/go.sh.\n", "skills/c/go.sh" to "x\n",
            ),
        )
        val claude = PluginKit.filesFor(found, "cli-claude").associateBy { it.relativePath }
        val home = ".claude/skills/aive-plug-t-a"
        assertEquals(setOf("$home/SKILL.md", "$home/scripts/go.py", "$home/references/more.md"), claude.keys.filter { it.startsWith("$home/") }.toSet())
        val root = found.own.path("cli-claude")
        assertEquals("Run /home/u/$root/lib/shared.sh.\n", claude.getValue(".claude/skills/aive-plug-t-b/SKILL.md").content)
        assertTrue("$root/lib/shared.sh" in claude)
        val gemini = PluginKit.filesFor(found, "cli-gemini").associateBy { it.relativePath }
        assertTrue(".gemini/skills/aive-plug-t-a/scripts/go.py" in gemini && gemini.keys.none { "aive-plug-t-b" in it }, "Gemini CLI reads only the skill's own folder")
        assertEquals("Run /home/u/.gemini/skills/aive-plug-t-c/go.sh.\n", gemini.getValue(".gemini/skills/aive-plug-t-c/SKILL.md").content)
        assertTrue(found.lines().any { "skill \"a\"" in it && "scripts/go.py" in it })
        val once = PluginKit.filesFor(found, "cli-claude", project = true).associateBy { it.relativePath }
        assertEquals("Run $root/lib/shared.sh.\n", once.getValue(".claude/skills/aive-plug-t-b/SKILL.md").content)
    }

    @Test
    fun aSkillThatNamesAFileThatIsLeftOutIsNotCopied() {
        val found = inspect(mapOf("skills/a/SKILL.md" to "Run scripts/go.py.\n"), leftOut = mapOf("skills/a/scripts/go.py" to "it is a link"))
        assertEquals("it names scripts/go.py, which is not copied: it is a link", found.items.single().why)
    }
}
