package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.control.ControlRedaction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One file of a plugin exactly as the repository has it. [executable] is git's own mark that it can be started. */
class PluginFile(val bytes: ByteArray, val executable: Boolean = false) {
    fun text(): String = bytes.decodeToString()
    override fun equals(other: Any?): Boolean = other is PluginFile && executable == other.executable && bytes.contentEquals(other.bytes)
    override fun hashCode(): Int = bytes.contentHashCode()
}

/**
 * A plugin folder at one commit: [files] by path inside it, and [leftOut], each path that was not read with the reason in plain words.
 * [tooLarge] is whether files were left out because there are too many or they are too big together.
 */
class PluginTree(val files: Map<String, PluginFile>, val leftOut: Map<String, String> = emptyMap(), val tooLarge: Boolean = false)

/**
 * The files a plugin's hooks, servers, skills and commands reach through the plugin's own folder (`${CLAUDE_PLUGIN_ROOT}/scripts/x.sh`). They are
 * copied together, because a script may read any other, to a folder of the app's own beside the agent's settings that the agent does not search for
 * plugins or skills. Its name holds a digest of every file in it, so a hook or server that names it says something else as soon as one file
 * differs: its approval, which is for what it says, does not carry over, and Codex, which trusts a hook by its text, asks again as well.
 */
class PluginOwnFiles(tree: PluginTree, private val folder: String) {
    private val refused: Map<String, String> = tree.files.entries.mapNotNull { (path, file) ->
        when {
            path.split('/').any { it in settingsFolders } -> path to "it is in a folder an agent takes settings from by itself"
            ControlRedaction.containsKey(file.text()) -> path to "it holds what looks like a key"
            else -> null
        }
    }.toMap()
    val files: Map<String, PluginFile> = tree.files.filterKeys { it !in refused }
    val leftOut: Map<String, String> = tree.leftOut + refused
    private val tooLarge = tree.tooLarge

    private val digest: String by lazy {
        Sha256.hex(files.entries.sortedBy { it.key }.joinToString("\n") { (path, file) -> "$path\u0000${file.executable}\u0000${Sha256.hex(file.bytes)}" }.encodeToByteArray()).take(32)
    }

    /** Whether a script reads the plugin's folder from its environment, where the agent puts it only for a plugin it installed itself. */
    private val scriptsAskWhere: Boolean by lazy { files.any { (path, file) -> !isKitText(path) && "PLUGIN_ROOT" in file.text() } }

    /** Where the files go for [cli], under the user's home folder or a project. */
    fun path(cli: String): String = "${vendorFolders.getValue(cli)}/$folder/$digest"

    fun kitFiles(cli: String): List<KitFile> = path(cli).let { root -> files.map { (path, file) -> KitFile("$root/$path", "", KitFileKind.Whole, file) } }

    /** Whether a hook or server that holds [payload] reaches the plugin's own files. */
    fun neededBy(payload: JsonElement): Boolean = strings(payload).any { variable.containsMatchIn(it) }

    /** Whether the text of a skill, agent or command does. A path the plugin does not hold is an example, and is no reason to bring the rest. */
    fun neededBy(text: String): Boolean = named(bracedVariable, text).any { it == null || it.isEmpty() || holds(it) || omitted(it) != null }

    /** Why the files [payload] names cannot be given to it, or null. */
    fun problem(payload: JsonElement): String? = strings(payload).flatMap { named(variable, it) }.let { paths ->
        problem(paths) ?: paths.firstOrNull { it != null && it.isNotEmpty() && !holds(it) }?.let { "it needs $it, which is not in the plugin" }
    }

    fun problem(text: String): String? = if (neededBy(text)) problem(named(bracedVariable, text)) else null

    private fun problem(paths: List<String?>): String? {
        if (null in paths) return "it names a path outside the plugin"
        if (tooLarge) return "it needs the plugin's own files, and there are too many of them or they are too big to copy"
        val without = paths.filterNotNull().firstOrNull { !holds(it) && omitted(it) != null } ?: return null
        return "it needs $without, which is not copied: ${omitted(without)}"
    }

    private fun holds(path: String): Boolean = path.isEmpty() || path in files || files.keys.any { it.startsWith("$path/") }
    private fun omitted(path: String): String? = leftOut.entries.firstOrNull { (left, _) -> left == path || path.startsWith("$left/") || left.startsWith("$path/") }?.value

    /** [payload] with the plugin's folder written out as [root]. */
    fun resolved(payload: JsonObject, root: String): JsonObject = JsonObject(payload.mapValues { (_, value) -> resolvedElement(value, root) })

    private fun resolvedElement(element: JsonElement, root: String): JsonElement = when (element) {
        is JsonObject -> resolved(element, root)
        is JsonArray -> JsonArray(element.map { resolvedElement(it, root) })
        is JsonPrimitive -> if (element.isString) JsonPrimitive(variable.replace(plain(element.content)) { root }) else element
    }

    fun resolved(text: String, root: String): String = bracedVariable.replace(text) { root }

    /**
     * [payload] (already [resolved]) with [root] put where the plugin's scripts look for it, when one does; null when [cli] cannot be made to.
     * Claude Code tells every server of a plugin its own folder, which here is the app's small one, and a program started without a shell has no
     * place to say it. Gemini CLI documents no such variable.
     */
    fun told(cli: String, kind: PluginRunnerKind, payload: JsonObject, root: String): JsonObject? {
        val names = if (cli == PluginKit.CLAUDE) listOf("CLAUDE_PLUGIN_ROOT") else listOf("PLUGIN_ROOT", "CLAUDE_PLUGIN_ROOT")
        val command = (payload["command"] as? JsonPrimitive)?.contentOrNull
        return when {
            !scriptsAskWhere || cli == PluginKit.GEMINI -> payload
            kind == PluginRunnerKind.Server && command == null -> payload
            kind == PluginRunnerKind.Server && cli == PluginKit.CLAUDE -> null
            kind == PluginRunnerKind.Server || cli == PluginKit.COPILOT ->
                JsonObject(payload + ("env" to JsonObject(names.associateWith { JsonPrimitive(root) } + (payload["env"] as? JsonObject).orEmpty())))
            command == null -> payload
            "args" in payload || (payload["shell"] as? JsonPrimitive)?.contentOrNull == "powershell" -> null
            // Codex starts a hook with the Windows command shell there, which has no `export`.
            cli == PluginKit.CODEX && windowsPath.containsMatchIn(root) -> null
            else -> JsonObject(payload + ("command" to JsonPrimitive("export " + names.joinToString(" ") { "$it=${PosixShell.quote(root)}" } + "; " + command)))
        }
    }

    /** A skill's text with each path that climbs out of its folder to a file of the plugin (`../../scripts/x.sh`) named from the plugin's folder instead. */
    fun fromPlugin(skillPath: String, text: String): String = climbing.replace(text) { match ->
        val given = match.value.trimEnd('.')
        val path = inside(skillPath.substringBeforeLast('/') + "/" + given)
        if (path != null && (path in files || path in leftOut)) "\${CLAUDE_PLUGIN_ROOT}/$path" + match.value.removePrefix(given) else match.value
    }

    private fun strings(element: JsonElement): List<String> = when (element) {
        is JsonObject -> element.values.flatMap(::strings)
        is JsonArray -> element.flatMap(::strings)
        is JsonPrimitive -> if (element.isString) listOf(plain(element.content)) else emptyList()
    }

    private companion object {
        val vendorFolders = mapOf(PluginKit.CLAUDE to ".claude", PluginKit.GEMINI to ".gemini", PluginKit.CODEX to ".codex", PluginKit.COPILOT to ".copilot")
        val settingsFolders = vendorFolders.values.toSet() + ".agents"
        val windowsPath = Regex("""^[A-Za-z]:""")

        /** The plugin's folder as Claude Code, Codex, Copilot CLI and Gemini CLI document it. In a skill or command only the form in braces is filled in. */
        val bracedVariable = Regex("""\$\{(?:(?:CLAUDE_|COPILOT_)?PLUGIN_ROOT|extensionPath)\}""")
        val variable = Regex(bracedVariable.pattern + """|\$(?:CLAUDE_|COPILOT_)?PLUGIN_ROOT\b""")
        val climbing = Regex("""(?<![\w./\\-])(?:\./)?(?:\.\./)+[\w./-]*""")

        /** What follows the folder: the path, and the character it stopped at. */
        const val AFTER = """["']?((?:[/\\][^\s"'`;|&<>()$*\{\}\[\]?,:]*)?)([$*\{\[?]?)"""

        /** Gemini CLI's own way to write a path separator. */
        fun plain(text: String): String = text.replace("\${/}", "/").replace("\${pathSeparator}", "/")

        /** Each path [text] names under the plugin's folder; null for one that leaves it. Where a name is filled in later, the folder it is in. */
        fun named(from: Regex, text: String): List<String?> = Regex("(?:${from.pattern})$AFTER").findAll(text).map { match ->
            val (path, stop) = match.destructured
            inside(if (stop.isEmpty()) path.trimEnd('.') else path.replace('\\', '/').substringBeforeLast('/'))
        }.toList()

        /** [path] without `.` and `..`, or null when it climbs out of the plugin. */
        fun inside(path: String): String? {
            val parts = mutableListOf<String>()
            path.split('/', '\\').forEach { part ->
                when (part) {
                    "", "." -> Unit
                    ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
                    else -> parts += part
                }
            }
            return parts.joinToString("/")
        }
    }
}

/** Whether [path] is of a kind the vendors keep a plugin's own parts in, rather than a script or other file they use. */
internal fun isKitText(path: String): Boolean = listOf(".md", ".json", ".toml").any(path::endsWith)
