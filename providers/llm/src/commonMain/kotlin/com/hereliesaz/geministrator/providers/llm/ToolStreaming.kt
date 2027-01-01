package com.hereliesaz.geministrator.providers.llm

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * One tool turn's stream put back into the reply the same service gives whole, so one reader ([AnthropicToolWire.turn] and its
 * peers) checks both kinds and replays both the same way: signatures and encrypted reasoning go back as they came. Reasoning and
 * text are reported as they arrive; a tool call is only read once the turn is over.
 */
internal interface TurnAssembler {
    /** One event's data. */
    suspend fun accept(data: String)

    /** The whole reply, once the stream has ended; throws when it was cut off. */
    suspend fun reply(): JsonObject
}

/** POSTs [body] and reads the streamed turn through [assembler]; a service that answers whole, as plain JSON, is read as it is. */
internal suspend fun HttpClient.streamToolTurn(
    url: String,
    body: JsonObject,
    operation: String,
    assembler: TurnAssembler,
    configureHeaders: HttpRequestBuilder.() -> Unit,
): JsonObject {
    var whole: JsonObject? = null
    postServerSentEvents(
        url = url,
        operation = operation,
        configure = {
            configureHeaders()
            setBody(TextContent(body.toString(), ContentType.Application.Json))
        },
        onWholeReply = { text ->
            whole = streamJson.parseToJsonElement(text) as? JsonObject ?: error("Unable to $operation: the response was not a JSON object")
        },
    ) { _, data -> assembler.accept(data) }
    return whole ?: assembler.reply()
}

private fun eventOf(data: String): JsonObject = streamJson.parseToJsonElement(data) as? JsonObject ?: JsonObject(emptyMap())

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.int(name: String): Int? = (this[name] as? JsonPrimitive)?.intOrNull

private fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject

private fun JsonObject.objects(name: String): List<JsonObject> = (this[name] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

private fun errorWords(error: JsonElement, data: String): String = (error as? JsonObject)?.string("message") ?: data.take(300)

/**
 * Claude Messages. Each content block is its `content_block_start` with its deltas added: text, thinking, the thinking block's
 * signature, a tool call's input as partial JSON. A `redacted_thinking` block arrives whole.
 * https://platform.claude.com/docs/en/build-with-claude/streaming
 */
internal class AnthropicTurnAssembler(private val onChunk: suspend (TextGenerationChunk) -> Unit) : TurnAssembler {
    private class Block(val start: JsonObject) {
        val appended = mutableMapOf<String, StringBuilder>()
        val input = StringBuilder()
        val citations = mutableListOf<JsonElement>()

        fun append(field: String, piece: String) {
            appended.getOrPut(field) { StringBuilder(start.string(field).orEmpty()) }.append(piece)
        }
    }

    private val blocks = mutableMapOf<Int, Block>()
    private val usage = mutableMapOf<String, JsonElement>()
    private var stopReason: String? = null
    private var stopped = false
    private var thought = false

    override suspend fun accept(data: String) {
        val event = eventOf(data)
        when (event.string("type")) {
            "message_start" -> count(event.obj("message")?.obj("usage"))
            "content_block_start" -> {
                val index = event.int("index") ?: return
                val block = event.obj("content_block") ?: return
                blocks[index] = Block(block)
                if (block.string("type") == "thinking" && thought) onChunk(TextGenerationChunk.Thinking("\n\n"))
            }
            "content_block_delta" -> {
                val block = blocks[event.int("index") ?: return] ?: return
                val delta = event.obj("delta") ?: return
                when (delta.string("type")) {
                    "thinking_delta" -> delta.string("thinking")?.takeIf(String::isNotEmpty)?.let {
                        block.append("thinking", it)
                        thought = true
                        onChunk(TextGenerationChunk.Thinking(it))
                    }
                    "text_delta" -> delta.string("text")?.takeIf(String::isNotEmpty)?.let {
                        block.append("text", it)
                        onChunk(TextGenerationChunk.Text(it))
                    }
                    "signature_delta" -> block.append("signature", delta.string("signature").orEmpty())
                    "input_json_delta" -> block.input.append(delta.string("partial_json").orEmpty())
                    "citations_delta" -> delta["citation"]?.let { block.citations += it }
                }
            }
            "message_delta" -> {
                event.obj("delta")?.string("stop_reason")?.let { stopReason = it }
                count(event.obj("usage"))
            }
            "message_stop" -> stopped = true
            "error" -> error("Claude stream error: ${errorWords(event["error"] ?: JsonNull, data)}")
        }
    }

    /** `message_start` counts the input and `message_delta` the output; a later count of the same thing replaces the earlier. */
    private fun count(more: JsonObject?) {
        more?.forEach { (key, value) -> if (value !is JsonNull) usage[key] = value }
    }

    override suspend fun reply(): JsonObject {
        requireStreamTerminated(stopped, "Claude")
        val content = blocks.entries.sortedBy { it.key }.mapNotNull { finished(it.value) }
        return buildJsonObject {
            put("content", JsonArray(content))
            stopReason?.let { put("stop_reason", it) }
            put("usage", JsonObject(usage))
        }
    }

    private fun finished(block: Block): JsonObject? {
        val fields = block.start.toMutableMap()
        block.appended.forEach { (field, value) -> fields[field] = JsonPrimitive(value.toString()) }
        if (block.citations.isNotEmpty()) fields["citations"] = JsonArray(block.citations)
        if (block.input.isNotEmpty()) {
            val input = runCatching { streamJson.parseToJsonElement(block.input.toString()) as? JsonObject }.getOrNull()
            // A turn cut off at the token limit is refused by the reader before its call is looked at.
            if (input == null && stopReason != "max_tokens") error("Claude stream ended a tool call with arguments that are not a JSON object")
            fields["input"] = input ?: JsonObject(emptyMap())
        }
        val finished = JsonObject(fields)
        // The service refuses an empty text block sent back to it.
        val empty = finished.string("type") == "text" && finished.string("text").isNullOrEmpty() && block.citations.isEmpty()
        return finished.takeUnless { empty }
    }
}

/**
 * OpenAI and xAI Responses. The last event carries the response; the output items are taken from `response.output_item.done`,
 * which is where a reasoning item's `encrypted_content` is complete.
 * https://developers.openai.com/api/reference/resources/responses/streaming-events
 */
internal class ResponsesTurnAssembler(private val onChunk: suspend (TextGenerationChunk) -> Unit) : TurnAssembler {
    private val items = mutableMapOf<Int, JsonObject>()
    private var last: JsonObject? = null
    private var thought = false

    override suspend fun accept(data: String) {
        val event = eventOf(data)
        when (val type = event.string("type")) {
            "response.reasoning_summary_text.delta" -> event.string("delta")?.takeIf(String::isNotEmpty)?.let {
                thought = true
                onChunk(TextGenerationChunk.Thinking(it))
            }
            "response.reasoning_summary_part.done" -> if (thought) onChunk(TextGenerationChunk.Thinking("\n\n"))
            "response.output_text.delta" -> event.string("delta")?.takeIf(String::isNotEmpty)?.let { onChunk(TextGenerationChunk.Text(it)) }
            "response.output_item.done" -> event.obj("item")?.let { items[event.int("output_index") ?: items.size] = it }
            "response.completed", "response.incomplete", "response.failed" ->
                last = event.obj("response") ?: error("OpenAI stream ended with $type and no response")
            "error" -> error("OpenAI stream error: ${event.string("message") ?: data.take(300)}")
        }
    }

    override suspend fun reply(): JsonObject {
        requireStreamTerminated(last != null, "OpenAI")
        val response = checkNotNull(last)
        val listed = (response["output"] as? JsonArray)?.size ?: 0
        if (items.isEmpty() || items.size < listed) return response
        return JsonObject(response + ("output" to JsonArray(items.entries.sortedBy { it.key }.map { it.value })))
    }
}

/**
 * Gemini `streamGenerateContent`. Each chunk carries whole parts. A part with a thought signature is kept exactly as it came,
 * in its place, even when its text is empty; only plain text split across chunks is joined. Thought summaries are shown and
 * not sent back, unless signed.
 * https://ai.google.dev/gemini-api/docs/generate-content/thought-signatures
 */
internal class GeminiTurnAssembler(private val onChunk: suspend (TextGenerationChunk) -> Unit) : TurnAssembler {
    private val parts = mutableListOf<JsonObject>()
    private var usage: JsonObject? = null
    private var finishReason: String? = null

    override suspend fun accept(data: String) {
        val chunk = eventOf(data)
        chunk["error"]?.takeIf { it !is JsonNull }?.let { error("Gemini stream error: ${errorWords(it, data)}") }
        chunk.obj("usageMetadata")?.let { usage = it }
        val candidate = chunk.objects("candidates").firstOrNull() ?: return
        candidate.string("finishReason")?.let { finishReason = it }
        candidate.obj("content")?.objects("parts")?.forEach { part ->
            val thought = (part["thought"] as? JsonPrimitive)?.contentOrNull == "true"
            part.string("text")?.takeIf(String::isNotEmpty)?.let {
                onChunk(if (thought) TextGenerationChunk.Thinking(it) else TextGenerationChunk.Text(it))
            }
            keep(part, thought)
        }
    }

    private fun keep(part: JsonObject, thought: Boolean) {
        if (thought && "thoughtSignature" !in part) return
        if (!part.isPlainText()) {
            parts += part
            return
        }
        val text = part.string("text").orEmpty()
        if (text.isEmpty()) return
        val before = parts.lastOrNull()
        if (before != null && before.isPlainText()) {
            parts[parts.lastIndex] = buildJsonObject { put("text", before.string("text").orEmpty() + text) }
        } else {
            parts += part
        }
    }

    private fun JsonObject.isPlainText(): Boolean = keys == setOf("text")

    override suspend fun reply(): JsonObject {
        requireStreamTerminated(finishReason != null, "Gemini")
        return buildJsonObject {
            putJsonArray("candidates") {
                add(
                    buildJsonObject {
                        putJsonObject("content") {
                            put("role", "model")
                            put("parts", JsonArray(parts))
                        }
                        put("finishReason", finishReason)
                    },
                )
            }
            usage?.let { put("usageMetadata", it) }
        }
    }
}

/**
 * OpenAI-compatible Chat Completions. A tool call arrives in pieces: by `index` where the service gives one (some do not, and
 * some give every call the same one, so a new `id` starts a new call), its arguments as pieces of one string. Fields this client
 * does not know, such as `extra_content` with a thought signature, go back with the call.
 * https://developers.openai.com/api/reference/resources/chat/subresources/completions/streaming-events/
 */
internal class CompatibleTurnAssembler(private val onChunk: suspend (TextGenerationChunk) -> Unit) : TurnAssembler {
    private class Call(val index: Int?) {
        val fields = mutableMapOf<String, JsonElement>()
        val function = mutableMapOf<String, JsonElement>()
        val arguments = StringBuilder()
        var wholeArguments: JsonObject? = null
        val id: String? get() = (fields["id"] as? JsonPrimitive)?.contentOrNull
        val name: String? get() = (function["name"] as? JsonPrimitive)?.contentOrNull
    }

    private val calls = mutableListOf<Call>()
    private val content = StringBuilder()
    private val reasoningContent = StringBuilder()
    private val reasoningDetails = mutableListOf<JsonElement>()
    private val splitter = ThinkTagSplitter()
    private var usage: JsonObject? = null
    private var finishReason: String? = null
    private var done = false

    override suspend fun accept(data: String) {
        if (data.trim() == "[DONE]") {
            done = true
            return
        }
        val chunk = eventOf(data)
        chunk["error"]?.takeIf { it !is JsonNull }?.let { error("Compatible chat stream error: ${errorWords(it, data)}") }
        chunk.obj("usage")?.let { usage = it }
        val choice = chunk.objects("choices").firstOrNull() ?: return
        choice.string("finish_reason")?.let { finishReason = it }
        val delta = choice.obj("delta") ?: return
        val replayed = delta.string("reasoning_content")
        replayed?.let { reasoningContent.append(it) }
        (replayed ?: delta.string("reasoning"))?.takeIf(String::isNotEmpty)?.let { onChunk(TextGenerationChunk.Thinking(it)) }
        (delta["reasoning_details"] as? JsonArray)?.let { reasoningDetails.addAll(it) }
        delta.string("content")?.takeIf(String::isNotEmpty)?.let { piece ->
            content.append(piece)
            splitter.accept(piece).forEach { onChunk(it) }
        }
        delta.objects("tool_calls").forEach(::merge)
    }

    private fun merge(piece: JsonObject) {
        val index = piece.int("index")
        val id = piece.string("id")?.takeIf(String::isNotBlank)
        val function = piece.obj("function")
        val name = function?.string("name")?.takeIf(String::isNotEmpty)
        val open = when {
            index != null -> calls.lastOrNull { it.index == index }?.takeIf { id == null || it.id == null || it.id == id }
            id != null -> calls.lastOrNull { it.id == id }
            else -> calls.lastOrNull()?.takeIf { name == null || it.name == null }
        }
        val call = open ?: Call(index).also { calls += it }
        piece.forEach { (key, value) ->
            if (key != "index" && key != "function" && key != "id" && value !is JsonNull) call.fields[key] = value
        }
        if (id != null) call.fields["id"] = JsonPrimitive(id)
        function?.forEach { (key, value) ->
            when {
                value is JsonNull -> Unit
                key == "arguments" -> {
                    if (value is JsonObject) call.wholeArguments = value else call.arguments.append((value as? JsonPrimitive)?.content.orEmpty())
                }
                key == "name" -> if (name != null) call.function[key] = value
                else -> call.function[key] = value
            }
        }
    }

    override suspend fun reply(): JsonObject {
        splitter.finish().forEach { onChunk(it) }
        requireStreamTerminated(done || finishReason != null, "Compatible chat")
        val message = buildJsonObject {
            put("role", "assistant")
            put("content", if (content.isEmpty()) JsonNull else JsonPrimitive(content.toString()))
            if (reasoningContent.isNotEmpty()) put("reasoning_content", reasoningContent.toString())
            if (reasoningDetails.isNotEmpty()) put("reasoning_details", JsonArray(reasoningDetails))
            if (calls.isNotEmpty()) {
                putJsonArray("tool_calls") {
                    calls.forEach { call ->
                        val arguments = call.wholeArguments ?: JsonPrimitive(call.arguments.toString().ifEmpty { "{}" })
                        add(JsonObject(call.fields + ("function" to JsonObject(call.function + ("arguments" to arguments)))))
                    }
                }
            }
        }
        return buildJsonObject {
            putJsonArray("choices") {
                add(
                    buildJsonObject {
                        put("message", message)
                        finishReason?.let { put("finish_reason", it) }
                    },
                )
            }
            usage?.let { put("usage", it) }
        }
    }
}
