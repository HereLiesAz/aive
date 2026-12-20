package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The one text an action is banked as (docs/architecture/HABITS_AS_MEMORY.md, section 2: an action is a memory), and the one way
 * the memory layer reads it back:
 *
 * ~~~text
 * ACTION mcp:mcp-github01/search_issues ok gate=McpConsentRun effect=false
 *  query = "flaky test"
 *  limit = 5
 * RESULT
 * <the server's raw text, to the end>
 * ~~~
 *
 * The header is one line: the operation (one token), `ok` or `error`, the gate and the declared effect, as facts. Each argument is
 * one line, a space, its name (bare when it is a plain word, otherwise a JSON string), ` = `, and its value as compact JSON, so no
 * argument or value can span lines or forge another line. Everything after the line that is exactly `RESULT` is the result, whole:
 * a result that itself contains `ACTION` or `RESULT` lines is still only the result. Nothing is scrubbed or cut.
 *
 * Timestamps are not in the text: the episode carries when it happened.
 *
 * **Trust.** The text is read as an action only from a chunk whose kind is [MemorySourceKind.Action] ([of]). The observer makes that
 * kind from an `AgentEvent.ActionPerformed` alone, so an agent that types this text in a message, a thought or an artifact banks a
 * message, a thought or an artifact, never an action. [parse] reads any text and is for the text a trusted caller already holds.
 *
 * **Chunks.** A part longer than the chunk size is stored as several chunks, each trimmed, so the first holds the header and the
 * arguments and the later ones hold the rest of the result. [of] on such a first chunk returns the action with the result's head.
 * The exact body of an action is never read back from here; it is the sidecar's (HABITS_AS_MEMORY.md section 6).
 */
object ActionFrameText {
    const val MARKER: String = "ACTION"
    private const val RESULT_LINE = "RESULT"
    private val BARE_NAME = Regex("[A-Za-z_][A-Za-z0-9_.-]*")

    /** An action read back from its banked text. */
    data class Parsed(
        val operation: String,
        val isError: Boolean,
        val gate: ActionGate,
        val effectHint: Boolean,
        val args: JsonObject,
        val resultText: String,
    )

    fun render(action: ActionRecord): String = buildString {
        append(MARKER).append(' ').append(action.operation)
        append(' ').append(if (action.isError) "error" else "ok")
        append(" gate=").append(action.gate.name)
        append(" effect=").append(action.effectHint)
        action.args.forEach { (name, value) ->
            append("\n ")
            append(nameText(name))
            append(" = ").append(value.toString())
        }
        append('\n').append(RESULT_LINE).append('\n').append(action.resultText)
    }

    /** The action [chunk] banks, only when its kind says it is one; null for every other chunk, whatever its text says. */
    fun of(chunk: MemorySourceChunk): Parsed? =
        if (chunk.kind == MemorySourceKind.Action) parse(chunk.text) else null

    /** Reads [text] as an action, or null when it is not exactly the canonical form. Never guesses. */
    fun parse(text: String): Parsed? {
        val headerEnd = text.indexOf('\n').let { if (it < 0) text.length else it }
        val header = HEADER.matchEntire(text.substring(0, headerEnd)) ?: return null
        val gate = ActionGate.entries.firstOrNull { it.name == header.groupValues[3] } ?: return null
        val args = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        var cursor = headerEnd
        while (true) {
            // Each following line is an argument (starts with a space) or the RESULT line that ends them.
            if (cursor >= text.length) return null
            val lineStart = cursor + 1
            val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
            val line = text.substring(lineStart, lineEnd)
            if (line == RESULT_LINE) {
                val result = if (lineEnd >= text.length) "" else text.substring(lineEnd + 1)
                return Parsed(
                    operation = header.groupValues[1],
                    isError = header.groupValues[2] == "error",
                    gate = gate,
                    effectHint = header.groupValues[4] == "true",
                    args = JsonObject(args),
                    resultText = result,
                )
            }
            if (!line.startsWith(' ')) return null
            val (name, value) = argumentOf(line.substring(1)) ?: return null
            if (args.put(name, value) != null) return null
            cursor = lineEnd
        }
    }

    private val HEADER = Regex("""ACTION (\S+) (ok|error) gate=(\w+) effect=(true|false)""")

    private fun argumentOf(line: String): Pair<String, kotlinx.serialization.json.JsonElement>? = try {
        splitArgument(line)?.let { (name, value) -> name to Json.parseToJsonElement(value) }
    } catch (_: Exception) {
        null
    }

    /**
     * An argument line without its leading space, split into the argument's name and the text of its value (`name = value`; a name
     * that is not a plain word is a JSON string). The value is not read here: [ActionFold] also reads `_`, an open slot.
     */
    internal fun splitArgument(line: String): Pair<String, String>? = try {
        val nameEnd: Int
        val name: String
        if (line.startsWith('"')) {
            var i = 1
            while (i < line.length && line[i] != '"') i += if (line[i] == '\\') 2 else 1
            if (i >= line.length) return null
            nameEnd = i + 1
            name = (Json.parseToJsonElement(line.substring(0, nameEnd)) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        } else {
            nameEnd = line.indexOf(' ').takeIf { it > 0 } ?: return null
            name = line.substring(0, nameEnd)
            if (!BARE_NAME.matches(name)) return null
        }
        if (!line.startsWith(" = ", nameEnd)) return null
        name to line.substring(nameEnd + 3)
    } catch (_: Exception) {
        null
    }

    /** How an argument's name is written on its line (bare when it is a plain word). */
    internal fun nameText(name: String): String = if (BARE_NAME.matches(name)) name else JsonPrimitive(name).toString()
}
