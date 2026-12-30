package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.control.ControlRedaction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** One skill, agent or command a plugin offers, and whether the app will copy it. [why] is plain words when it will not. */
data class PluginItem(val kind: String, val name: String, val path: String, val content: String, val why: String?) { val copied: Boolean get() = why == null }

enum class PluginRunnerKind { Hook, Server }

/**
 * One hook or MCP server a plugin declares: something that would start a program or reach a service by itself. [line] says all of it. It is
 * installed only when the person approves this one; [why] is plain words when it cannot be, whatever they answer. [name] is the hook's event
 * or the server's name, [matcher] the hook's own matcher, [payload] exactly what is written.
 */
data class PluginRunner(
    val id: String, val kind: PluginRunnerKind, val name: String, val matcher: String?, val payload: JsonObject, val line: String, val why: String?,
) { val approvable: Boolean get() = why == null }

/** What was found in a plugin, in a shape the screen can say in plain words before anything is installed. */
data class PluginInspection(
    val name: String,
    val description: String,
    /** The agents this plugin is written for, by provider id: the ones whose own manifest it carries. */
    val clis: Set<String>,
    val items: List<PluginItem>,
    /** Hooks and servers. None is installed unless it is approved by itself. */
    val runners: List<PluginRunner>,
    /** Anything else present that is not copied (scripts, executables, themes). */
    val notCopied: List<String>,
) {
    val copiedItems: List<PluginItem> get() = items.filter { it.copied }

    /** The summary, one line each, in plain words. */
    fun lines(): List<String> = buildList {
        add("$name: $description".trim().trimEnd(':'))
        add("Written for ${clis.map { id -> CliAgentSpecs.all.firstOrNull { it.id == id }?.displayName ?: id }.joinToString(", ")}")
        copiedItems.forEach { add("Will copy ${it.kind} \"${it.name}\" (${it.path})") }
        items.filterNot { it.copied }.forEach { add("Will NOT copy ${it.kind} \"${it.name}\": ${it.why}") }
        runners.forEach { runner ->
            val what = if (runner.kind == PluginRunnerKind.Hook) "Hook (it runs a command by itself)" else "Server (it starts a program or reaches a service)"
            add(if (runner.approvable) "$what, installed only if you approve it: ${runner.line}" else "$what, will NOT be installed, because ${runner.why}: ${runner.line}")
        }
        notCopied.forEach { add("Not copied: $it") }
        if (runners.isEmpty()) add("It declares no hooks or servers.")
        add("Its text becomes instructions the agent follows, so read it as you would a program you are about to trust.")
    }
}

/**
 * Reads a plugin repository's text files and says what they hold. Pure: nothing is fetched, written or run here. The layouts are the ones the
 * vendors document: Claude Code (`.claude-plugin/plugin.json`, `skills/`, `agents/`, `commands/<name>.md`, `hooks/hooks.json`, `.mcp.json`), Gemini
 * CLI extensions (`gemini-extension.json`, `skills/`, `agents/`, `commands/<name>.toml`), Codex plugins (`.codex-plugin/plugin.json`, `skills/`) and
 * GitHub Copilot CLI plugins (`.plugin/`, `.github/plugin/`, `skills/`, `agents/`). A `plugin.json` at the top is the portable form Codex and Copilot share.
 *
 * Skills, agents and commands are copied only when they carry nothing that runs: a file whose front matter sets hooks, MCP servers, pre-approved
 * tools, a permission mode or a shell, or whose body runs a command when it loads, is left out and said so. A hook or an MCP server is installed
 * only when the person approves that one ([runnerFiles]), and only for Claude Code, the one CLI with a folder of the app's own that loads them.
 * The plugin's own path overrides are not followed.
 */
object PluginKit {
    const val MAX_ITEMS = 40
    const val MAX_FILE_CHARS = 16_000
    private const val MAX_RUNNERS = 40
    private const val MAX_RUNNER_CHARS = 1_000
    private const val CLAUDE = "cli-claude"
    private const val GEMINI = "cli-gemini"
    private const val CODEX = "cli-codex"
    private const val COPILOT = "cli-copilot"

    /** Where each CLI's plugin manifest is, in the order they are read; the first one present names the plugin. */
    private val manifests: List<Pair<String, Set<String>>> = listOf(
        ".claude-plugin/plugin.json" to setOf(CLAUDE),
        "gemini-extension.json" to setOf(GEMINI),
        ".codex-plugin/plugin.json" to setOf(CODEX),
        "plugin.json" to setOf(CODEX, COPILOT),
        ".plugin/plugin.json" to setOf(COPILOT),
        ".github/plugin/plugin.json" to setOf(COPILOT),
    )
    private val deniedFrontMatter = setOf("hooks", "mcpservers", "mcp-servers", "allowed-tools", "allowedtools", "permissionmode", "shell", "context", "agent")
    private val injection = Regex("""(^|\n)\s*```!|!`""")
    private val pluginVariables = listOf("CLAUDE_PLUGIN_ROOT", "CLAUDE_PLUGIN_DATA", "user_config.", "extensionPath", "PLUGIN_ROOT")
    private val json = Json { prettyPrint = true }

    private val skillPath = Regex("""skills/([^/]+)/SKILL\.md""")
    private val agentPath = Regex("""agents/([^/]+?)(?:\.agent)?\.md""")
    private val commandPath = Regex("""commands/([^/]+)\.md""")
    private val commandTomlPath = Regex("""commands/(.+)\.toml""")

    /** [files]: repository path (relative to the plugin folder) -> text, for every text file the fetch kept; [otherPaths]: the other paths present. */
    fun inspect(files: Map<String, String>, otherPaths: List<String> = emptyList()): PluginInspection {
        val present = manifests.filter { (path, _) -> path in files }
        // With no manifest at all the folder is read in Claude Code's layout, whose manifest is optional.
        val clis = present.flatMap { it.second }.toSet().ifEmpty { setOf(CLAUDE) }
        val declared = present.map { (path, ids) -> ids to runCatching { Json.parseToJsonElement(files.getValue(path)).jsonObject }.getOrNull() }
        val first = declared.firstNotNullOfOrNull { it.second }
        val name = (first?.get("name") as? JsonPrimitive)?.contentOrNull?.let { safeName(it) } ?: "plugin"
        val description = (first?.get("description") as? JsonPrimitive)?.contentOrNull.orEmpty().let { oneLine(it, 200) }

        val found = files.keys.sorted().mapNotNull { path -> itemAt(path)?.let { (kind, raw) -> Triple(kind, RoleKit.slug(raw), path) } }
            .sortedBy { listOf("skill", "agent", "command").indexOf(it.first) }
        val taken = mutableSetOf<String>()
        val items = found.take(MAX_ITEMS).map { (kind, slug, path) ->
            val text = files.getValue(path)
            val probe = PluginItem(kind, slug, path, "", null)
            val places = clis.mapNotNull { place(it, probe, "x-$slug", project = false) }
            val why = when {
                places.isEmpty() -> "none of the agents this plugin is written for has a verified place for it"
                path.endsWith(".toml") -> tomlRefusal(text)
                else -> refusal(text)
            } ?: if (places.any { it in taken }) "a skill of the same name takes its place" else null
            if (why == null) taken += places
            PluginItem(kind, slug, path, ControlRedaction.scrub(text).take(MAX_FILE_CHARS), why)
        }

        val runners = mutableListOf<PluginRunner>()
        val claude = CLAUDE in clis
        listOf("hooks/hooks.json", "hooks.json").filter { it in files }.forEach { path ->
            val root = runCatching { Json.parseToJsonElement(files.getValue(path)).jsonObject["hooks"] as? JsonObject }.getOrNull()
            if (root == null) runners.unreadable(PluginRunnerKind.Hook, path) else runners.hooks(root, claude && path == "hooks/hooks.json")
        }
        declared.forEach { (ids, manifest) -> manifest?.get("hooks")?.let { runners.hooks(it, CLAUDE in ids) } }
        listOf(".mcp.json", "mcp.json", ".github/mcp.json").filter { it in files }.forEach { path ->
            val root = runCatching { Json.parseToJsonElement(files.getValue(path)).jsonObject.let { it["mcpServers"] ?: it } }.getOrNull()
            if (root == null) runners.unreadable(PluginRunnerKind.Server, path) else runners.servers(root, claude && path == ".mcp.json")
        }
        declared.forEach { (ids, manifest) -> manifest?.get("mcpServers")?.let { runners.servers(it, CLAUDE in ids) } }

        val read = found.map { it.third }.toSet()
        val notCopied = buildList {
            if (found.size > MAX_ITEMS) add("${found.size - MAX_ITEMS} more skills, agents and commands (only the first $MAX_ITEMS are read)")
            files.keys.filter { it.startsWith("commands/") && it !in read }.sorted().forEach { add("$it (not a command file The Aive can read)") }
            declared.forEach { (_, manifest) -> if (manifest?.get("lspServers") != null) add("language servers declared in the manifest (a program; never installed)") }
            (files.keys + otherPaths).filter { path ->
                listOf("bin/", "scripts/", "monitors/", "workflows/", "policies/", "themes/").any(path::startsWith) || path.endsWith(".sh")
            }.distinct().sorted().take(20).forEach { add("$it (never installed or run)") }
            declared.flatMap { (_, manifest) -> manifest?.keys.orEmpty() }.filter { it in setOf("skills", "agents", "commands", "outputStyles") }.distinct()
                .forEach { add("path overrides in the manifest for \"$it\" are not followed; only the standard folders are read") }
        }
        return PluginInspection(name, description, clis, items, runners.take(MAX_RUNNERS), notCopied)
    }

    private fun itemAt(path: String): Pair<String, String>? =
        skillPath.matchEntire(path)?.let { "skill" to it.groupValues[1] }
            ?: agentPath.matchEntire(path)?.let { "agent" to it.groupValues[1] }
            ?: commandPath.matchEntire(path)?.let { "command" to it.groupValues[1] }
            ?: commandTomlPath.matchEntire(path)?.let { "command" to it.groupValues[1] }

    /**
     * Where [cli] reads [item] from, under the user's home folder or, with [project], under the project; null where no place was verified. A Claude
     * Code command is written as a skill, which is what Claude Code made of commands: the folder's name is what is typed.
     */
    private fun place(cli: String, item: PluginItem, id: String, project: Boolean): String? {
        val toml = item.path.endsWith(".toml")
        return when (cli) {
            CLAUDE -> when { toml -> null; item.kind == "agent" -> ".claude/agents/$id.md"; else -> ".claude/skills/$id/SKILL.md" }
            GEMINI -> when {
                item.kind == "skill" -> ".gemini/skills/$id/SKILL.md"
                item.kind == "agent" -> ".gemini/agents/$id.md"
                toml -> ".gemini/commands/$id.toml"
                else -> null
            }
            CODEX -> if (item.kind == "skill") ".agents/skills/$id/SKILL.md" else null
            COPILOT -> {
                val root = if (project) ".github" else ".copilot"
                when (item.kind) { "skill" -> "$root/skills/$id/SKILL.md"; "agent" -> "$root/agents/$id.agent.md"; else -> null }
            }
            else -> null
        }
    }

    /** Whether [text] runs a command by itself when a CLI loads it as a skill. */
    internal fun runsCommand(text: String): Boolean = injection.containsMatchIn(text)

    /** Why a skill, agent or command file is not copied, or null when it carries nothing that runs. */
    internal fun refusal(text: String): String? {
        if (text.length > MAX_FILE_CHARS) return "it is longer than $MAX_FILE_CHARS characters"
        val lines = text.lines()
        if (lines.firstOrNull()?.trim() == "---") {
            val end = lines.drop(1).indexOfFirst { it.trim() == "---" }
            if (end >= 0) {
                lines.subList(1, end + 1).forEach { line ->
                    if (line.trimStart().startsWith("{")) return "its front matter is written in a form The Aive does not read"
                    val key = line.substringBefore(':', "").trim().trim('"', '\'').lowercase()
                    if (!line.startsWith(" ") && key in deniedFrontMatter) return "its front matter sets \"$key\", which can run commands or widen what the agent may do"
                }
            }
        }
        if (runsCommand(text)) return "it uses command injection (an exclamation mark before a backtick), which runs a command when the skill loads"
        return null
    }

    /** Why a Gemini CLI command file is not copied, or null when it carries nothing that runs. */
    private fun tomlRefusal(text: String): String? = when {
        text.length > MAX_FILE_CHARS -> "it is longer than $MAX_FILE_CHARS characters"
        "!{" in text -> "it runs a shell command when it is used"
        // A TOML string can spell the same two characters as escapes, so a file that spells any character by its code is not read.
        Regex("""\\[uUx]""").containsMatchIn(text) -> "it spells characters by their codes, which can hide a command"
        text.lines().none { Regex("""prompt\s*=.*""").matches(it.trim()) } -> "it has no prompt"
        else -> null
    }

    /** The plugin's copied skills, agents and commands for [cli], under its user folders or, with [project], a project's; all named `aive-plug-<plugin>-<item>`. */
    fun filesFor(inspection: PluginInspection, cli: String, project: Boolean = false): List<KitFile> {
        if (cli !in inspection.clis) return emptyList()
        val folder = folderOf(inspection)
        return inspection.copiedItems.mapNotNull { item ->
            val id = "$folder-${item.name}".take(64).trimEnd('-')
            // Copilot reads the folder Codex does too: a plugin for both has each skill written once.
            val reader = if (cli == COPILOT && item.kind == "skill" && CODEX in inspection.clis) CODEX else cli
            place(reader, item, id, project)?.let { KitFile(it, item.content.trimEnd() + "\n", KitFileKind.Whole) }
        }.distinctBy { it.relativePath }
    }

    /**
     * The files that install the [approved] hooks and servers (by id) for Claude Code: a small plugin of the app's own in
     * `~/.claude/skills/aive-plug-<plugin>/`, which Claude Code loads as it stands, so none of the person's own settings files is written.
     */
    fun runnerFiles(inspection: PluginInspection, approved: Set<String>): List<KitFile> {
        val chosen = inspection.runners.filter { it.id in approved && it.approvable }
        if (chosen.isEmpty()) return emptyList()
        val folder = folderOf(inspection)
        val root = ".claude/skills/$folder"
        fun file(path: String, content: JsonObject) = KitFile("$root/$path", json.encodeToString(JsonObject.serializer(), content) + "\n", KitFileKind.Whole)
        val hooks = chosen.filter { it.kind == PluginRunnerKind.Hook }
        val servers = chosen.filter { it.kind == PluginRunnerKind.Server }
        return buildList {
            add(file(".claude-plugin/plugin.json", buildJsonObject {
                put("name", folder)
                put("description", "The hooks and servers of ${inspection.name} that were approved in The Aive.")
                put("version", "1.0.0")
            }))
            if (hooks.isNotEmpty()) add(file("hooks/hooks.json", buildJsonObject {
                put("hooks", buildJsonObject {
                    hooks.groupBy { it.name }.forEach { (event, list) ->
                        put(event, buildJsonArray {
                            list.forEach { hook ->
                                add(buildJsonObject {
                                    hook.matcher?.let { put("matcher", it) }
                                    put("hooks", JsonArray(listOf(hook.payload)))
                                })
                            }
                        })
                    }
                })
            }))
            if (servers.isNotEmpty()) add(file(".mcp.json", buildJsonObject { put("mcpServers", JsonObject(servers.associate { it.name to it.payload })) }))
        }
    }

    /** The slug a plugin's manifest entries are filed under. */
    fun slugOf(inspection: PluginInspection): String = "plug-" + RoleKit.slug(inspection.name).take(30)

    private fun folderOf(inspection: PluginInspection) = "aive-plug-" + RoleKit.slug(inspection.name).take(20).trimEnd('-')

    private fun safeName(text: String) = oneLine(text, 60).ifBlank { "plugin" }
    private fun oneLine(text: String, max: Int) = ControlRedaction.scrub(text).replace(Regex("\\s+"), " ").trim().take(max)

    private fun MutableList<PluginRunner>.unreadable(kind: PluginRunnerKind, path: String) =
        add(PluginRunner("${kind.name.lowercase()}-$size", kind, path, null, JsonObject(emptyMap()), path, "the file could not be read"))

    private fun MutableList<PluginRunner>.hooks(element: JsonElement, approvable: Boolean) {
        when (element) {
            is JsonObject -> element.forEach { (event, groups) ->
                (groups as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty().forEach { group ->
                    val matcher = (group["matcher"] as? JsonPrimitive)?.contentOrNull
                    (group["hooks"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty().forEach { hook ->
                        // Anything else said beside the matcher narrows when the hook runs, and it would be lost.
                        val others = group.keys - setOf("matcher", "hooks")
                        declare(PluginRunnerKind.Hook, event, matcher, hook, approvable, if (others.isEmpty()) null else "it sets \"${oneLine(others.first(), 40)}\", which The Aive does not carry over")
                    }
                }
            }
            is JsonArray -> element.forEach { hooks(it, approvable) }
            is JsonPrimitive -> add(PluginRunner("hook-$size", PluginRunnerKind.Hook, "hooks", null, JsonObject(emptyMap()), "the file ${oneLine(element.content, 100)}", "only the standard place is read"))
        }
    }

    private fun MutableList<PluginRunner>.servers(element: JsonElement, approvable: Boolean) {
        when (element) {
            is JsonObject -> element.forEach { (name, config) -> declare(PluginRunnerKind.Server, name, null, config as? JsonObject ?: JsonObject(emptyMap()), approvable, null) }
            is JsonArray -> element.forEach { servers(it, approvable) }
            is JsonPrimitive -> add(PluginRunner("server-$size", PluginRunnerKind.Server, "servers", null, JsonObject(emptyMap()), "the file ${oneLine(element.content, 100)}", "only the standard place is read"))
        }
    }

    private fun MutableList<PluginRunner>.declare(kind: PluginRunnerKind, name: String, matcher: String?, payload: JsonObject, approvable: Boolean, problem: String?) {
        if (any { it.kind == kind && it.name == name && it.matcher == matcher && it.payload == payload }) return
        val whole = name + matcher.orEmpty() + payload.toString()
        val why = problem ?: when {
            !approvable -> "only a Claude Code plugin's can be, since only Claude Code loads them from a folder of The Aive's own"
            payload.isEmpty() -> "it says nothing about what it would do"
            pluginVariables.any { it in whole } -> "it needs the plugin's own files or settings, which are not copied"
            whole.length > MAX_RUNNER_CHARS -> "it is too long to show in full"
            whole.any(::hidden) -> "it holds characters that cannot be seen"
            ControlRedaction.scrub(whole) != whole -> "it holds what looks like a key"
            kind == PluginRunnerKind.Server && any { it.kind == kind && it.name == name } -> "another server has the same name"
            else -> null
        }
        add(PluginRunner("${kind.name.lowercase()}-$size", kind, name, matcher, payload, describe(kind, name, matcher, payload), why))
    }

    private fun hidden(c: Char): Boolean = c != '\n' && c != '\t' && (c.category == CharCategory.CONTROL || c.category == CharCategory.FORMAT)

    /** Everything [payload] says, on one line: what it runs or reaches first, then every other setting. */
    private fun describe(kind: PluginRunnerKind, name: String, matcher: String?, payload: JsonObject): String {
        val main = listOf("command", "url", "prompt").firstOrNull { payload[it] is JsonPrimitive }
        val value = main?.let { (payload.getValue(it) as JsonPrimitive).content }
        val arguments = (payload["args"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.joinToString(" ") { (it as? JsonPrimitive)?.content ?: it.toString() }
        val rest = payload.filterKeys { it != main && (it != "args" || arguments == null) }.filterNot { (key, v) -> key == "type" && (v as? JsonPrimitive)?.contentOrNull == "command" }
        return oneLine(buildString {
            append(oneLine(name, 200))
            if (kind == PluginRunnerKind.Hook) {
                append(": ")
                append(value ?: "(declared)")
                arguments?.let { append(" $it") }
                matcher?.takeIf { it.isNotBlank() }?.let { append(" (when: $it)") }
            } else {
                append(" (")
                append(when (main) { "command" -> "runs \"$value\"" + arguments?.let { " with $it" }.orEmpty(); "url" -> "connects to $value"; else -> "declared" })
                append(")")
            }
            if (rest.isNotEmpty()) append("; " + rest.entries.joinToString("; ") { (key, v) -> "$key: $v" })
        }, MAX_RUNNER_CHARS * 2)
    }
}
