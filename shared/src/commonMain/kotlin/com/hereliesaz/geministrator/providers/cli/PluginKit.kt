package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.control.ControlRedaction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** One skill or agent a plugin offers, and whether the app will copy it. [why] is plain words when it will not. */
data class PluginItem(val kind: String, val name: String, val path: String, val content: String, val why: String?) { val copied: Boolean get() = why == null }

/** What was found in a plugin, in a shape the screen can say in plain words before anything is installed. */
data class PluginInspection(
    val name: String,
    val description: String,
    val items: List<PluginItem>,
    /** Hooks: each is a command the CLI would run on its own. Never installed. */
    val hooks: List<String>,
    /** MCP servers and other programs the plugin would start. Never installed. */
    val servers: List<String>,
    /** Anything else present that is not copied (scripts, executables, commands, themes). */
    val notCopied: List<String>,
) {
    val copiedItems: List<PluginItem> get() = items.filter { it.copied }

    /** The summary, one line each, in plain words. */
    fun lines(): List<String> = buildList {
        add("$name: $description".trim().trimEnd(':'))
        copiedItems.forEach { add("Will copy ${it.kind} \"${it.name}\" (${it.path})") }
        items.filterNot { it.copied }.forEach { add("Will NOT copy ${it.kind} \"${it.name}\": ${it.why}") }
        hooks.forEach { add("Hook, will NOT be installed (it would run a command by itself): $it") }
        servers.forEach { add("Program or server, will NOT be installed (it would start a program or reach a service): $it") }
        notCopied.forEach { add("Not copied: $it") }
        if (hooks.isEmpty() && servers.isEmpty()) add("It declares no hooks or servers.")
        add("Its text becomes instructions the agent follows, so read it as you would a program you are about to trust.")
    }
}

/**
 * Reads a plugin repository's text files (a Claude Code plugin in its standard layout, verified against code.claude.com/docs plugins reference:
 * `.claude-plugin/plugin.json`, `skills/<name>/SKILL.md`, `agents/<name>.md`, `commands/<name>.md`, `hooks/hooks.json`, `.mcp.json`) and says what it holds.
 * Pure: nothing is fetched, written or run here. Only skills and agents are ever copied, and only when they carry nothing that runs: a file whose
 * front matter sets hooks, MCP servers, pre-approved tools, a permission mode or a shell, or whose body uses command injection, is left out and
 * said so. The plugin's own path overrides are not followed: only the standard layout is read, and anything else is listed as not copied.
 */
object PluginKit {
    const val MAX_ITEMS = 40
    const val MAX_FILE_CHARS = 16_000
    private val deniedFrontMatter = setOf("hooks", "mcpservers", "allowed-tools", "allowedtools", "permissionmode", "shell", "context", "agent")
    private val injection = Regex("""(^|\n)\s*```!|!`""")

    /** [files]: repository path (relative to the plugin folder) -> text, for every text file the fetch kept; [otherPaths]: the other paths present. */
    fun inspect(files: Map<String, String>, otherPaths: List<String> = emptyList()): PluginInspection {
        val manifest = files[".claude-plugin/plugin.json"]?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        val name = (manifest?.get("name") as? JsonPrimitive)?.contentOrNull?.let { safeName(it) } ?: "plugin"
        val description = (manifest?.get("description") as? JsonPrimitive)?.contentOrNull.orEmpty().let { oneLine(it, 200) }
        val items = mutableListOf<PluginItem>()
        files.keys.sorted().forEach { path ->
            val skill = Regex("""skills/([^/]+)/SKILL\.md""").matchEntire(path)
            val agent = Regex("""agents/([^/]+)\.md""").matchEntire(path)
            val kind = when { skill != null -> "skill"; agent != null -> "agent"; else -> null } ?: return@forEach
            val raw = (skill ?: agent)!!.groupValues[1]
            val slug = RoleKit.slug(raw)
            if (items.size >= MAX_ITEMS) return@forEach
            val text = files.getValue(path)
            val why = refusal(text)
            items += PluginItem(kind, slug, path, ControlRedaction.scrub(text).take(MAX_FILE_CHARS), why)
        }
        val hooks = buildList {
            files["hooks/hooks.json"]?.let { addAll(hookLines(it)) }
            manifest?.get("hooks")?.let { addAll(inlineHookLines(it)) }
        }
        val servers = buildList {
            files[".mcp.json"]?.let { addAll(serverLines(it)) }
            manifest?.get("mcpServers")?.let { addAll(inlineServerLines(it)) }
            manifest?.get("lspServers")?.let { add("language servers declared in plugin.json") }
        }
        val notCopied = buildList {
            files.keys.filter { it.startsWith("commands/") }.sorted().forEach { add("$it (commands are not copied in this version)") }
            (files.keys + otherPaths).filter { it.startsWith("bin/") || it.startsWith("scripts/") || it.startsWith("monitors/") || it.endsWith(".sh") || it.startsWith("workflows/") }.distinct().sorted().take(20)
                .forEach { add("$it (a program or script; never installed or run)") }
            manifest?.keys?.filter { it in setOf("skills", "agents", "commands", "outputStyles") }?.forEach { add("path overrides in plugin.json for \"$it\" are not followed; only the standard folders are read") }
        }
        return PluginInspection(name, description, items, hooks, servers, notCopied)
    }

    /** Why a skill or agent file is not copied, or null when it carries nothing that runs. */
    internal fun refusal(text: String): String? {
        if (text.length > MAX_FILE_CHARS) return "it is longer than $MAX_FILE_CHARS characters"
        val lines = text.lines()
        if (lines.firstOrNull()?.trim() == "---") {
            val end = lines.drop(1).indexOfFirst { it.trim() == "---" }
            if (end >= 0) {
                lines.subList(1, end + 1).forEach { line ->
                    val key = line.substringBefore(':', "").trim().lowercase()
                    if (!line.startsWith(" ") && key in deniedFrontMatter) return "its front matter sets \"$key\", which can run commands or widen what the agent may do"
                }
            }
        }
        if (injection.containsMatchIn(text)) return "it uses command injection (an exclamation mark before a backtick), which runs a command when the skill loads"
        return null
    }

    /** The target files for a plugin's copied skills and agents, as [KitFile]s under Claude Code's own folders, all named `aive-plug-<plugin>-<item>`. */
    fun claudeFiles(inspection: PluginInspection): List<KitFile> {
        val plugin = RoleKit.slug(inspection.name).take(20)
        return inspection.copiedItems.map { item ->
            val id = "aive-plug-$plugin-${item.name}".take(64).trimEnd('-')
            val body = item.content.trimEnd() + "\n"
            if (item.kind == "skill") KitFile(".claude/skills/$id/SKILL.md", body, KitFileKind.Whole)
            else KitFile(".claude/agents/$id.md", body, KitFileKind.Whole)
        }
    }

    /** The slug a plugin's manifest entries are filed under. */
    fun slugOf(inspection: PluginInspection): String = "plug-" + RoleKit.slug(inspection.name).take(30)

    private fun safeName(text: String) = oneLine(text, 60).ifBlank { "plugin" }
    private fun oneLine(text: String, max: Int) = ControlRedaction.scrub(text).replace(Regex("\\s+"), " ").trim().take(max)

    private fun hookLines(json: String): List<String> = runCatching { inlineHookLines(Json.parseToJsonElement(json).jsonObject["hooks"] ?: JsonObject(emptyMap())) }.getOrDefault(listOf("hooks/hooks.json that could not be read"))

    private fun inlineHookLines(element: JsonElement): List<String> = when (element) {
        is JsonObject -> element.flatMap { (event, matchers) -> collectCommands(matchers).map { "$event: ${oneLine(it, 160)}" }.ifEmpty { listOf("$event: (declared)") } }
        is JsonArray -> element.flatMap { inlineHookLines(it) }
        is JsonPrimitive -> listOf("hooks file ${oneLine(element.content, 100)}")
        else -> emptyList()
    }

    private fun collectCommands(element: JsonElement): List<String> = when (element) {
        is JsonObject -> element.flatMap { (k, v) -> if (k == "command" && v is JsonPrimitive) listOf(v.content) else collectCommands(v) }
        is JsonArray -> element.flatMap { collectCommands(it) }
        else -> emptyList()
    }

    private fun serverLines(json: String): List<String> = runCatching {
        val root = Json.parseToJsonElement(json).jsonObject
        inlineServerLines(root["mcpServers"] ?: root)
    }.getOrDefault(listOf(".mcp.json that could not be read"))

    private fun inlineServerLines(element: JsonElement): List<String> = when (element) {
        is JsonObject -> element.map { (name, cfg) ->
            val o = cfg as? JsonObject
            val how = (o?.get("command") as? JsonPrimitive)?.content?.let { "runs \"${oneLine(it, 80)}\"" } ?: (o?.get("url") as? JsonPrimitive)?.content?.let { "connects to ${oneLine(it, 100)}" } ?: "declared"
            "${oneLine(name, 40)} ($how)"
        }
        is JsonPrimitive -> listOf("MCP file ${oneLine(element.content, 100)}")
        is JsonArray -> element.flatMap { inlineServerLines(it) }
        else -> emptyList()
    }
}
