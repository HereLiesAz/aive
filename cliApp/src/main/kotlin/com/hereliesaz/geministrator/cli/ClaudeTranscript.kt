package com.hereliesaz.geministrator.cli

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Claude Code's record of a session: the messages of the model's API, one a line, among lines of the host's own. */
internal object ClaudeTranscript : HostTranscript {
    override fun read(text: String): TranscriptChat {
        val lines = ChatRecord.lines(text)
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
        val record = ChatRecord("claude-code")
        for (line in lines) {
            record.at(line.word("timestamp"))
            when (line.word("type")) {
                "user" -> {
                    val said = spoken(line)
                    // A line the host marks as its own is its instructions to the model, which are not banked.
                    when {
                        line.flag("isCompactSummary") -> record.summary(said)
                        !line.flag("isMeta") -> record.user(said)
                    }
                    blocks(line).filter { it.word("type") == "tool_result" && it.word("tool_use_id") !in called }.forEach { record.result(ChatRecord.plain(it["content"])) }
                }
                "assistant" -> if (message(line)?.get("content") is JsonPrimitive) {
                    record.agent(spoken(line))
                } else blocks(line).forEach { block ->
                    when (block.word("type")) {
                        "text" -> record.agent(block.word("text"))
                        "thinking" -> record.thinking(block.word("thinking"))
                        "tool_use" -> {
                            val result = results[block.word("id")]
                            record.action(
                                block.word("name"), block["input"] as? JsonObject ?: JsonObject(emptyMap()),
                                result?.let { ChatRecord.plain(it["content"]) }, result?.flag("is_error") == true,
                            )
                        }
                    }
                }
                "attachment" -> (line["attachment"] as? JsonObject)?.takeIf { it.word("type") == "hook_additional_context" }
                    ?.let { record.recollection(ChatRecord.plain(it["content"])) }
            }
        }
        return record.chat()
    }

    /** The host writes it into the lines it copied. */
    override fun forkedFrom(line: JsonObject): String? = (line["forkedFrom"] as? JsonObject)?.word("sessionId")

    private fun message(line: JsonObject): JsonObject? = line["message"] as? JsonObject

    private fun blocks(line: JsonObject): List<JsonObject> = message(line)?.objects("content").orEmpty()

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
}
