package com.hereliesaz.geministrator.control

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** What a collective turn gave back: the stored conversation and the answer, if any. Usage is never invented, so there is none. */
data class CollectiveChatReply(val conversationId: String, val answer: String?, val unavailable: List<String> = emptyList())

/** One parsed `POST /v1/chat/completions`: the question to put to the collective and where it is kept. */
data class OpenAiChatCall(val question: String, val conversationId: String?, val stream: Boolean)

/**
 * The server side of an OpenAI-compatible chat API over the collective (docs/MCP.md). PURE: parsing and
 * rendering only; [ControlApi] does the auth, and [ControlHost.collectiveChat] runs the advisory-only turn.
 * (The client DTOs in OpenAiCompatibleChatApi are private to the provider module, so this works on [JsonObject]s
 * and holds no second copy of them.)
 *
 * A request cannot widen anything: `tools`, `functions` and their choice fields are refused, not ignored; only the
 * last user message is the question, because the host keeps the conversation history, never the caller.
 */
object OpenAiCompat {
    const val MODEL_ID = "aive-collective"
    const val MAX_QUESTION = 1500
    private val json = Json { ignoreUnknownKeys = true }
    private val refusedFields = listOf("tools", "functions", "tool_choice", "function_call")

    fun parseChatRequest(body: String): OpenAiChatCall {
        val root = try {
            json.parseToJsonElement(body) as? JsonObject ?: bad("The body must be a JSON object")
        } catch (e: ControlException) {
            throw e
        } catch (_: Exception) {
            bad("The body is not valid JSON")
        }
        for (field in refusedFields) {
            val value = root[field]
            if (value != null && value !is JsonNull && !(value is JsonArray && value.isEmpty())) {
                bad("$field is not supported: the collective answers as advice only and a request cannot grant tools")
            }
        }
        (root["model"] as? JsonPrimitive)?.contentOrNull?.let { if (it != MODEL_ID) bad("Unknown model '$it'; use $MODEL_ID") }
        val messages = root["messages"] as? JsonArray ?: bad("messages is required")
        val question = messages.asReversed().firstNotNullOfOrNull { m ->
            val o = m as? JsonObject ?: return@firstNotNullOfOrNull null
            if ((o["role"] as? JsonPrimitive)?.contentOrNull != "user") null else contentText(o["content"])
        }?.trim().orEmpty()
        if (question.isEmpty()) bad("messages needs a user message with text")
        if (question.length > MAX_QUESTION) bad("The user message is longer than $MAX_QUESTION characters")
        val stream = (root["stream"] as? JsonPrimitive)?.contentOrNull == "true"
        val user = (root["user"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return OpenAiChatCall(question, user, stream)
    }

    /** A string, or an array of `{"type":"text","text":..}` parts; anything else (images, audio) is not text. */
    private fun contentText(content: JsonElement?): String? = when (content) {
        is JsonPrimitive -> content.contentOrNull
        is JsonArray -> content.mapNotNull { part ->
            val o = part as? JsonObject
            if ((o?.get("type") as? JsonPrimitive)?.contentOrNull == "text") (o["text"] as? JsonPrimitive)?.contentOrNull else null
        }.joinToString("\n").ifEmpty { null }
        else -> null
    }

    fun modelsJson(created: Long): String = buildJsonObject {
        put("object", "list")
        put("data", buildJsonArray {
            add(buildJsonObject {
                put("id", MODEL_ID)
                put("object", "model")
                put("created", created)
                put("owned_by", "the-aive")
            })
        })
    }.toString()

    fun completionJson(id: String, created: Long, reply: CollectiveChatReply): String = buildJsonObject {
        put("id", id)
        put("object", "chat.completion")
        put("created", created)
        put("model", MODEL_ID)
        put("choices", buildJsonArray {
            add(buildJsonObject {
                put("index", 0)
                put("message", buildJsonObject {
                    put("role", "assistant")
                    put("content", reply.answer.orEmpty())
                })
                put("finish_reason", "stop")
            })
        })
        // No `usage`: the collective does not report token counts and none are made up.
        put("aive_conversation", reply.conversationId)
    }.toString()

    /** The SSE body: a role chunk, one content chunk (the answer arrives whole), a stop chunk, then `[DONE]`. */
    fun sseLines(id: String, created: Long, reply: CollectiveChatReply): List<String> {
        fun chunk(delta: JsonObject, finish: String?, extra: Boolean = false) = "data: " + buildJsonObject {
            put("id", id)
            put("object", "chat.completion.chunk")
            put("created", created)
            put("model", MODEL_ID)
            put("choices", buildJsonArray {
                add(buildJsonObject {
                    put("index", 0)
                    put("delta", delta)
                    put("finish_reason", finish?.let { JsonPrimitive(it) } ?: JsonNull)
                })
            })
            if (extra) put("aive_conversation", reply.conversationId)
        }.toString() + "\n\n"
        return listOf(
            chunk(buildJsonObject { put("role", "assistant") }, null),
            chunk(buildJsonObject { put("content", reply.answer.orEmpty()) }, null),
            chunk(JsonObject(emptyMap()), "stop", extra = true),
            "data: [DONE]\n\n",
        )
    }

    const val KEEPALIVE_MILLIS = 5_000L

    /**
     * Streams one chat turn to [emit] (a sink that flushes each chunk and throws when the client is gone).
     * The turn ([produce]) runs in its own job. An SSE comment goes out first and every [keepaliveMillis] while it
     * runs, so a disconnect is noticed by a failed write and cancels the job, never leaving the collective running
     * for nobody. The collective answers whole, so the answer is one content chunk, flushed, then `[DONE]`.
     * A failed turn after the headers went out is sent as a final error event.
     */
    suspend fun streamChat(
        id: String, created: Long, emit: suspend (String) -> Unit, keepaliveMillis: Long = KEEPALIVE_MILLIS,
        produce: suspend () -> CollectiveChatReply,
    ) = coroutineScope {
        // The failure is a value, not the job's: a failed child would otherwise cancel this scope and rethrow past the error event.
        val work = async { runCatching { produce() } }
        try {
            emit(": open\n\n")
            var outcome: Result<CollectiveChatReply>? = null
            while (outcome == null) {
                outcome = withTimeoutOrNull(keepaliveMillis) { work.await() }
                if (outcome == null) emit(": keepalive\n\n")
            }
            val reply = outcome.getOrElse { failure ->
                if (failure is CancellationException) throw failure
                val code = if (failure is ControlException) failure.code else ControlErrorCode.Internal
                val message = if (failure is ControlException) failure.message else "The app could not complete this request"
                emit("data: " + errorJson(code, message) + "\n\n")
                emit("data: [DONE]\n\n")
                return@coroutineScope
            }
            if (reply.answer.isNullOrBlank()) {
                val why = reply.unavailable.joinToString().ifEmpty { "no participant answered" }
                emit("data: " + errorJson(ControlErrorCode.Unavailable, "The collective could not answer: $why") + "\n\n")
                emit("data: [DONE]\n\n")
            } else {
                sseLines(id, created, reply).forEach { emit(it) }
            }
        } catch (t: Throwable) {
            work.cancel()
            throw t
        }
    }

    /** OpenAI's own error shape, so a stock client shows the message. */
    fun errorJson(code: ControlErrorCode, message: String): String = buildJsonObject {
        put("error", buildJsonObject {
            put("message", message)
            put("type", code.wire)
            put("code", code.wire)
        })
    }.toString()

    private fun bad(message: String): Nothing = controlError(ControlErrorCode.InvalidArgument, message)
}
