package com.hereliesaz.geministrator.cli

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Codex's record of a session, its rollout file: `{timestamp, type, payload}` a line. What the model was sent and what it answered are
 * `response_item` lines. Those with the user's role also carry what Codex itself puts in front of the model, so the user's own words are
 * taken from the event that Codex writes for them.
 */
internal object CodexTranscript : HostTranscript {
    override fun read(text: String): TranscriptChat {
        val lines = ChatRecord.lines(text)
        val meta = lines.firstOrNull { it.word("type") == "session_meta" }?.payload()
        // A subagent's file may begin with a copy of what its parent had in view.
        val from = (meta?.get("subagent_history_start_ordinal") as? JsonPrimitive)?.longOrNull ?: 0L
        val own = lines.filter { ((it["ordinal"] as? JsonPrimitive)?.longOrNull ?: from) >= from }
        val items = own.filter { it.word("type") == "response_item" }.mapNotNull { it.payload() }
        val results = HashMap<String, JsonObject>()
        items.filter(::isResult).forEach { item -> item.word("call_id")?.let { results[it] = item } }
        val called = items.filter(::isCall).mapNotNullTo(HashSet()) { it.word("call_id") }

        val record = ChatRecord("codex")
        for (line in own) {
            record.at(line.word("timestamp"))
            val item = line.payload() ?: continue
            when (line.word("type")) {
                "event_msg" -> record.user(usersTexts(line).joinToString("\n"))
                "compacted" -> record.summary(item.word("message"))
                "response_item" -> when {
                    item.word("type") == "message" -> message(record, item)
                    // The task a parent gives its subagent is what a user's prompt is to a session.
                    item.word("type") == "agent_message" -> words(item).let { if (meta?.word("parent_thread_id") != null && !record.hasPrompt) record.user(it) else record.agent(it) }
                    item.word("type") == "reasoning" -> record.thinking((item.objects("summary") + item.objects("content")).mapNotNull { it.word("text") }.joinToString("\n\n"))
                    isCall(item) -> {
                        val result = results[item.word("call_id")]?.let { ChatRecord.plain(it["output"] ?: it["tools"]) }
                        record.action(name(item), given(item), result, result != null && FAILED.containsMatchIn(result))
                    }
                    isResult(item) && item.word("call_id") !in called -> record.result(ChatRecord.plain(item["output"] ?: item["tools"]))
                }
            }
        }
        return record.chat()
    }

    override fun forkedFrom(line: JsonObject): String? = line.takeIf { it.word("type") == "session_meta" }?.payload()?.word("forked_from_id")

    /**
     * What the model answered, and what memory added to a prompt. The rest of what it was sent is the user's words, banked from their
     * event, and Codex's own instructions, which are not banked.
     */
    private fun message(record: ChatRecord, item: JsonObject) {
        val words = words(item)
        if (item.word("role") == "assistant") record.agent(words) else record.recollection(words)
    }

    /** What the user wrote, from the event Codex keeps for it: one shape in a file of whole turns, another in a file read in pages. */
    private fun usersTexts(line: JsonObject): List<String> {
        val event = line.payload()?.takeIf { line.word("type") == "event_msg" } ?: return emptyList()
        return when (event.word("type")) {
            "user_message" -> listOfNotNull(event.word("message"))
            "item_completed" -> (event["item"] as? JsonObject)?.takeIf { it.word("type") == "UserMessage" }
                ?.objects("content").orEmpty().map { it.word("text") ?: "[${it.word("type")}]" }
            else -> emptyList()
        }
    }

    private fun words(item: JsonObject): String = ChatRecord.plain(item["content"])

    private fun isCall(item: JsonObject): Boolean = item.word("type").orEmpty().endsWith("_call")

    private fun isResult(item: JsonObject): Boolean = item.word("type").orEmpty().endsWith("_output")

    private fun name(call: JsonObject): String =
        listOfNotNull(call.word("namespace"), call.word("name") ?: call.word("type")?.removeSuffix("_call")).joinToString(".")

    /** What a tool was called with: `arguments` is JSON in a string for a function, `input` is free text, `action` is an object. */
    private fun given(call: JsonObject): JsonObject {
        val sent = call["arguments"] ?: call["action"] ?: call["input"] ?: return JsonObject(emptyMap())
        if (sent is JsonObject) return sent
        val text = ChatRecord.plain(sent)
        return runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: JsonObject(mapOf("input" to JsonPrimitive(text)))
    }

    /** Codex keeps no flag for a command that failed; it writes the exit code above the output. */
    private val FAILED = Regex("""\A(?:(?!Output:).*\n){0,5}(?:Exit code: |Process exited with code )-?[1-9]""")

    private fun JsonObject.payload(): JsonObject? = this["payload"] as? JsonObject
}
