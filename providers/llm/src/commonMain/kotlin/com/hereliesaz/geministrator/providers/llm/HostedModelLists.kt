package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.ListedModel
import com.hereliesaz.geministrator.ModelLister
import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.ThinkingAmount
import com.hereliesaz.geministrator.net.CleartextPolicy
import com.hereliesaz.geministrator.net.HttpStatusFailure
import com.hereliesaz.geministrator.net.boundedText
import com.hereliesaz.geministrator.net.boundedTextOrTruncated
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * The models each hosted Source serves, asked of the Source itself with the key it is linked by, so the app keeps no list that ages.
 * [credentials] are read at each ask. Listing models costs nothing; only the key goes with the request, and only to the service it is for.
 */
class HostedModelLists(
    client: HttpClient = sharedLlmHttpClient(),
    private val credentials: () -> Map<String, String>,
) : ModelLister {
    private val client = client.config { followRedirects = false }

    override fun usualModel(sourceId: String): String? =
        NativeLlmApis.usualModel(sourceId) ?: HostedLlmProviders.entry(sourceId)?.defaultModel?.takeIf(String::isNotBlank)

    override suspend fun models(sourceId: String): List<ListedModel> {
        // Off the caller's thread: a key store may start a program of the operating system for each key, and the caller is a screen.
        val credential = withContext(Dispatchers.Default) { credentials()[sourceId] }?.trim().orEmpty()
        val listed = when (sourceId) {
            ProviderCatalog.ANTHROPIC_ID -> anthropic(credential)
            ProviderCatalog.GEMINI_ID -> gemini(credential)
            ProviderCatalog.OPENAI_ID -> compatible("https://api.openai.com/v1", credential)
            ProviderCatalog.XAI_ID -> compatible("https://api.x.ai/v1", credential)
            else -> {
                val spec = checkNotNull(HostedLlmProviders.entry(sourceId)) { "$sourceId is not a hosted Source" }
                val endpoint = HostedLlmProviders.endpoint(spec, credential)
                compatible(endpoint.baseUrl.trimEnd('/'), endpoint.key, spec.extraHeaders)
            }
        }
        return listed.distinctBy(ListedModel::id).sortedBy { it.name.lowercase() }
    }

    private suspend fun anthropic(key: String): List<ListedModel> = pages { cursor ->
        val page = getJson(
            "https://api.anthropic.com/v1/models?limit=1000" + cursor?.let { "&after_id=${it.encodeURLParameter()}" }.orEmpty(),
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"),
        ) as? JsonObject
        val models = page.objects("data").mapNotNull { model ->
            val id = model.text("id") ?: return@mapNotNull null
            val capabilities = model.at("capabilities")
            val effort = capabilities.at("effort")
            val thinking = effort?.let {
                buildList {
                    if (capabilities.at("thinking").at("types").at("disabled").supported()) add(ThinkingAmount.Off.word)
                    ThinkingAmount.entries.forEach { amount -> if (it.at(amount.word).supported()) add(amount.word) }
                }
            }
            ListedModel(id, model.text("display_name") ?: id, thinking)
        }
        models to page?.text("last_id")?.takeIf { page.flag("has_more") }
    }

    private suspend fun gemini(key: String): List<ListedModel> = pages { cursor ->
        val page = getJson(
            "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000" + cursor?.let { "&pageToken=${it.encodeURLParameter()}" }.orEmpty(),
            mapOf("x-goog-api-key" to key),
        ) as? JsonObject
        val models = page.objects("models").mapNotNull { model ->
            val id = model.text("name")?.removePrefix("models/") ?: return@mapNotNull null
            val answers = (model["supportedGenerationMethods"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.contentOrNull == "generateContent" }
            if (!answers || !writesText(id)) return@mapNotNull null
            val amounts = listOf(ThinkingAmount.Low.word, ThinkingAmount.Medium.word, ThinkingAmount.High.word)
            val thinking = when {
                !model.flag("thinking") -> emptyList()
                // Only the 2.5 Flash models can be told not to think.
                id.startsWith("gemini-2.5-flash") -> listOf(ThinkingAmount.Off.word) + amounts
                else -> null
            }
            ListedModel(id, model.text("displayName") ?: id, thinking)
        }
        models to page?.text("nextPageToken")?.takeIf(String::isNotBlank)
    }

    /** `GET /models` as OpenAI answers it, `{data: [{id}]}`; Together gives the bare list. What a service adds of its own is read where it is there. */
    private suspend fun compatible(baseUrl: String, key: String, extraHeaders: Map<String, String> = emptyMap()): List<ListedModel> {
        require(key.isEmpty() || CleartextPolicy.allowsSecret(baseUrl)) {
            "Refusing to send an API key over plain HTTP to a public host; use an https:// base URL"
        }
        val headers = if (key.isEmpty()) extraHeaders else extraHeaders + (HttpHeaders.Authorization to "Bearer $key")
        val answer = getJson("$baseUrl/models", headers)
        val models = if (answer is JsonArray) answer.mapNotNull { it as? JsonObject } else (answer as? JsonObject).objects("data")
        return models.mapNotNull { model ->
            val id = model.text("id") ?: return@mapNotNull null
            if (!writesText(id) || !model.answersInText()) return@mapNotNull null
            ListedModel(id, model.text("name") ?: model.text("display_name") ?: id, model.statedThinking())
        }
    }

    /** Asks page after page while the service names another; stops at [MAX_PAGES] whatever it says. */
    private suspend fun pages(ask: suspend (cursor: String?) -> Pair<List<ListedModel>, String?>): List<ListedModel> {
        val all = mutableListOf<ListedModel>()
        var cursor: String? = null
        repeat(MAX_PAGES) {
            val (models, next) = ask(cursor)
            all += models
            if (next == null) return all
            cursor = next
        }
        return all
    }

    private suspend fun getJson(url: String, fields: Map<String, String>): JsonElement {
        val response = client.get(url) {
            header(HttpHeaders.Accept, "application/json")
            fields.forEach { (name, value) -> header(name, value) }
        }
        if (response.status.value !in 200..299) {
            val said = response.boundedTextOrTruncated(ERROR_BODY_MAX_BYTES).redactSecrets().take(300)
            throw HttpStatusFailure(response.status.value, "HTTP ${response.status.value}" + said.takeIf(String::isNotBlank)?.let { ": $it" }.orEmpty())
        }
        return streamJson.parseToJsonElement(response.boundedText(JSON_RESPONSE_MAX_BYTES))
    }

    private companion object {
        const val MAX_PAGES = 10

        /** The lists hold every model of a service; these words in a name mean one that does not hold a conversation. */
        val OTHER_WORK = Regex(
            "embed|whisper|transcri|tts|speech|audio|realtime|dall-e|image|imagine|video|sora|veo|moderation|rerank|guard|ocr|babbage|davinci",
            RegexOption.IGNORE_CASE,
        )

        fun writesText(id: String): Boolean = !OTHER_WORK.containsMatchIn(id)

        fun JsonObject?.objects(name: String): List<JsonObject> = (this?.get(name) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        fun JsonObject?.at(name: String): JsonObject? = this?.get(name) as? JsonObject
        fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        fun JsonObject?.flag(name: String): Boolean = (this?.get(name) as? JsonPrimitive)?.booleanOrNull == true
        fun JsonObject?.supported(): Boolean = flag("supported")
        fun JsonObject.words(name: String): List<String>? = (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

        /** Mistral says what a model can do, Together its type, OpenRouter what it puts out. Silence is taken for yes. */
        fun JsonObject.answersInText(): Boolean {
            val chat = (at("capabilities")?.get("completion_chat") as? JsonPrimitive)?.booleanOrNull
            val type = text("type")?.takeIf { it != "model" }
            val puts = at("architecture")?.words("output_modalities")
            return chat != false && (type == null || type == "chat" || type == "language") && (puts == null || "text" in puts)
        }

        /** OpenRouter names the amounts a model takes, or by leaving reasoning out of its parameters, that it takes none. */
        fun JsonObject.statedThinking(): List<String>? {
            val efforts = at("reasoning")?.words("supported_efforts")
            if (!efforts.isNullOrEmpty()) return ThinkingAmount.entries.map(ThinkingAmount::word).filter { it in efforts }
            val parameters = words("supported_parameters") ?: return null
            return if ("reasoning" in parameters || "reasoning_effort" in parameters) null else emptyList()
        }
    }
}
