package com.hereliesaz.geministrator.cli

import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Gemini CLI's record of a session: a line of facts about it, then a line for each message. A message that grew is written again whole
 * under the same id, so the last one counts. Lines that take messages back are not followed: what was said stays said.
 */
internal object GeminiTranscript : HostTranscript {
    override fun read(text: String): TranscriptChat {
        val messages = LinkedHashMap<String, JsonObject>()
        ChatRecord.lines(text).forEach { line -> line.word("id")?.let { messages[it] = line } }
        val record = ChatRecord("gemini")
        for (message in messages.values) {
            record.at(message.word("timestamp"))
            when (message.word("type")) {
                "user" -> {
                    val sent = words(message["content"]).orEmpty()
                    ADDED.findAll(sent).forEach { record.recollection(it.groupValues[1].replace("&lt;", "<").replace("&gt;", ">")) }
                    record.user(words(message["displayContent"]) ?: ADDED.replace(sent, "").trim())
                }
                "gemini" -> {
                    message.objects("thoughts").forEach { thought -> record.thinking(listOfNotNull(thought.word("subject"), thought.word("description")).joinToString("\n")) }
                    record.agent(words(message["content"]))
                    message.objects("toolCalls").forEach { call ->
                        record.action(call.word("name"), call["args"] as? JsonObject ?: JsonObject(emptyMap()), result(call["result"]), call.word("status") == "error")
                    }
                }
            }
        }
        return record.chat()
    }

    /** `chats/<session>/<agent>.jsonl`, beside the session's own file in `chats/`. */
    override fun agentsOf(session: String, transcript: File): List<File> =
        transcript.resolveSibling(session).listFiles { f -> f.name.endsWith(".jsonl") }.orEmpty().sortedBy { it.name }

    /** Text, one part or a list of parts, as the Gemini API has them. */
    private fun words(content: JsonElement?): String? = when (content) {
        null, JsonNull -> null
        is JsonArray -> content.mapNotNull(::words).joinToString("\n")
        is JsonObject -> content.word("text") ?: if ("inlineData" in content || "fileData" in content) "[file]" else null
        is JsonPrimitive -> content.content
    }?.ifBlank { null }

    /** What a tool answered; null while it has not. */
    private fun result(content: JsonElement?): String? {
        if (content == null || content is JsonNull) return null
        return (content as? JsonArray ?: JsonArray(listOf(content))).joinToString("\n") { part ->
            val response = ((part as? JsonObject)?.get("functionResponse") as? JsonObject)?.get("response") as? JsonObject
            if (response == null) words(part).orEmpty() else response.word("output") ?: response.word("error") ?: response.toString()
        }
    }

    /** What a hook added to a prompt, inside the prompt. */
    private val ADDED = Regex("""<hook_context>(.*?)</hook_context>""", RegexOption.DOT_MATCHES_ALL)
}
