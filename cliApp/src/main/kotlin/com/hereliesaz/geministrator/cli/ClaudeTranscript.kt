package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.memory.ActionFrameText
import com.hereliesaz.geministrator.memory.MEMORY_MESSAGE_MARKER
import com.hereliesaz.geministrator.memory.MemoryRemindMeCommand
import com.hereliesaz.geministrator.memory.MemorySessionPart
import com.hereliesaz.geministrator.memory.MemorySourceKind
import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** A stretch of a Claude Code transcript as the memory layer takes a chat. [parts] is everything but the first thing the user said, [prompt]. */
internal class TranscriptChat(val prompt: String?, val parts: List<MemorySessionPart>, val partsWithPrompt: List<MemorySessionPart>, val lastAt: Long?)

/**
 * Reads Claude Code's own record of a session: one JSON object a line. What was said, thought and done becomes chat parts under the labels
 * the app gives them; the host's own bookkeeping lines are left out of the bank (the archived copy of the transcript has every line). The
 * format is the host's and is not promised, so a line this does not know is skipped, never an error.
 */
internal object ClaudeTranscript {
    private const val PROMPT = "User prompt"

    fun read(text: String): TranscriptChat {
        val lines = text.lineSequence().filter(String::isNotBlank).mapNotNull { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }.toList()
        val results = HashMap<String, JsonObject>()
        val called = HashSet<String>()
        lines.forEach { line ->
            blocks(line).forEach { block ->
                when (block.word("type")) {
                    "tool_result" -> block.word("tool_use_id")?.let { results[it] = block }
                    "tool_use" -> block.word("id")?.let(called::add)
                }
            }
        }
        val parts = ArrayList<MemorySessionPart>()
        fun add(kind: MemorySourceKind, label: String, said: String?) {
            if (!said.isNullOrBlank()) parts += MemorySessionPart(kind, label, said)
        }
        var lastAt: Long? = null
        for (line in lines) {
            val at = line.word("timestamp")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            lastAt = at ?: lastAt
            when (line.word("type")) {
                "user" -> {
                    val spoken = spoken(line)
                    when {
                        line.flag("isCompactSummary") -> add(MemorySourceKind.Message, "Summary of the session so far", spoken)
                        line.flag("isMeta") -> add(MemorySourceKind.PromptContext, "Host note", spoken)
                        spoken != null && MemoryRemindMeCommand.isOnly(spoken) -> Unit
                        else -> add(MemorySourceKind.Message, PROMPT, spoken)
                    }
                    blocks(line).filter { it.word("type") == "tool_result" && it.word("tool_use_id") !in called }.forEach {
                        // Its call was banked with an earlier piece of this session.
                        add(MemorySourceKind.Other, "Tool result", plain(it["content"]))
                    }
                }
                "assistant" -> if (message(line)?.get("content") is JsonPrimitive) {
                    add(MemorySourceKind.Message, "Agent message", spoken(line))
                } else blocks(line).forEach { block ->
                    when (block.word("type")) {
                        "text" -> block.word("text")?.takeUnless(MemoryRemindMeCommand::isOnly)?.let { add(MemorySourceKind.Message, "Agent message", it) }
                        "thinking" -> add(MemorySourceKind.Message, "Agent thinking", block.word("thinking"))
                        "tool_use" -> action(block, results[block.word("id")], at ?: 0L).let { add(it.kind, it.label, it.text) }
                    }
                }
                "attachment" -> recollection(line)?.let { add(MemorySourceKind.Message, "Recollection", it) }
            }
        }
        val first = parts.indexOfFirst { it.label == PROMPT }
        // Later things the user says are messages to the session, as in the app.
        fun later(from: List<MemorySessionPart>) = from.map { if (it.label == PROMPT) it.copy(label = "User message") else it }
        return TranscriptChat(
            prompt = parts.getOrNull(first)?.text,
            parts = later(parts.filterIndexed { index, _ -> index != first }),
            partsWithPrompt = later(parts),
            lastAt = lastAt,
        )
    }

    /** A tool call the host's record holds whole: what was called, with what, and what came back. */
    private fun action(call: JsonObject, result: JsonObject?, at: Long): MemorySessionPart {
        val name = call.word("name").orEmpty().ifBlank { "tool" }.replace(Regex("""\s"""), "_")
        val given = call["input"] as? JsonObject ?: JsonObject(emptyMap())
        if (result == null) return MemorySessionPart(MemorySourceKind.Other, "Tool call", "$name $given")
        val record = ActionRecord(
            operation = "claude-code:$name", args = given, resultText = plain(result["content"]), isError = result.flag("is_error"),
            gate = ActionGate.None, effectHint = false, startedAt = at, finishedAt = at,
        )
        return MemorySessionPart(MemorySourceKind.Action, "Action", ActionFrameText.render(record))
    }

    /** The cue cloud a hook added to a prompt, as the host recorded it: the part from the memory mark on, without what introduced it. */
    private fun recollection(line: JsonObject): String? {
        val attachment = line["attachment"] as? JsonObject ?: return null
        if (attachment.word("type") != "hook_additional_context") return null
        val text = plain(attachment["content"])
        val at = text.lines().indexOfFirst { it.startsWith("$MEMORY_MESSAGE_MARKER ") }
        return if (at < 0) null else text.lines().drop(at).joinToString("\n")
    }

    private fun message(line: JsonObject): JsonObject? = line["message"] as? JsonObject

    private fun blocks(line: JsonObject): List<JsonObject> = (message(line)?.get("content") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    /** What a message says in words; null for one that only carries tool results. */
    private fun spoken(line: JsonObject): String? = when (val content = message(line)?.get("content")) {
        is JsonPrimitive -> content.contentOrNull
        is JsonArray -> content.filterIsInstance<JsonObject>().mapNotNull { block ->
            when (block.word("type")) {
                "text" -> block.word("text")
                "image", "document" -> "[${block.word("type")}]"
                else -> null
            }
        }.joinToString("\n").ifBlank { null }
        else -> null
    }

    /** The text of a result or an attachment, whichever shape it has. */
    private fun plain(content: JsonElement?): String = when (content) {
        is JsonPrimitive -> content.contentOrNull.orEmpty()
        is JsonArray -> content.joinToString("\n") { item ->
            when (item) {
                is JsonPrimitive -> item.contentOrNull.orEmpty()
                is JsonObject -> item.word("text") ?: "[${item.word("type") ?: "item"}]"
                is JsonArray -> plain(item)
            }
        }
        is JsonObject -> content.word("text") ?: content.toString()
        null -> ""
    }

    private fun JsonObject.word(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true
}
