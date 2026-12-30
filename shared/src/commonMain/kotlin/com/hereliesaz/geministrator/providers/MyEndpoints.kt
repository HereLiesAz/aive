package com.hereliesaz.geministrator.providers

import com.hereliesaz.geministrator.net.CleartextPolicy
import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * A language model the keeper runs, or reaches, at an address of their own: Ollama or LM Studio on this computer, a llama.cpp or vLLM
 * server on the network, or any service that speaks the OpenAI chat wire format. Plain HTTP is accepted only for this computer and the
 * private network, where the keeper's own traffic stays; anything else must be https. One on this computer or network costs nothing per
 * call, so "use my subscriptions first" counts it as [ProviderBilling.Free].
 */
@Serializable
data class MyEndpoint(val slug: String, val name: String, val baseUrl: String, val model: String) {
    val providerId: String get() = MyEndpoints.PREFIX + slug

    /** True for an address on this computer or the private network (the keeper's own machine, so no per-call charge). */
    val local: Boolean get() = MyEndpoints.isLocal(baseUrl)
}

object MyEndpoints {
    const val PREFIX = "endpoint:"
    private const val KEY = "aive.sources.my-endpoints.v1"
    const val MAX = 8

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(MyEndpoint.serializer())

    // Null where the platform has no settings store yet (a unit test without an Android context): the list is then empty and kept in memory.
    private val defaultSettings: Settings? by lazy { runCatching { Settings() }.getOrNull() }
    private var settingsOverride: Settings? = null
    private val settings: Settings? get() = settingsOverride ?: defaultSettings
    private val state: MutableStateFlow<List<MyEndpoint>> by lazy { MutableStateFlow(read()) }

    val endpoints: StateFlow<List<MyEndpoint>> get() = state.asStateFlow()

    fun all(): List<MyEndpoint> = state.value

    fun byProviderId(id: String): MyEndpoint? = state.value.firstOrNull { it.providerId == id }

    fun isMyEndpoint(id: String): Boolean = id.startsWith(PREFIX)

    fun isLocal(baseUrl: String): Boolean {
        val lower = baseUrl.trim().lowercase()
        val rest = lower.removePrefix("https://").removePrefix("http://")
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        val host = if (authority.startsWith("[")) authority.substringBefore(']').removePrefix("[") else authority.substringBefore(':')
        return CleartextPolicy.isLocalOrPrivateHost(host)
    }

    /** The address as it will be called: trimmed, no trailing slash. Throws [IllegalArgumentException] in words when it cannot be used. */
    fun normalize(address: String): String {
        val clean = address.trim().trimEnd('/')
        val lower = clean.lowercase()
        require(lower.startsWith("http://") || lower.startsWith("https://")) { "The address must start with http:// or https://." }
        val authority = lower.removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore('?').substringBefore('#')
        require('@' !in authority) { "Leave the user name and password out of the address." }
        require(authority.isNotEmpty()) { "That is not an address." }
        require(lower.startsWith("https://") || isLocal(clean)) {
            "Plain http is for this computer and your own network. A public address must be https."
        }
        return clean
    }

    /** Adds an endpoint. Throws [IllegalArgumentException] in words when the name, address or model cannot be used, or the list is full. */
    fun add(name: String, address: String, model: String): MyEndpoint {
        val cleanName = name.trim().take(40)
        require(cleanName.isNotEmpty()) { "Give it a name." }
        val cleanModel = model.trim().take(120)
        require(cleanModel.isNotEmpty()) { "Name the model to ask for (for Ollama, as `ollama list` shows it)." }
        val url = normalize(address)
        val existing = state.value.firstOrNull { it.baseUrl == url && it.model == cleanModel }
        if (existing != null) return existing
        require(state.value.size < MAX) { "At most $MAX endpoints." }
        var slug = cleanName.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").trim('-').replace(Regex("-+"), "-").ifEmpty { "endpoint" }
        while (state.value.any { it.slug == slug }) slug += "-2"
        val added = MyEndpoint(slug, cleanName, url, cleanModel)
        write(state.value + added)
        return added
    }

    fun remove(providerId: String) {
        write(state.value.filterNot { it.providerId == providerId })
    }

    /** Points the list at [settings] and reads it from there; for tests. */
    fun useSettings(settings: Settings) {
        settingsOverride = settings
        state.value = read()
    }

    private fun write(next: List<MyEndpoint>) {
        state.value = next
        settings?.putString(KEY, json.encodeToString(serializer, next))
    }

    private fun read(): List<MyEndpoint> =
        settings?.getStringOrNull(KEY)?.let { raw -> runCatching { json.decodeFromString(serializer, raw) }.getOrNull() }.orEmpty()
}
