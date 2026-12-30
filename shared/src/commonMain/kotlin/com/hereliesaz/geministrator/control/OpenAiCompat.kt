package com.hereliesaz.geministrator.control

import kotlinx.coroutines.CancellationException
import com.hereliesaz.geministrator.queen.ReportedTokens
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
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

/**
 * What a collective turn gave back: the stored conversation, the answer, if any, and the tokens of every model call the turn made.
 * [usage] is null when any of those calls did not report its own: a total is never guessed.
 */
data class CollectiveChatReply(
    val conversationId: String,
    val answer: String?,
    val unavailable: List<String> = emptyList(),
    val usage: ReportedTokens? = null,
)

/** One parsed `POST /v1/chat/completions`: the question to put to the collective and where it is kept. */
data class OpenAiChatCall(val question: String, val conversationId: String?, val stream: Boolean, val includeUsage: Boolean = false)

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
        val options = root["stream_options"] as? JsonObject
        val includeUsage = (options?.get("include_usage") as? JsonPrimitive)?.contentOrNull == "true"
        return OpenAiChatCall(question, user, stream, includeUsage)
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
        // Left out when a call did not report its tokens: a total is never made up.
        reply.usage?.let { put("usage", usageJson(it)) }
        put("aive_conversation", reply.conversationId)
    }.toString()

    /** One SSE chunk: [delta] and [finish], and nulls in `usage` when the caller asked for usage, as OpenAI sends them. */
    private fun chunk(id: String, created: Long, delta: JsonObject, finish: String?, includeUsage: Boolean, conversationId: String? = null) =
        "data: " + buildJsonObject {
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
            if (includeUsage) put("usage", JsonNull)
            if (conversationId != null) put("aive_conversation", conversationId)
        }.toString() + "\n\n"

    /** The chunk that carries the token counts: no choices, sent last, and only to a caller that asked with `stream_options.include_usage`. */
    private fun usageChunk(id: String, created: Long, usage: ReportedTokens) = "data: " + buildJsonObject {
        put("id", id)
        put("object", "chat.completion.chunk")
        put("created", created)
        put("model", MODEL_ID)
        put("choices", buildJsonArray { })
        put("usage", usageJson(usage))
    }.toString() + "\n\n"

    private fun usageJson(usage: ReportedTokens): JsonObject = buildJsonObject {
        put("prompt_tokens", usage.input)
        put("completion_tokens", usage.output)
        put("total_tokens", usage.input + usage.output)
    }

    const val KEEPALIVE_MILLIS = 5_000L
    private const val DONE = "data: [DONE]\n\n"

    /** What the turn has written so far, and whether it has ended. */
    private data class Written(val text: String = "", val ended: Boolean = false)

    /**
     * Streams one chat turn to [emit] (a sink that flushes each chunk and throws when the client is gone).
     * The turn ([produce]) runs in its own job and is given a function that takes the answer so far; what is new in it is sent as
     * a content chunk. The participants' deliberation comes first and is not sent, so an SSE comment goes out at the start and
     * every [keepaliveMillis] of silence: a disconnect is noticed by a failed write and cancels the job, never leaving the
     * collective running for nobody. The rest of the finished answer follows, then a stop chunk, the token counts if they were
     * asked for and are known, and `[DONE]`. A turn that fails after the headers went out is sent as a final error event.
     */
    suspend fun streamChat(
        id: String, created: Long, emit: suspend (String) -> Unit, includeUsage: Boolean = false, keepaliveMillis: Long = KEEPALIVE_MILLIS,
        produce: suspend (onAnswerSoFar: suspend (String) -> Unit) -> CollectiveChatReply,
    ) = coroutineScope {
        val written = MutableStateFlow(Written())
        // The failure is a value, not the job's: a failed child would otherwise cancel this scope and rethrow past the error event.
        val work = async {
            runCatching { produce { soFar -> written.value = Written(soFar) } }
                .also { written.update { it.copy(ended = true) } }
        }
        var sent = 0
        suspend fun content(text: String) {
            if (text.length <= sent) return
            if (sent == 0) emit(chunk(id, created, buildJsonObject { put("role", "assistant") }, null, includeUsage))
            emit(chunk(id, created, buildJsonObject { put("content", text.substring(sent)) }, null, includeUsage))
            sent = text.length
        }
        try {
            emit(": open\n\n")
            while (true) {
                val now = withTimeoutOrNull(keepaliveMillis) { written.first { it.ended || it.text.length > sent } }
                if (now == null) {
                    emit(": keepalive\n\n")
                    continue
                }
                if (now.ended) break
                content(now.text)
            }
            val reply = work.await().getOrElse { failure ->
                if (failure is CancellationException) throw failure
                val code = if (failure is ControlException) failure.code else ControlErrorCode.Internal
                val message = if (failure is ControlException) failure.message else "The app could not complete this request"
                emit("data: " + errorJson(code, message) + "\n\n")
                emit(DONE)
                return@coroutineScope
            }
            if (reply.answer.isNullOrBlank()) {
                val why = reply.unavailable.joinToString().ifEmpty { "no participant answered" }
                emit("data: " + errorJson(ControlErrorCode.Unavailable, "The collective could not answer: $why") + "\n\n")
            } else {
                content(reply.answer)
                emit(chunk(id, created, JsonObject(emptyMap()), "stop", includeUsage, reply.conversationId))
                if (includeUsage && reply.usage != null) emit(usageChunk(id, created, reply.usage))
            }
            emit(DONE)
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
