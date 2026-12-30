package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.WebVendor
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.random.Random

/** The route of a site that has no private one: always refused, so the page is asked. */
private object PageOnlyRoute : WebPrivateRoute {
    override suspend fun ask(prompt: String, cookies: String, model: String?): String = throw WebRouteRefused("no private route")
}

/**
 * The site's own chat service, spoken the way its web page speaks it, with the keeper's session cookies. None of these is a documented API:
 * each is what the site's page does today, written from how the unofficial clients for them work, and NOT verified against the live sites
 * (no account here). A site that changes, or asks for a check a program cannot pass (a bot challenge, a proof of work), makes a route refuse,
 * and the ask falls back to the page ([WebChatDriver]). Every route asks one question in one throw-away conversation and deletes it where the
 * site lets it.
 */
internal interface WebPrivateRoute {
    /** Whether the service takes a model's id with the question. Where it does not, a chosen model is picked on the page. */
    val takesModel: Boolean get() = false

    /**
     * The answer to [prompt], using [cookies] (a `Cookie` header value), from [model] (its id; null: the site's own choice). Throws
     * [WebRouteRefused] when the route cannot be used.
     */
    suspend fun ask(prompt: String, cookies: String, model: String? = null): String
}

internal object WebPrivateRoutes {
    fun forVendor(vendor: WebVendor, client: HttpClient, userAgent: String): WebPrivateRoute {
        val http = WebHttp(client, userAgent)
        return when (vendor) {
            WebVendor.Claude -> ClaudeWebRoute(http)
            WebVendor.ChatGpt -> ChatGptWebRoute(http)
            WebVendor.Gemini -> GeminiWebRoute(http)
            // No private route is written for these: the hidden page asks.
            WebVendor.Grok, WebVendor.Perplexity, WebVendor.Mistral, WebVendor.Kimi -> PageOnlyRoute
        }
    }
}

internal class WebReply(val status: Int, val body: String)

/** One HTTP exchange with a chat site: the session cookie and a browser's identity on it, nothing else. */
internal class WebHttp(private val client: HttpClient, private val userAgent: String) {
    suspend fun send(
        method: HttpMethod,
        url: String,
        cookies: String,
        origin: String,
        extraHeaders: Map<String, String> = emptyMap(),
        body: String? = null,
        bodyType: String = "application/json",
        accept: String = "application/json",
    ): WebReply {
        val response = client.request(url) {
            this.method = method
            header(HttpHeaders.Cookie, cookies)
            header(HttpHeaders.UserAgent, userAgent)
            header(HttpHeaders.Accept, accept)
            header(HttpHeaders.Origin, origin)
            header(HttpHeaders.Referrer, "$origin/")
            header(HttpHeaders.AcceptLanguage, "en-US,en;q=0.9")
            extraHeaders.forEach { (name, value) -> header(name, value) }
            if (body != null) {
                // The content type is set the way the client wants it set, not as a header.
                contentType(ContentType.parse(bodyType))
                setBody(body)
            }
        }
        return WebReply(response.status.value, response.bodyAsText())
    }
}

/**
 * What a status means for an ask: a refusal of the session (the site wants a sign-in or a check: try the page), a limit (say so, do not
 * retry through the page), or trouble at the site.
 */
internal fun WebReply.ensureOk(vendor: WebVendor, what: String) {
    when {
        status in 200..299 -> Unit
        status == 429 -> throw WebSessionUnavailable("${vendor.displayName} says too many requests (429): your plan's limit for now. ${body.take(160)}")
        status >= 500 -> throw WebSessionUnavailable("${vendor.displayName} is having trouble ($status) while it was asked to $what.")
        else -> throw WebRouteRefused("${vendor.displayName} answered $what with $status")
    }
}

private val json = Json { ignoreUnknownKeys = true }

private fun parseObject(text: String): JsonObject? = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()

private fun parseArray(text: String): JsonArray? = runCatching { json.parseToJsonElement(text).jsonArray }.getOrNull()

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

/** Server-sent events: the JSON object on each `data:` line, in order. Lines that are not JSON (`[DONE]`, comments) are left out. */
internal fun sseObjects(body: String): List<JsonObject> = body.lineSequence()
    .map { it.trim() }
    .filter { it.startsWith("data:") }
    .mapNotNull { parseObject(it.removePrefix("data:").trim()) }
    .toList()

private fun newUuid(): String {
    val bytes = Random.Default.nextBytes(16)
    bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte()
    bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
    val hex = bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
}

// --- Claude (claude.ai) ---------------------------------------------------------------------------------------------------------------

/**
 * claude.ai: list the organizations the session belongs to, open a conversation in the first, post the prompt to its completion and read the
 * event stream, then delete the conversation.
 */
internal class ClaudeWebRoute(private val http: WebHttp, private val newId: () -> String = ::newUuid) : WebPrivateRoute {
    override val takesModel: Boolean get() = true

    override suspend fun ask(prompt: String, cookies: String, model: String?): String {
        val organizations = http.send(HttpMethod.Get, "$BASE/api/organizations", cookies, BASE)
        organizations.ensureOk(WebVendor.Claude, "list its organizations")
        val org = organizationId(organizations.body) ?: throw WebRouteRefused("Claude listed no organization for this session")
        val conversation = newId()
        val chats = "$BASE/api/organizations/$org/chat_conversations"
        http.send(
            HttpMethod.Post, chats, cookies, BASE,
            body = buildJsonObject { put("uuid", conversation); put("name", "") }.toString(),
        ).ensureOk(WebVendor.Claude, "open a conversation")
        try {
            val reply = http.send(
                HttpMethod.Post, "$chats/$conversation/completion", cookies, BASE,
                body = buildJsonObject {
                    put("prompt", prompt)
                    if (model != null) put("model", model)
                    put("timezone", "UTC")
                    put("attachments", JsonArray(emptyList()))
                    put("files", JsonArray(emptyList()))
                }.toString(),
                accept = "text/event-stream",
            )
            reply.ensureOk(WebVendor.Claude, "answer")
            return claudeAnswer(reply.body) ?: throw WebRouteRefused("Claude's answer was not in a shape this route reads")
        } finally {
            // The throw-away conversation goes; if the site will not delete it, it stays in the keeper's history and nothing else breaks.
            runCatching { http.send(HttpMethod.Delete, "$chats/$conversation", cookies, BASE, body = "\"$conversation\"") }
        }
    }

    companion object {
        const val BASE = "https://claude.ai"

        /** The first organization uuid of `/api/organizations`, or null when the answer is not that list. */
        fun organizationId(body: String): String? =
            parseArray(body)?.firstNotNullOfOrNull { (it as? JsonObject)?.get("uuid").text() }
    }
}

/** The answer text of Claude's event stream: the older `completion` events and the newer `content_block_delta` ones both add to it; an error event raises. */
internal fun claudeAnswer(body: String): String? {
    val text = StringBuilder()
    for (event in sseObjects(body)) {
        when (event["type"].text()) {
            "completion" -> event["completion"].text()?.let(text::append)
            "content_block_delta" -> event["delta"]?.let { it as? JsonObject }?.get("text").text()?.let(text::append)
            "error" -> {
                val error = event["error"] as? JsonObject
                val said = error?.get("message").text() ?: "an error"
                val limit = error?.get("type").text()?.contains("rate_limit") == true
                throw WebSessionUnavailable("Claude: " + (if (limit) "too many requests (429): " else "") + said)
            }
        }
    }
    return text.toString().takeIf { it.isNotBlank() }
}

// --- ChatGPT (chatgpt.com) ------------------------------------------------------------------------------------------------------------

/**
 * chatgpt.com: the session endpoint gives a bearer token, the site's requirements endpoint a one-time token, and the conversation endpoint the
 * answer as an event stream. A site that asks for a proof of work or a human check cannot be answered here, so the route refuses and the page does it.
 */
internal class ChatGptWebRoute(private val http: WebHttp, private val newId: () -> String = ::newUuid) : WebPrivateRoute {
    override val takesModel: Boolean get() = true

    override suspend fun ask(prompt: String, cookies: String, model: String?): String {
        val session = http.send(HttpMethod.Get, "$BASE/api/auth/session", cookies, BASE)
        session.ensureOk(WebVendor.ChatGpt, "read the session")
        val token = parseObject(session.body)?.get("accessToken").text() ?: throw WebRouteRefused("ChatGPT shows this session as signed out")
        val bearer = mapOf("Authorization" to "Bearer $token")
        val requirements = http.send(HttpMethod.Post, "$BASE/backend-api/sentinel/chat-requirements", cookies, BASE, bearer, body = "{}")
        requirements.ensureOk(WebVendor.ChatGpt, "ask what it needs")
        val required = parseObject(requirements.body) ?: throw WebRouteRefused("ChatGPT's requirements were not in a shape this route reads")
        fun demanded(name: String) = (required[name] as? JsonObject)?.get("required")?.let { (it as? JsonPrimitive)?.booleanOrNull } == true
        if (demanded("proofofwork") || demanded("turnstile")) throw WebRouteRefused("ChatGPT asks for a check this route cannot pass")
        val pass = required["token"].text() ?: throw WebRouteRefused("ChatGPT gave no requirements token")
        val reply = http.send(
            HttpMethod.Post, "$BASE/backend-api/conversation", cookies, BASE,
            bearer + mapOf("openai-sentinel-chat-requirements-token" to pass),
            body = buildJsonObject {
                put("action", "next")
                put("messages", buildJsonArray {
                    add(buildJsonObject {
                        put("id", newId())
                        put("author", buildJsonObject { put("role", "user") })
                        put("content", buildJsonObject {
                            put("content_type", "text")
                            put("parts", buildJsonArray { add(JsonPrimitive(prompt)) })
                        })
                    })
                })
                put("parent_message_id", newId())
                put("model", model ?: "auto")
                put("timezone_offset_min", 0)
                // A temporary chat: kept out of the keeper's history and out of training.
                put("history_and_training_disabled", true)
            }.toString(),
            accept = "text/event-stream",
        )
        reply.ensureOk(WebVendor.ChatGpt, "answer")
        return chatGptAnswer(reply.body) ?: throw WebRouteRefused("ChatGPT's answer was not in a shape this route reads")
    }

    companion object {
        const val BASE = "https://chatgpt.com"
    }
}

/** The text of the last assistant message in ChatGPT's event stream (each event carries the whole message so far). */
internal fun chatGptAnswer(body: String): String? {
    var last: String? = null
    for (event in sseObjects(body)) {
        val message = event["message"] as? JsonObject ?: continue
        val role = ((message["author"] as? JsonObject)?.get("role")).text()
        if (role != "assistant") continue
        val content = message["content"] as? JsonObject ?: continue
        if (content["content_type"].text() != "text") continue
        val parts = (content["parts"] as? JsonArray)?.mapNotNull { it.text() }?.joinToString("") ?: continue
        if (parts.isNotBlank()) last = parts
    }
    return last
}

// --- Gemini (gemini.google.com) -------------------------------------------------------------------------------------------------------

/**
 * gemini.google.com: the app page carries a request token and a build label; the chat service takes one form post and answers in chunks of nested
 * arrays (the same service its page calls). The positions it reads are the ones the unofficial clients read; a change refuses the route.
 */
internal class GeminiWebRoute(private val http: WebHttp, private val requestId: () -> Int = { Random.nextInt(100_000, 999_999) }) : WebPrivateRoute {
    override suspend fun ask(prompt: String, cookies: String, model: String?): String {
        val page = http.send(HttpMethod.Get, "$BASE/app", cookies, BASE, accept = "text/html")
        page.ensureOk(WebVendor.Gemini, "open its app page")
        val token = pageValue(page.body, "SNlM0e") ?: throw WebRouteRefused("Gemini shows this session as signed out")
        val build = pageValue(page.body, "cfb2h")
        val inner = buildJsonArray {
            add(buildJsonArray { add(JsonPrimitive(prompt)) })
            add(kotlinx.serialization.json.JsonNull)
            add(buildJsonArray { })
        }.toString()
        val request = buildJsonArray {
            add(kotlinx.serialization.json.JsonNull)
            add(JsonPrimitive(inner))
        }.toString()
        val query = buildString {
            append("?rt=c&_reqid=").append(requestId())
            if (build != null) append("&bl=").append(percentEncode(build))
        }
        val reply = http.send(
            HttpMethod.Post, "$BASE/_/BardChatUi/data/assistant.lamda.BardFrontendService/StreamGenerate$query", cookies, BASE,
            mapOf("X-Same-Domain" to "1"),
            body = "f.req=" + percentEncode(request) + "&at=" + percentEncode(token),
            bodyType = "application/x-www-form-urlencoded;charset=UTF-8",
            accept = "*/*",
        )
        reply.ensureOk(WebVendor.Gemini, "answer")
        return geminiAnswer(reply.body) ?: throw WebRouteRefused("Gemini's answer was not in a shape this route reads")
    }

    companion object {
        const val BASE = "https://gemini.google.com"

        /** The value the app page's script holds under [key] (`"SNlM0e":"…"`), or null. */
        fun pageValue(html: String, key: String): String? =
            Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\"([^\"]+)\"").find(html)?.groupValues?.get(1)
    }
}

/** The text in Gemini's chunked answer: the last non-empty text at the position its page reads, across every `wrb.fr` entry. */
internal fun geminiAnswer(body: String): String? {
    var best: String? = null
    for (line in body.lineSequence().map { it.trim() }.filter { it.startsWith("[") }) {
        val chunk = parseArray(line) ?: continue
        for (entry in chunk) {
            val row = entry as? JsonArray ?: continue
            if (row.getOrNull(0).text() != "wrb.fr") continue
            val payload = row.getOrNull(2).text() ?: continue
            val answer = runCatching {
                parseArray(payload)!![4].jsonArray[0].jsonArray[1].jsonArray[0].jsonPrimitive.contentOrNull
            }.getOrNull()
            if (!answer.isNullOrBlank()) best = answer
        }
    }
    return best
}

private fun percentEncode(text: String): String = buildString {
    for (byte in text.encodeToByteArray()) {
        val c = byte.toInt() and 0xFF
        val plain = c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
        if (plain) append(c.toChar()) else append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
    }
}
