package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.control.ControlRedaction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * One skill, agent or command a plugin offers, and whether the app will copy it. [why] is plain words when it will not; [clis] are the agents it is
 * copied for. [files] are the other files of a skill's own folder, which are copied beside it; [needsOwn] is whether it reaches the plugin's own
 * files too ([PluginOwnFiles]).
 */
data class PluginItem(
    val kind: String, val name: String, val path: String, val content: String, val why: String?, val clis: Set<String> = emptySet(),
    val files: Map<String, PluginFile> = emptyMap(), val needsOwn: Boolean = false,
) {
    val copied: Boolean get() = why == null
}

enum class PluginRunnerKind { Hook, Server }

/**
 * One hook or MCP server a plugin declares for one agent ([cli]): something that would start a program or reach a service by itself. [line] says
 * all of it. It is installed only when the person approves this one; [why] is plain words when it cannot be, whatever they answer. [name] is the
 * hook's event or the server's name, [matcher] the hook's own matcher, [payload] what is written. [needsOwn] is whether the plugin's own files come
 * with it. [id] is made from all of that, and [payload] names those files by their digest, so an approval is for exactly this and nothing later.
 */
data class PluginRunner(
    val id: String, val cli: String, val kind: PluginRunnerKind, val name: String, val matcher: String?, val payload: JsonObject, val line: String, val why: String?,
    val needsOwn: Boolean = false,
) {
    val approvable: Boolean get() = why == null

    /** [line] with the agent it is for, as the person is asked about it. */
    val asked: String get() = "${cliName(cli)}: $line" + if (needsOwn) "; brings the plugin's own files, listed above" else ""
}

private fun cliName(id: String): String = CliAgentSpecs.all.firstOrNull { it.id == id }?.displayName ?: id

/** What was found in a plugin, in a shape the screen can say in plain words before anything is installed. */
data class PluginInspection(
    val name: String,
    val description: String,
    /** The agents this plugin is written for, by provider id: the ones whose own manifest it carries. */
    val clis: Set<String>,
    val items: List<PluginItem>,
    /** Hooks and servers. None is installed unless it is approved by itself. */
    val runners: List<PluginRunner>,
    /** Anything else present that is not copied. */
    val notCopied: List<String>,
    /** The files that come with whatever reaches them through the plugin's own folder. */
    val own: PluginOwnFiles,
    /** Where a path under the user's home folder is, as the agents see it. */
    val placed: (String) -> String,
) {
    val copiedItems: List<PluginItem> get() = items.filter { it.copied }

    /** The summary, one line each, in plain words. */
    fun lines(): List<String> = buildList {
        add("$name: $description".trim().trimEnd(':'))
        add("Written for ${clis.joinToString(", ", transform = ::cliName)}")
        if (copiedItems.any { it.needsOwn } || runners.any { it.needsOwn && it.approvable }) {
            add("The plugin's own files, copied only with what is said below to bring them (${own.files.size}): ${own.files.keys.sorted().joinToString(", ")}")
        }
        copiedItems.forEach {
            add(
                "Will copy ${it.kind} \"${it.name}\" (${it.path})" + (if (it.clis == clis) "" else ", for ${it.clis.joinToString(", ", transform = ::cliName)} only") +
                    (if (it.files.isEmpty()) "" else ", with ${it.files.keys.sorted().joinToString(", ")}") + if (it.needsOwn) "; brings the plugin's own files" else "",
            )
        }
        items.filterNot { it.copied }.forEach { add("Will NOT copy ${it.kind} \"${it.name}\": ${it.why}") }
        runners.forEach { runner ->
            val what = if (runner.kind == PluginRunnerKind.Hook) "Hook for ${cliName(runner.cli)} (it acts by itself)" else "Server for ${cliName(runner.cli)} (it starts a program or reaches a service)"
            add(if (runner.approvable) "$what, installed only if you approve it: ${runner.line}" + (if (runner.needsOwn) "; brings the plugin's own files" else "") else "$what, will NOT be installed, because ${runner.why}: ${runner.line}")
        }
        if (runners.any { it.approvable && it.cli == PluginKit.CODEX && it.kind == PluginRunnerKind.Hook }) add("Codex holds a new hook back until you also trust it in Codex itself, with /hooks.")
        notCopied.forEach { add("Not copied: $it") }
        if (runners.isEmpty()) add("It declares no hooks or servers.")
        if (copiedItems.any { it.needsOwn || it.files.isNotEmpty() }) add("A script that comes with a skill does nothing by itself; the agent may start it when it follows the skill.")
        add("Its text becomes instructions the agent follows, so read it as you would a program you are about to trust.")
    }
}

/**
 * Reads a plugin repository's files and says what they hold. Pure: nothing is fetched, written or run here. The layouts are the ones the
 * vendors document: Claude Code (`.claude-plugin/plugin.json`, `skills/`, `agents/`, `commands/<name>.md`, `hooks/hooks.json`, `.mcp.json`), Gemini
 * CLI extensions (`gemini-extension.json`, `skills/`, `agents/`, `commands/<name>.toml`, `hooks/hooks.json`), Codex plugins
 * (`.codex-plugin/plugin.json`, `skills/`, `commands/`, `hooks/hooks.json`, `.mcp.json`) and GitHub Copilot CLI plugins (`.plugin/`,
 * `.github/plugin/`, `skills/`, `agents/`, `commands/`, `hooks.json`, `.mcp.json`). A `plugin.json` at the top is the portable form Codex and
 * Copilot share, with its servers in `mcp.json` and Copilot's own parts under `com.github.copilot/`.
 *
 * Skills, agents and commands are copied only when they carry nothing that runs: a file whose front matter sets hooks, MCP servers, pre-approved
 * tools, a permission mode or a shell, or whose body runs a command when it loads, is left out and said so. A hook or an MCP server is installed
 * only when the person approves that one ([runnerFiles]). The plugin's own path overrides are not followed.
 *
 * Scripts and other files come only with a piece that uses them: a skill's own folder beside the skill, and the plugin's own files ([PluginOwnFiles])
 * with whatever names them through the plugin's folder, which is written out as the place they are copied to.
 */
object PluginKit {
    const val MAX_ITEMS = 40
    const val MAX_FILE_CHARS = 16_000
    private const val MAX_RUNNERS = 40
    private const val MAX_LISTED = 20
    private const val MAX_RUNNER_CHARS = 1_000
    internal const val CLAUDE = "cli-claude"
    internal const val GEMINI = "cli-gemini"
    internal const val CODEX = "cli-codex"
    internal const val COPILOT = "cli-copilot"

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
    private val pluginVariables = listOf("PLUGIN_ROOT", "PLUGIN_DATA", "user_config.", "extensionPath", "workspacePath", "\${/}")

    /**
     * The hook events each vendor documents. An unknown one is not written: it would do nothing at best. Claude Code's are not listed, because its
     * hooks go in a plugin folder of the app's own, where one it does not know harms nothing.
     */
    private val hookEvents: Map<String, Set<String>> = mapOf(
        CODEX to setOf(
            "PreToolUse", "PermissionRequest", "PostToolUse", "PreCompact", "PostCompact", "SessionStart", "SessionEnd", "UserPromptSubmit",
            "SubagentStart", "SubagentStop", "Stop", "Interrupt",
        ),
        GEMINI to setOf(
            "SessionStart", "SessionEnd", "BeforeAgent", "AfterAgent", "BeforeModel", "AfterModel", "BeforeToolSelection", "BeforeTool", "AfterTool",
            "PreCompress", "Notification",
        ),
        COPILOT to setOf(
            "sessionStart", "SessionStart", "sessionEnd", "SessionEnd", "userPromptSubmitted", "UserPromptSubmit", "userPromptTransformed",
            "preToolUse", "PreToolUse", "postToolUse", "PostToolUse", "postToolUseFailure", "PostToolUseFailure", "agentStop", "Stop", "subagentStart",
            "subagentStop", "SubagentStop", "errorOccurred", "ErrorOccurred", "preCompact", "PreCompact", "permissionRequest", "PermissionRequest", "notification",
        ),
    )
    private val codexHookKeys = setOf("type", "command", "commandWindows", "timeout", "statusMessage", "async")
    private val geminiHookKeys = setOf("type", "command", "name", "timeout", "description")
    private val geminiServerKeys = setOf("command", "args", "env", "cwd", "url", "httpUrl", "headers", "timeout", "description", "includeTools", "excludeTools")

    /** What a Codex server's settings may hold, by the shape Codex reads: its own names, after [forCodex] renamed a plugin's `headers`. */
    private val codexTexts = setOf("command", "cwd", "url", "bearer_token_env_var")
    private val codexLists = setOf("args", "env_vars", "enabled_tools", "disabled_tools")
    private val codexMaps = setOf("env", "http_headers", "env_http_headers")
    private val codexNumbers = setOf("startup_timeout_sec", "tool_timeout_sec")

    /** What a command's text may hold that only the CLI's own command reader fills in; Codex leaves out a plugin's command for the same reasons. */
    private val placeholders = Regex("""\${'$'}ARGUMENTS|\$[0-9]|\{\{[\s\S]*\}\}|(^|\s)@\S""")
    private val json = Json { prettyPrint = true }
    private val absolute = Regex("""^(/|[A-Za-z]:[/\\])""")
    private const val PLUGIN_FOLDER = "\${PLUGIN_ROOT}"

    private val skillPath = Regex("""skills/([^/]+)/SKILL\.md""")
    private val agentPath = Regex("""(?:com\.github\.copilot/)?agents/([^/]+?)(?:\.agent)?\.md""")
    private val commandPath = Regex("""(?:com\.github\.copilot/)?commands/([^/]+)\.md""")
    private val commandTomlPath = Regex("""commands/(.+)\.toml""")

    /** A manifest that was found: where, for which agents, and what it says (null when it could not be read). */
    private class Declared(val path: String, val clis: Set<String>, val manifest: JsonObject?)

    /**
     * [tree]: the plugin's folder at one commit. [terminal]: whether the person can open the agents themselves, which Codex needs before it runs a
     * new hook; not so on a phone. [placed]: a path under the user's home folder as the agents see it.
     */
    fun inspect(tree: PluginTree, terminal: Boolean = true, placed: (String) -> String): PluginInspection {
        val files = tree.files.filterKeys(::isKitText).mapValues { it.value.text() }
        val present = manifests.filter { (path, _) -> path in files }
        // With no manifest at all the folder is read in Claude Code's layout, whose manifest is optional.
        val clis = present.flatMap { it.second }.toSet().ifEmpty { setOf(CLAUDE) }
        val declared = present.map { (path, ids) -> Declared(path, ids, objectIn(files.getValue(path))) }
        val first = declared.firstNotNullOfOrNull { it.manifest }
        val name = (first?.get("name") as? JsonPrimitive)?.contentOrNull?.let { safeName(it) } ?: "plugin"
        val description = (first?.get("description") as? JsonPrimitive)?.contentOrNull.orEmpty().let { oneLine(it, 200) }

        val own = PluginOwnFiles(tree, folderOf(name))

        val found = files.keys.sorted().mapNotNull { path -> itemAt(path)?.let { (kind, raw) -> Triple(kind, RoleKit.slug(raw), path) } }
            .sortedBy { listOf("skill", "agent", "command").indexOf(it.first) }
        val taken = mutableSetOf<String>()
        val skipped = mutableListOf<String>()
        val items = found.take(MAX_ITEMS).map { (kind, slug, path) ->
            val given = files.getValue(path)
            val text = if (kind == "skill") own.fromPlugin(path, given) else given
            val needsOwn = !path.endsWith(".toml") && own.neededBy(text)
            val beside = if (kind == "skill") besides(own, path.substringBeforeLast('/') + "/") else emptyMap<String, Pair<PluginFile?, String?>>()
            val without = beside.mapNotNull { (rest, file) -> file.second?.let { rest to it } }.toMap()
            val probe = PluginItem(kind, slug, path, text, null)
            val byCli = clis.filterNot { it == GEMINI && needsOwn }.mapNotNull { cli -> place(cli, probe, "x-$slug", project = false)?.let { cli to it } }.toMap()
            val places = byCli.values.toSet()
            val why = when {
                places.isEmpty() && kind == "command" && placeholders.containsMatchIn(text) -> "it takes words or files typed after it, which a skill has no documented place for"
                places.isEmpty() && kind == "command" && typedOnly(text) -> "it may be used only when you type it, and Codex has no documented way to keep to that"
                places.isEmpty() && needsOwn && GEMINI in clis -> "it reads files outside its own folder, which Gemini CLI does not let it do"
                places.isEmpty() -> "none of the agents this plugin is written for has a verified place for it"
                path.endsWith(".toml") -> tomlRefusal(given)
                else -> refusal(given) ?: own.problem(text)
                    ?: without.entries.firstOrNull { (rest, _) -> Regex("(?<![\\w-])" + Regex.escape(rest) + "(?![\\w-])").containsMatchIn(given) }?.let { (rest, problem) -> "it names $rest, which is not copied: $problem" }
            } ?: if (places.any { it in taken }) "a skill of the same name takes its place" else null
            if (why == null) {
                taken += places
                without.filterKeys { path.substringBeforeLast('/') + "/" + it !in own.leftOut }.forEach { (rest, problem) -> skipped += "${path.substringBeforeLast('/')}/$rest ($problem)" }
            }
            PluginItem(kind, slug, path, ControlRedaction.scrub(text), why, byCli.keys, beside.mapNotNull { (rest, file) -> file.first?.let { rest to it } }.toMap(), needsOwn)
        }

        val runners = mutableListOf<PluginRunner>()
        val readFiles = mutableSetOf<String>()
        clis.forEach { cli ->
            val mine = declared.filter { cli in it.clis }
            listOf(PluginRunnerKind.Hook, PluginRunnerKind.Server).forEach { kind ->
                val said = mine.mapNotNull { declaredRunners(cli, kind, it) }
                val standard = standardFiles(cli, kind, mine)
                val (named, inline) = said.partition { it is JsonPrimitive && it.content.removePrefix("./") in standard }
                // For Codex, what the manifest says takes the place of the standard file; for the others both count.
                val paths = if (cli == CODEX && said.isNotEmpty()) named.map { (it as JsonPrimitive).content.removePrefix("./") } else standard
                paths.filter { it in files }.forEach { path ->
                    readFiles += path
                    val root = objectIn(files.getValue(path))
                    val listed = if (kind == PluginRunnerKind.Hook) root?.get("hooks") as? JsonObject else root?.let { it["mcpServers"] ?: it }
                    when {
                        listed == null -> runners.unreadable(cli, kind, path)
                        kind == PluginRunnerKind.Hook -> runners.hooks(cli, listed, terminal, own, placed)
                        else -> runners.servers(cli, listed, own, placed, portable = path == "mcp.json")
                    }
                }
                inline.forEach { if (kind == PluginRunnerKind.Hook) runners.hooks(cli, it, terminal, own, placed) else runners.servers(cli, it, own, placed) }
            }
        }

        val read = found.map { it.third }.toSet()
        val notCopied = buildList {
            if (found.size > MAX_ITEMS) add("${found.size - MAX_ITEMS} more skills, agents and commands (only the first $MAX_ITEMS are read)")
            files.keys.filter { it.startsWith("commands/") && it !in read }.sorted().forEach { add("$it (not a command file The Aive can read)") }
            RUNNER_FILES.filter { it in files && it !in readFiles }.forEach { add("$it (hooks or servers, in a place none of the agents this plugin is written for reads)") }
            if (GEMINI in clis && "GEMINI.md" in files) add("GEMINI.md (an extension's own notes, which Gemini CLI reads only from an extension it installed itself)")
            declared.forEach { if (it.manifest?.get("lspServers") != null) add("language servers declared in the manifest (a program; never installed)") }
            val left = own.leftOut.entries.sortedBy { it.key }.map { (path, why) -> "$path ($why)" } + skipped
            left.take(MAX_LISTED).forEach(::add)
            if (left.size > MAX_LISTED) add("${left.size - MAX_LISTED} more files that cannot be copied")
            if (items.none { it.copied && it.needsOwn } && runners.none { it.approvable && it.needsOwn }) {
                val beside = items.filter { it.copied }.flatMap { item -> item.files.keys.map { item.path.substringBeforeLast('/') + "/" + it } }.toSet()
                own.files.keys.filter { path ->
                    path !in beside && (listOf("bin/", "scripts/", "monitors/", "workflows/", "policies/", "themes/").any(path::startsWith) || path.endsWith(".sh"))
                }.sorted().take(MAX_LISTED).forEach { add("$it (nothing that is copied uses it)") }
            }
            declared.flatMap { it.manifest?.keys.orEmpty() }.filter { it in setOf("skills", "agents", "commands", "outputStyles") }.distinct()
                .forEach { add("path overrides in the manifest for \"$it\" are not followed; only the standard folders are read") }
        }
        return PluginInspection(name, description, clis, items, runners.take(MAX_RUNNERS), notCopied, own, placed)
    }

    /**
     * The other files in a skill's own folder [root], by their path in it: each with its content, or with why it may not go into a folder the agents
     * search. There Claude Code would take a manifest for a plugin with hooks, Codex a second `SKILL.md` for a skill, and Codex reads the servers
     * a skill asks for from `agents/openai.yaml`.
     */
    private fun besides(own: PluginOwnFiles, root: String): Map<String, Pair<PluginFile?, String?>> {
        fun rest(path: String) = path.removePrefix(root).takeIf { path.startsWith(root) && it != "SKILL.md" }
        val copied = own.files.entries.mapNotNull { (path, file) ->
            val name = rest(path) ?: return@mapNotNull null
            val why = when {
                name.split('/').any { it.startsWith(".") } -> "an agent may load a hidden file or folder by itself"
                name.substringAfterLast('/').equals("SKILL.md", ignoreCase = true) -> "it is another skill inside this one"
                name.lowercase() in setOf("agents/openai.yaml", "agents/openai.yml") -> "it can ask Codex for servers"
                else -> null
            }
            name to Pair(if (why == null) file else null, why)
        }
        return copied.toMap() + own.leftOut.entries.mapNotNull { (path, why) -> rest(path)?.let { it to Pair<PluginFile?, String?>(null, why) } }
    }

    private val RUNNER_FILES = listOf("hooks/hooks.json", "hooks.json", "com.github.copilot/hooks/hooks.json", ".mcp.json", "mcp.json", ".github/mcp.json")

    private fun objectIn(text: String): JsonObject? = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()

    /** Where [cli] looks for a plugin's hooks or servers when its manifest names no other place. Gemini CLI has its servers in the manifest alone. */
    private fun standardFiles(cli: String, kind: PluginRunnerKind, own: List<Declared>): List<String> {
        val hook = kind == PluginRunnerKind.Hook
        val portable = own.any { it.path == "plugin.json" && "agent-plugins.org" in (it.manifest?.get("\$schema") as? JsonPrimitive)?.contentOrNull.orEmpty() }
        return when (cli) {
            GEMINI -> if (hook) listOf("hooks/hooks.json") else emptyList()
            CODEX -> if (hook) listOf("hooks/hooks.json") else own.map { if (it.path == "plugin.json") "mcp.json" else ".mcp.json" }
            COPILOT -> when {
                portable -> listOf(if (hook) "com.github.copilot/hooks/hooks.json" else "mcp.json")
                hook -> listOf("hooks.json", "hooks/hooks.json")
                else -> listOf(".mcp.json", ".github/mcp.json")
            }
            else -> listOf(if (hook) "hooks/hooks.json" else ".mcp.json")
        }
    }

    /** What a manifest itself says about hooks or servers for [cli]. */
    private fun declaredRunners(cli: String, kind: PluginRunnerKind, from: Declared): JsonElement? {
        val manifest = from.manifest ?: return null
        if (kind == PluginRunnerKind.Server) return manifest["mcpServers"]
        return when {
            cli == GEMINI -> null
            cli == CODEX && from.path == "plugin.json" -> ((manifest["extensions"] as? JsonObject)?.get("com.openai") as? JsonObject)?.get("hooks")
            else -> manifest["hooks"]
        }
    }

    private fun itemAt(path: String): Pair<String, String>? =
        skillPath.matchEntire(path)?.let { "skill" to it.groupValues[1] }
            ?: agentPath.matchEntire(path)?.let { "agent" to it.groupValues[1] }
            ?: commandPath.matchEntire(path)?.let { "command" to it.groupValues[1] }
            ?: commandTomlPath.matchEntire(path)?.let { "command" to it.groupValues[1] }

    /**
     * Where [cli] reads [item] from, under the user's home folder or, with [project], under the project; null where no place was verified. A
     * command is written as a skill, whose folder's name is what is typed: Claude Code made skills of its commands, Codex turns a plugin's commands
     * into skills when it installs it, and Copilot documents commands as a shorter way to write a skill. One that takes words typed after it has no
     * place for Codex or Copilot, whose documentation says nothing of filling them in; Codex leaves such a command out too.
     */
    private fun place(cli: String, item: PluginItem, id: String, project: Boolean): String? {
        val toml = item.path.endsWith(".toml")
        if (item.path.startsWith("com.github.copilot/") && cli != COPILOT) return null
        val asSkill = item.kind == "skill" || (item.kind == "command" && !toml && !placeholders.containsMatchIn(item.content))
        return when (cli) {
            CLAUDE -> when { toml -> null; item.kind == "agent" -> ".claude/agents/$id.md"; else -> ".claude/skills/$id/SKILL.md" }
            GEMINI -> when {
                item.kind == "skill" -> ".gemini/skills/$id/SKILL.md"
                item.kind == "agent" -> ".gemini/agents/$id.md"
                toml -> ".gemini/commands/$id.toml"
                else -> null
            }
            CODEX -> if (asSkill && !(item.kind == "command" && typedOnly(item.content))) ".agents/skills/$id/SKILL.md" else null
            COPILOT -> {
                val root = if (project) ".github" else ".copilot"
                when { asSkill -> "$root/skills/$id/SKILL.md"; item.kind == "agent" -> "$root/agents/$id.agent.md"; else -> null }
            }
            else -> null
        }
    }

    /** The front matter's lines, and the text after it. */
    private fun parted(text: String): Pair<List<String>, String> {
        val lines = text.lines()
        val end = if (lines.first().trim() == "---") lines.drop(1).indexOfFirst { it.trim() == "---" } else -1
        return if (end < 0) emptyList<String>() to text else lines.subList(1, end + 1) to lines.drop(end + 2).joinToString("\n")
    }

    private fun setting(front: List<String>, key: String): String? =
        front.firstOrNull { it.substringBefore(':', "") == key }?.substringAfter(':')?.trim()?.trim('"', '\'')?.takeIf { it.isNotBlank() }

    /** Whether a command says that only the person may start it. */
    private fun typedOnly(text: String): Boolean = setting(parted(text).first, "disable-model-invocation").equals("true", ignoreCase = true)

    /** A command as the skill Codex and Copilot read: `name` and `description`, which both require, and the command's own text. */
    private fun commandAsSkill(item: PluginItem, id: String, plugin: String): String {
        val (front, body) = parted(item.content)
        val description = setting(front, "description")?.takeUnless { it in setOf(">", "|", ">-", "|-") } ?: "The ${item.name} command of the $plugin plugin."
        return buildString {
            append("---\nname: ").append(id).append("\ndescription: ").append(JsonPrimitive(oneLine(description, 400))).append('\n')
            if (typedOnly(item.content)) append("disable-model-invocation: true\n")
            append("---\n\n").append(body.trim())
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
        val folder = folderOf(inspection.name)
        fun placed(path: String): String = if (project) path else inspection.placed(path)
        return inspection.copiedItems.filter { cli in it.clis }.flatMap { item ->
            val id = "$folder-${item.name}".take(64).trimEnd('-')
            // Copilot reads the folder Codex does too: a plugin for both has each skill written once.
            val reader = if (cli == COPILOT && item.kind != "agent" && CODEX in item.clis) CODEX else cli
            val content = if (item.kind == "command" && (cli == CODEX || cli == COPILOT)) commandAsSkill(item, id, inspection.name) else item.content
            val path = place(reader, item, id, project) ?: return@flatMap emptyList()
            val home = path.substringBeforeLast('/')
            val rooted = if (item.needsOwn) inspection.own.resolved(content, placed(inspection.own.path(reader))) else content
            // Claude Code fills this one in for any skill; no other agent documents it.
            val text = if (reader == CLAUDE) rooted else rooted.replace("\${CLAUDE_SKILL_DIR}", placed(home))
            listOf(KitFile(path, text.trimEnd() + "\n", KitFileKind.Whole)) + item.files.map { (rest, file) -> KitFile("$home/$rest", "", KitFileKind.Whole, file) } +
                (if (item.needsOwn) inspection.own.kitFiles(reader) else emptyList<KitFile>())
        }.distinctBy { it.relativePath }
    }

    /**
     * What installs the [approved] hooks and servers (by id) of [cli]. Claude Code loads a small plugin of the app's own as it stands, and Copilot
     * CLI any hooks file in its hooks folder, so those are files of the app's own. The others are kept in one settings file the person has too, so
     * they are pieces put into it ([KitPieces]), each server under a name of the app's own. The plugin's own files come with one that names them.
     */
    fun runnerFiles(inspection: PluginInspection, cli: String, approved: Set<String>): List<KitFile> {
        val chosen = inspection.runners.filter { it.cli == cli && it.id in approved && it.approvable }
        val hooks = chosen.filter { it.kind == PluginRunnerKind.Hook }
        val servers = chosen.filter { it.kind == PluginRunnerKind.Server }
        val folder = folderOf(inspection.name)
        val own = if (chosen.any { it.needsOwn }) inspection.own.kitFiles(cli) else emptyList<KitFile>()
        fun text(content: JsonObject) = json.encodeToString(JsonObject.serializer(), content) + "\n"
        fun named() = servers.map { "$folder-${serverName(cli, it.name)}" to it.payload }
        val serverPiece = buildJsonObject { put("mcpServers", JsonObject(named().toMap())) }
        val declared: List<KitFile> = when (cli) {
            CLAUDE -> buildList {
                if (chosen.isEmpty()) return@buildList
                val root = ".claude/skills/$folder"
                add(KitFile("$root/.claude-plugin/plugin.json", text(buildJsonObject {
                    put("name", folder)
                    put("description", "The hooks and servers of ${inspection.name} that were approved in The Aive.")
                    put("version", "1.0.0")
                }), KitFileKind.Whole))
                if (hooks.isNotEmpty()) add(KitFile("$root/hooks/hooks.json", text(buildJsonObject { put("hooks", grouped(hooks)) }), KitFileKind.Whole))
                if (servers.isNotEmpty()) add(KitFile("$root/.mcp.json", text(buildJsonObject { put("mcpServers", JsonObject(servers.associate { it.name to it.payload })) }), KitFileKind.Whole))
            }
            COPILOT -> buildList {
                if (hooks.isNotEmpty()) add(KitFile(".copilot/hooks/$folder.json", text(buildJsonObject {
                    put("version", 1)
                    put("hooks", byEvent(hooks) { hook -> JsonObject(hook.matcher?.let { mapOf("matcher" to JsonPrimitive(it)) }.orEmpty() + hook.payload) })
                }), KitFileKind.Whole))
                if (servers.isNotEmpty()) add(KitFile(".copilot/mcp-config.json", text(serverPiece), KitFileKind.JsonPiece))
            }
            GEMINI -> if (chosen.isEmpty()) emptyList() else listOf(KitFile(".gemini/settings.json", text(buildJsonObject {
                if (hooks.isNotEmpty()) put("hooks", grouped(hooks))
                if (servers.isNotEmpty()) serverPiece.forEach { (key, value) -> put(key, value) }
            }), KitFileKind.JsonPiece))
            CODEX -> buildList {
                if (hooks.isNotEmpty()) add(KitFile(".codex/hooks.json", text(buildJsonObject { put("hooks", grouped(hooks)) }), KitFileKind.JsonPiece))
                if (servers.isNotEmpty()) add(KitFile(".codex/config.toml", named().joinToString("") { (name, payload) -> KitPieces.tomlTable("mcp_servers.$name", payload) }, KitFileKind.TomlPiece))
            }
            else -> emptyList()
        }
        return own + declared
    }

    private fun byEvent(hooks: List<PluginRunner>, entry: (PluginRunner) -> JsonObject): JsonObject =
        JsonObject(hooks.groupBy { it.name }.mapValues { (_, list) -> JsonArray(list.map(entry)) })

    /** The form Claude Code, Codex and Gemini CLI share: by event, then a matcher with the hooks it starts. */
    private fun grouped(hooks: List<PluginRunner>): JsonObject = byEvent(hooks) { hook ->
        buildJsonObject {
            hook.matcher?.let { put("matcher", it) }
            put("hooks", JsonArray(listOf(hook.payload)))
        }
    }

    /** What a server is called where it is written: its own name in Claude Code's plugin, else a short one safe in every settings file. */
    private fun serverName(cli: String, name: String): String = if (cli == CLAUDE) name else RoleKit.slug(name).take(24).trimEnd('-')

    /** The slug a plugin's manifest entries are filed under. */
    fun slugOf(inspection: PluginInspection): String = "plug-" + RoleKit.slug(inspection.name).take(30)

    private fun folderOf(name: String) = "aive-plug-" + RoleKit.slug(name).take(20).trimEnd('-')

    private fun safeName(text: String) = oneLine(text, 60).ifBlank { "plugin" }
    private fun oneLine(text: String, max: Int) = ControlRedaction.scrub(text).replace(Regex("\\s+"), " ").trim().take(max)

    private fun MutableList<PluginRunner>.unreadable(cli: String, kind: PluginRunnerKind, path: String, why: String = "the file could not be read") =
        add(PluginRunner("${kind.name.lowercase()}-unread-$size", cli, kind, path, null, JsonObject(emptyMap()), path, why))

    private fun MutableList<PluginRunner>.hooks(cli: String, element: JsonElement, terminal: Boolean, own: PluginOwnFiles, placed: (String) -> String) {
        when (element) {
            is JsonObject -> ((element["hooks"] as? JsonObject) ?: element).forEach { (event, groups) ->
                (groups as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty().forEach { group ->
                    val matcher = (group["matcher"] as? JsonPrimitive)?.contentOrNull
                    if (cli == COPILOT) {
                        // Copilot's own form has each hook beside its matcher, with no list inside.
                        declare(cli, PluginRunnerKind.Hook, event, matcher, JsonObject(group - "matcher"), terminal, own, placed, if ("hooks" in group) "it is written in a form GitHub does not document for Copilot CLI" else null)
                    } else (group["hooks"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty().forEach { hook ->
                        // Anything else said beside the matcher narrows when the hook runs, and it would be lost.
                        declare(cli, PluginRunnerKind.Hook, event, matcher, hook, terminal, own, placed, lost(group.keys - setOf("matcher", "hooks")))
                    }
                }
            }
            is JsonArray -> element.forEach { hooks(cli, it, terminal, own, placed) }
            is JsonPrimitive -> unreadable(cli, PluginRunnerKind.Hook, "the file ${oneLine(element.content, 100)}", "only the standard place is read")
        }
    }

    private fun MutableList<PluginRunner>.servers(cli: String, element: JsonElement, own: PluginOwnFiles, placed: (String) -> String, portable: Boolean = false) {
        when (element) {
            is JsonObject -> element.forEach { (name, config) ->
                val given = config as? JsonObject ?: JsonObject(emptyMap())
                declare(cli, PluginRunnerKind.Server, name, null, when (cli) { CODEX -> forCodex(given, portable); COPILOT -> forCopilot(given); else -> given }, true, own, placed, null)
            }
            is JsonArray -> element.forEach { servers(cli, it, own, placed, portable) }
            is JsonPrimitive -> unreadable(cli, PluginRunnerKind.Server, "the file ${oneLine(element.content, 100)}", "only the standard place is read")
        }
    }

    private fun lost(keys: Set<String>): String? = keys.firstOrNull()?.let { "it sets \"${oneLine(it, 40)}\", which The Aive does not carry over" }

    private fun word(payload: JsonObject, key: String): String? = (payload[key] as? JsonPrimitive)?.contentOrNull

    /**
     * A plugin's server in Codex's own settings: the kind of connection is told by `command` or `url`, and headers are `http_headers`. Codex starts it
     * in the folder it names under the plugin's, and one of a [portable] plugin that names none in the plugin's own (codex-rs/codex-mcp,
     * `plugin_config.rs` and `agent_plugin_config.rs`); its own settings have no such folder, so it is said here.
     */
    private fun forCodex(given: JsonObject, portable: Boolean): JsonObject {
        val command = word(given, "command")
        val words = listOf(command) + (given["args"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.contentOrNull }
        val folder = word(given, "cwd") ?: if (portable && words.any { it?.startsWith("./") == true }) "." else null
        val plain = given.filterNot { (key, _) -> key == "type" && word(given, "type") in setOf("stdio", "http", "streamable-http") }
            .mapKeys { (key, _) -> if (key == "headers") "http_headers" else key }
        if (command == null || folder == null || absolute.containsMatchIn(folder) || folder.startsWith("\$")) return JsonObject(plain)
        val inPlugin = if (command.startsWith("./")) mapOf("command" to JsonPrimitive("$PLUGIN_FOLDER/$folder/$command")) else emptyMap<String, JsonPrimitive>()
        return JsonObject(plain + ("cwd" to JsonPrimitive("$PLUGIN_FOLDER/$folder")) + inPlugin)
    }

    /** A plugin's server as Copilot's own settings file needs it: which tools, and for an address the kind of connection, must be said. */
    private fun forCopilot(given: JsonObject): JsonObject = if (given.isEmpty()) given else buildJsonObject {
        if ("type" !in given && "url" in given) put("type", "http")
        given.forEach { (key, value) -> put(key, value) }
        if ("url" !in given && "args" !in given) put("args", JsonArray(emptyList()))
        if ("tools" !in given) put("tools", JsonArray(listOf(JsonPrimitive("*"))))
    }

    /** Why [cli]'s own settings cannot hold this hook or server as it is declared, or null. Claude Code reads a plugin's own form as it stands. */
    private fun misfit(cli: String, kind: PluginRunnerKind, name: String, payload: JsonObject, terminal: Boolean): String? {
        val hook = kind == PluginRunnerKind.Hook
        val folder = word(payload, "cwd")
        return when {
            cli == CLAUDE -> null
            hook && name !in hookEvents.getValue(cli) -> "${cliName(cli)} documents no such event"
            hook && cli == CODEX && !terminal -> "Codex holds a new hook back until you trust it in Codex itself, which cannot be opened here"
            hook && cli != COPILOT && word(payload, "type") != "command" -> "it is not a command, the one kind that can be carried over"
            hook && cli != COPILOT -> lost(payload.keys - if (cli == CODEX) codexHookKeys else geminiHookKeys)
            folder != null && !absolute.containsMatchIn(folder) -> "it works in a folder it does not name in full"
            hook -> null
            cli == GEMINI && "trust" in payload -> "it asks Gemini CLI to use its tools without asking you"
            cli == GEMINI -> lost(payload.keys - geminiServerKeys)
            cli == CODEX -> codexMisfit(payload)
            else -> null
        }
    }

    private fun codexMisfit(payload: JsonObject): String? {
        fun text(value: JsonElement) = value is JsonPrimitive && value.isString
        val wrong = payload.entries.firstOrNull { (key, value) ->
            when (key) {
                in codexTexts -> !text(value)
                in codexLists -> value !is JsonArray || !value.all(::text)
                in codexMaps -> value !is JsonObject || !value.values.all(::text)
                in codexNumbers -> (value as? JsonPrimitive)?.takeIf { !it.isString }?.contentOrNull?.toDoubleOrNull() == null
                else -> true
            }
        }
        return when {
            wrong?.key == "type" -> "Codex documents no connection of the kind \"${oneLine(word(payload, "type").orEmpty(), 40)}\""
            wrong != null -> lost(setOf(wrong.key))
            ("command" in payload) == ("url" in payload) -> "it says neither or both of a program and an address"
            "\${" in payload.toString() -> "it leaves a value to be filled in, which Codex does not document for its settings"
            else -> null
        }
    }

    private fun MutableList<PluginRunner>.declare(
        cli: String, kind: PluginRunnerKind, name: String, matcher: String?, given: JsonObject, terminal: Boolean, own: PluginOwnFiles, placed: (String) -> String, problem: String?,
    ) {
        val needsOwn = own.neededBy(given)
        val root = if (needsOwn) placed(own.path(cli)) else ""
        val resolved = if (needsOwn) own.resolved(given, root) else given
        val told = if (needsOwn) own.told(cli, kind, resolved, root) else resolved
        val payload = told ?: resolved
        if (any { it.cli == cli && it.kind == kind && it.name == name && it.matcher == matcher && it.payload == payload }) return
        val whole = name + matcher.orEmpty() + payload.toString()
        val why = problem ?: when {
            payload.isEmpty() -> "it says nothing about what it would do"
            pluginVariables.any { it in name + matcher.orEmpty() + resolved.toString() } -> "it needs settings or a data folder that only an installed plugin has"
            whole.length > MAX_RUNNER_CHARS -> "it is too long to show in full"
            whole.any(::hidden) -> "it holds characters that cannot be seen"
            ControlRedaction.scrub(whole) != whole -> "it holds what looks like a key"
            kind == PluginRunnerKind.Server && any { it.cli == cli && it.kind == kind && serverName(cli, it.name) == serverName(cli, name) } -> "another server has the same name"
            else -> (if (needsOwn) own.problem(given) else null) ?: misfit(cli, kind, name, payload, terminal)
                ?: if (told == null) "one of the plugin's scripts asks where the plugin is, which ${cliName(cli)} cannot be made to say here" else null
        }
        val id = Sha256.hex(listOf(cli, name, matcher, payload).joinToString("\u0000").encodeToByteArray()).take(32)
        add(PluginRunner("${kind.name.lowercase()}-$id", cli, kind, name, matcher, payload, describe(kind, name, matcher, payload), why, needsOwn))
    }

    private fun hidden(c: Char): Boolean = c != '\n' && c != '\t' && (c.category == CharCategory.CONTROL || c.category == CharCategory.FORMAT)

    /** Everything [payload] says, on one line: what it runs or reaches first, then every other setting. */
    private fun describe(kind: PluginRunnerKind, name: String, matcher: String?, payload: JsonObject): String {
        val main = listOf("command", "exec", "bash", "url", "httpUrl", "prompt").firstOrNull { payload[it] is JsonPrimitive }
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
                append(when (main) { "command" -> "runs \"$value\"" + arguments?.let { " with $it" }.orEmpty(); "url", "httpUrl" -> "connects to $value"; else -> "declared" })
                append(")")
            }
            if (rest.isNotEmpty()) append("; " + rest.entries.joinToString("; ") { (key, v) -> "$key: $v" })
        }, MAX_RUNNER_CHARS * 2)
    }
}
