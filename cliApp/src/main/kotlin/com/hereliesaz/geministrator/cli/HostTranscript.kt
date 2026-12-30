package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.memory.ActionFrameText
import com.hereliesaz.geministrator.memory.MEMORY_MESSAGE_MARKER
import com.hereliesaz.geministrator.memory.MemoryRemindMeCommand
import com.hereliesaz.geministrator.memory.MemorySessionPart
import com.hereliesaz.geministrator.memory.MemorySourceKind
import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import java.io.File
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** The programs whose plugin keeps memory through `aive memory hook <id> <event>`, and what differs between their hooks. */
internal enum class MemoryHost(
    /** The word on the command line, and the first part of the name of each of its runs. */
    val id: String,
    /** What the host calls the event of a prompt; its answer has to name it. */
    val promptEvent: String,
    /** The field of the end of a turn that holds what the agent said. */
    val agentSaid: String,
    /** The variable the host names the project folder in; null when only the session's working folder is given. */
    val folderVariable: String?,
    val transcript: HostTranscript,
    /** The plugin's one command, where the host puts the plugin's name before it. */
    val command: String? = null,
) {
    Claude("claude", "UserPromptSubmit", "last_assistant_message", "CLAUDE_PROJECT_DIR", ClaudeTranscript, "/aive:remindme"),
    Codex("codex", "UserPromptSubmit", "last_assistant_message", null, CodexTranscript),
    Gemini("gemini", "BeforeAgent", "prompt_response", "GEMINI_PROJECT_DIR", GeminiTranscript),
    ;

    fun runOf(session: String): String = "$id:$session"

    companion object {
        fun named(id: String?): MemoryHost? = entries.firstOrNull { it.id == id }
    }
}

/** A stretch of a host's transcript as the memory layer takes a chat. [parts] is everything but the first thing the user said, [prompt]. */
internal class TranscriptChat(val prompt: String?, val parts: List<MemorySessionPart>, val partsWithPrompt: List<MemorySessionPart>, val lastAt: Long?)

/**
 * Reads a host's own record of a session: one JSON object a line, only ever added to. What was said, thought and done becomes chat parts
 * under the labels the app gives them; the host's own bookkeeping lines are left out of the bank (the archived copy of the transcript has
 * every line). The format is the host's and is not promised, so a line a reader does not know is skipped, never an error.
 */
internal interface HostTranscript {
    fun read(text: String): TranscriptChat

    /** The session that [line], from the head of a transcript, says this one was forked from. */
    fun forkedFrom(line: JsonObject): String? = null

    /** The transcripts of the subagents of [session], for a host that has no hook for their end. */
    fun agentsOf(session: String, transcript: File): List<File> = emptyList()
}

/** Collects the parts of one [TranscriptChat]. [tools] stands before the name of each tool in an action, as the host's name. */
internal class ChatRecord(private val tools: String) {
    private val parts = ArrayList<MemorySessionPart>()
    private var lastAt: Long? = null

    fun at(timestamp: String?) {
        lastAt = timestamp?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: lastAt
    }

    fun user(said: String?) = add(MemorySourceKind.Message, PROMPT, said?.takeUnless(MemoryRemindMeCommand::isOnly))
    fun agent(said: String?) = add(MemorySourceKind.Message, "Agent message", said?.takeUnless(MemoryRemindMeCommand::isOnly))
    fun thinking(thought: String?) = add(MemorySourceKind.Message, "Agent thinking", thought)
    fun note(said: String?) = add(MemorySourceKind.PromptContext, "Host note", said)
    fun summary(said: String?) = add(MemorySourceKind.Message, "Summary of the session so far", said)

    /** What came back from a call that was banked with an earlier piece of the session. */
    fun result(text: String?) = add(MemorySourceKind.Other, "Tool result", text)

    /** The cue cloud a hook added to a prompt: [added] from the memory mark on, without what introduced it. False when it holds none. */
    fun recollection(added: String): Boolean {
        val lines = added.lines()
        val at = lines.indexOfFirst { it.startsWith("$MEMORY_MESSAGE_MARKER ") }
        if (at >= 0) add(MemorySourceKind.Message, "Recollection", lines.drop(at).joinToString("\n"))
        return at >= 0
    }

    /** A tool call: what was called, with what, and what came back; [result] is null while the record holds no answer. */
    fun action(name: String?, given: JsonObject, result: String?, isError: Boolean) {
        val tool = name.orEmpty().ifBlank { "tool" }.replace(Regex("""\s"""), "_")
        if (result == null) return add(MemorySourceKind.Other, "Tool call", "$tool $given")
        val at = lastAt ?: 0L
        val record = ActionRecord(
            operation = "$tools:$tool", args = given, resultText = result, isError = isError,
            gate = ActionGate.None, effectHint = false, startedAt = at, finishedAt = at,
        )
        add(MemorySourceKind.Action, "Action", ActionFrameText.render(record))
    }

    val hasPrompt: Boolean get() = parts.any { it.label == PROMPT }

    fun chat(): TranscriptChat {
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

    private fun add(kind: MemorySourceKind, label: String, said: String?) {
        if (!said.isNullOrBlank()) parts += MemorySessionPart(kind, label, said)
    }

    companion object {
        private const val PROMPT = "User prompt"

        /** The whole lines of [text] that are JSON objects. */
        fun lines(text: String): List<JsonObject> =
            text.lineSequence().filter(String::isNotBlank).mapNotNull { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }.toList()

        /** The text of a message, a result or an attachment, whichever shape it has; what is not text is named by its type. */
        fun plain(content: JsonElement?): String = when (content) {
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
    }
}

internal fun JsonObject.word(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true

/** The objects of the list at [key]; none when it is something else. */
internal fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
