package com.hereliesaz.geministrator.providers.cli

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** What one line of a CLI's output means. Text is untrusted: bounded by the reader and scrubbed before it is shown. */
sealed interface CliEvent {
    /** Something the CLI said or did, for the activity feed. */
    data class Progress(val text: String) : CliEvent

    /** A thought or a message, shown live and never kept. */
    data class Thinking(val text: String) : CliEvent

    /** The CLI's final answer; [isError] when it says it failed. */
    data class Final(val text: String, val isError: Boolean = false) : CliEvent

    data class Usage(val inputTokens: Long?, val outputTokens: Long?, val costUsd: Double?) : CliEvent

    /**
     * A tool call the CLI made and got an answer to: the tool's name, its input exactly as sent, and the text the tool returned (cut at
     * [CliOutputReader.MAX_ACTION_RESULT] characters). Only a call whose answer was read is one: a call that never answered is not
     * known to have happened, so it is not reported.
     */
    data class Action(val tool: String, val input: JsonObject, val result: String, val isError: Boolean) : CliEvent
}

/**
 * Reads a CLI's output one line at a time. Tolerant by design: a line it does not recognise is plain
 * progress, a line that is not JSON in a JSON format is plain progress, and nothing here throws.
 */
class CliOutputReader(
    private val format: CliOutputFormat,
    /**
     * Read Codex's finished tool calls as [CliEvent.Action]s with the native core (`codex_call_of_line`), as a Claude Code call is. Off, a Codex call is
     * progress only, which is what the unit tests of this reader (no native library) see; the app's providers turn it on, and a missing library then throws.
     */
    private val nativeCodexActions: Boolean = false,
) {
    private val plain = StringBuilder()
    private var lastAgentMessage: String? = null
    private var final: CliEvent.Final? = null

    /** Tool calls seen and not yet answered, by the CLI's id for the call (bounded: the oldest is forgotten). */
    private val pendingTools = LinkedHashMap<String, Pair<String, JsonObject>>()

    /** The events one [line] holds, in order. */
    fun read(line: String): List<CliEvent> {
        val text = line.trim()
        if (text.isEmpty()) return emptyList()
        return when (format) {
            CliOutputFormat.PlainText -> {
                if (plain.length < MAX_PLAIN) plain.append(text).append('\n')
                listOf(CliEvent.Progress(text))
            }
            CliOutputFormat.ClaudeStreamJson -> json(text)?.let(::claude) ?: listOf(CliEvent.Progress(text))
            CliOutputFormat.CodexJsonl -> json(text)?.let { o ->
                codex(o) + (if (nativeCodexActions) codexCallOfLineNatively(text)?.let { listOf(CliEvent.Action(it.tool, it.input, it.result, it.isError)) } else null).orEmpty()
            } ?: listOf(CliEvent.Progress(text))
        }
    }

    /** What the CLI answered, once it has finished: its own final line when it gave one, else what it said last. */
    fun finish(exitCode: Int): CliEvent.Final = final
        ?: when (format) {
            CliOutputFormat.PlainText -> CliEvent.Final(plain.toString().trim().takeLast(MAX_PLAIN), isError = exitCode != 0)
            else -> CliEvent.Final(lastAgentMessage.orEmpty(), isError = exitCode != 0)
        }

    private fun claude(o: JsonObject): List<CliEvent> {
        val out = mutableListOf<CliEvent>()
        when (o.str("type")) {
            "system" -> if (o.str("subtype") == "init") out += CliEvent.Progress("Claude Code started")
            "assistant" -> (o["message"] as? JsonObject)?.get("content").asArray().forEach { block ->
                val b = block as? JsonObject ?: return@forEach
                when (b.str("type")) {
                    "text" -> b.str("text")?.takeIf { it.isNotBlank() }?.let { lastAgentMessage = it; out += CliEvent.Thinking(it) }
                    "tool_use" -> {
                        out += CliEvent.Progress("Using ${b.str("name") ?: "a tool"}" + (toolTarget(b["input"] as? JsonObject)?.let { ": $it" } ?: ""))
                        val id = b.str("id")
                        val name = b.str("name")
                        val input = b["input"] as? JsonObject
                        if (id != null && name != null && input != null) {
                            pendingTools[id] = name to input
                            while (pendingTools.size > MAX_PENDING_TOOLS) pendingTools.remove(pendingTools.keys.first())
                        }
                    }
                }
            }
            // The answers to tool calls come back as the next "user" message.
            "user" -> (o["message"] as? JsonObject)?.get("content").asArray().forEach { block ->
                val b = block as? JsonObject ?: return@forEach
                if (b.str("type") != "tool_result") return@forEach
                val (tool, input) = pendingTools.remove(b.str("tool_use_id") ?: return@forEach) ?: return@forEach
                out += CliEvent.Action(tool, input, resultText(b["content"]).take(MAX_ACTION_RESULT), b["is_error"].bool() == true)
            }
            "result" -> {
                val isError = o["is_error"].bool() == true || o.str("subtype")?.startsWith("error") == true
                val text = o.str("result") ?: lastAgentMessage.orEmpty()
                final = CliEvent.Final(text, isError)
                val usage = o["usage"] as? JsonObject
                // Claude's "input_tokens" counts only what was not cached; the whole prompt is that plus what was written to and read from the cache.
                val input = usage?.get("input_tokens").long()?.let { fresh ->
                    fresh + (usage?.get("cache_creation_input_tokens").long() ?: 0L) + (usage?.get("cache_read_input_tokens").long() ?: 0L)
                }
                out += CliEvent.Usage(input, usage?.get("output_tokens").long(), o["total_cost_usd"].double())
            }
        }
        return out
    }

    private fun codex(o: JsonObject): List<CliEvent> {
        val out = mutableListOf<CliEvent>()
        val item = o["item"] as? JsonObject
        val msg = o["msg"] as? JsonObject
        val type = o.str("type") ?: msg?.str("type")
        when {
            type == "item.completed" && item?.str("type") == "agent_message" ->
                item.str("text")?.let { lastAgentMessage = it; out += CliEvent.Thinking(it) }
            type == "item.completed" && item?.str("type") == "reasoning" -> item.str("text")?.let { out += CliEvent.Thinking(it) }
            type == "item.started" || type == "item.completed" ->
                out += CliEvent.Progress(item?.str("type")?.replace('_', ' ')?.let { "Codex: $it" } ?: "Codex working")
            type == "agent_message" -> msg?.str("message")?.let { lastAgentMessage = it; out += CliEvent.Thinking(it) }
            type == "turn.completed" -> {
                val usage = o["usage"] as? JsonObject
                out += CliEvent.Usage(usage?.get("input_tokens").long(), usage?.get("output_tokens").long(), null)
            }
            type == "error" || type == "turn.failed" ->
                (o.str("message") ?: msg?.str("message") ?: (o["error"] as? JsonObject)?.str("message"))?.let { final = CliEvent.Final(it, isError = true); out += CliEvent.Progress("Error: $it") }
            else -> out += CliEvent.Progress(type?.replace('.', ' ') ?: "Codex working")
        }
        return out
    }

    /** A tool result's text: a string, or the text blocks of a list of blocks. */
    private fun resultText(content: JsonElement?): String = when (content) {
        is JsonPrimitive -> if (content.isString) content.content else ""
        is JsonArray -> content.mapNotNull { (it as? JsonObject)?.takeIf { block -> block.str("type") == "text" }?.str("text") }.joinToString("\n")
        else -> ""
    }

    private fun toolTarget(input: JsonObject?): String? =
        (input?.str("file_path") ?: input?.str("path") ?: input?.str("pattern"))?.take(160)

    companion object {
        /** The most of one tool's answer that is kept as an action's result. */
        const val MAX_ACTION_RESULT = 20_000
        private const val MAX_PENDING_TOOLS = 64
        private const val MAX_PLAIN = 60_000
        private val parser = Json { isLenient = true; ignoreUnknownKeys = true }

        private fun json(line: String): JsonObject? =
            if (line.startsWith("{")) runCatching { parser.parseToJsonElement(line).jsonObject }.getOrNull() else null
    }
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
private fun JsonElement?.asArray(): List<JsonElement> = (this as? JsonArray)?.toList().orEmpty()
private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
private fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.longOrNull
private fun JsonElement?.double(): Double? = (this as? JsonPrimitive)?.doubleOrNull
