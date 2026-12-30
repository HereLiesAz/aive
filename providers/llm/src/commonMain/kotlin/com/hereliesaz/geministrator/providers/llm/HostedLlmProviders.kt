package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.ModelChoice
import com.hereliesaz.geministrator.WebVendor
import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.a2a.A2aAgentConnections
import com.hereliesaz.geministrator.azphalt.StoreLlmProviders
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.mcp.AgentSecrets
import com.hereliesaz.geministrator.mcp.McpToolSource
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.lfm.InstalledLocalLlms

/**
 * A hosted provider that can be reached through the common OpenAI Chat Completions wire format.
 *
 * Keep provider-specific behavior out of this registry. Providers with materially different
 * semantics (OpenAI Responses, Anthropic Messages, Gemini GenerateContent, xAI Responses) retain
 * their native adapters.
 */
data class HostedLlmProviderSpec(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val defaultModel: String,
    val protocols: List<String> = listOf("openai-chat"),
    val extraHeaders: Map<String, String> = emptyMap(),
    /** Serves free models without a key; a stored key only raises the quota. */
    val keyOptional: Boolean = false,
    /**
     * [baseUrl] contains `{accountId}` and the credential is `ACCOUNT_ID:API_TOKEN`
     * (Cloudflare Workers AI scopes its endpoint to an account).
     */
    val accountScoped: Boolean = false,
    /** The most output tokens a plan may ask for; raise it only to this model's documented cap. */
    val maxOutputTokens: Int = PlanOutputBudget.COMPATIBLE_CAP,
)

object HostedLlmProviders {
    const val DEEPSEEK_ID = "deepseek"
    const val GROQ_ID = "groq"
    const val CEREBRAS_ID = "cerebras"
    const val MISTRAL_ID = "mistral"
    const val HUGGING_FACE_ID = "huggingface"
    const val OPENROUTER_ID = "openrouter"
    const val TOGETHER_ID = "together"
    const val FIREWORKS_ID = "fireworks"
    const val PERPLEXITY_ID = "perplexity"
    const val COHERE_ID = "cohere"
    const val NVIDIA_ID = "nvidia"
    const val SAMBANOVA_ID = "sambanova"
    const val LIQUID_ID = ProviderCatalog.LIQUID_ID
    const val OLLAMA_CLOUD_ID = ProviderCatalog.OLLAMA_CLOUD_ID
    const val ZAI_ID = ProviderCatalog.ZAI_ID
    const val META_ID = ProviderCatalog.META_ID
    const val CLOUDFLARE_ID = ProviderCatalog.CLOUDFLARE_ID
    const val KILO_ID = ProviderCatalog.KILO_ID
    const val LLM7_ID = ProviderCatalog.LLM7_ID
    const val OVHCLOUD_ID = ProviderCatalog.OVHCLOUD_ID
    const val BLOCKRUN_ID = ProviderCatalog.BLOCKRUN_ID

    private const val ACCOUNT_PLACEHOLDER = "{accountId}"
    private val ACCOUNT_ID_PATTERN = Regex("[A-Za-z0-9_-]{1,64}")

    /** The hosted providers built into Aive. */
    val builtInEntries: List<HostedLlmProviderSpec> = listOf(
        HostedLlmProviderSpec(
            id = DEEPSEEK_ID,
            displayName = "DeepSeek",
            baseUrl = "https://api.deepseek.com",
            defaultModel = "deepseek-flash",
        ),
        HostedLlmProviderSpec(
            id = GROQ_ID,
            displayName = "Groq",
            baseUrl = "https://api.groq.com/openai/v1",
            defaultModel = "openai/gpt-oss-20b",
        ),
        HostedLlmProviderSpec(
            id = CEREBRAS_ID,
            displayName = "Cerebras",
            baseUrl = "https://api.cerebras.ai/v1",
            defaultModel = "gpt-oss-120b",
        ),
        HostedLlmProviderSpec(
            id = MISTRAL_ID,
            displayName = "Mistral",
            baseUrl = "https://api.mistral.ai/v1",
            defaultModel = "mistral-small-latest",
        ),
        HostedLlmProviderSpec(
            id = HUGGING_FACE_ID,
            displayName = "Hugging Face Inference",
            baseUrl = "https://router.huggingface.co/v1",
            defaultModel = "openai/gpt-oss-120b:fastest",
        ),
        HostedLlmProviderSpec(
            id = OPENROUTER_ID,
            displayName = "OpenRouter",
            baseUrl = "https://openrouter.ai/api/v1",
            defaultModel = "openrouter/free",
            extraHeaders = mapOf("X-Title" to "Aive"),
        ),
        HostedLlmProviderSpec(
            id = TOGETHER_ID,
            displayName = "Together AI",
            baseUrl = "https://api.together.ai/v1",
            defaultModel = "openai/gpt-oss-20b",
        ),
        HostedLlmProviderSpec(
            id = FIREWORKS_ID,
            displayName = "Fireworks AI",
            baseUrl = "https://api.fireworks.ai/inference/v1",
            defaultModel = "accounts/fireworks/models/kimi-k2p6",
        ),
        HostedLlmProviderSpec(
            id = PERPLEXITY_ID,
            displayName = "Perplexity",
            baseUrl = "https://api.perplexity.ai",
            defaultModel = "sonar-pro",
        ),
        HostedLlmProviderSpec(
            id = COHERE_ID,
            displayName = "Cohere",
            baseUrl = "https://api.cohere.ai/compatibility/v1",
            defaultModel = "command-a-plus-05-2026",
        ),
        HostedLlmProviderSpec(
            id = NVIDIA_ID,
            displayName = "NVIDIA NIM",
            baseUrl = "https://integrate.api.nvidia.com/v1",
            defaultModel = "nvidia/llama-3.3-nemotron-super-49b-v1.5",
        ),
        HostedLlmProviderSpec(
            id = SAMBANOVA_ID,
            displayName = "SambaNova",
            baseUrl = "https://api.sambanova.ai/v1",
            defaultModel = "Meta-Llama-3.3-70B-Instruct",
        ),
        HostedLlmProviderSpec(
            id = LIQUID_ID,
            displayName = "Liquid AI",
            baseUrl = "https://api.liquid.ai/openai/v1",
            defaultModel = "lfm3-1.7b",
        ),
        HostedLlmProviderSpec(
            id = OLLAMA_CLOUD_ID,
            displayName = "Ollama Cloud",
            baseUrl = "https://ollama.com/v1",
            defaultModel = "gpt-oss:120b",
        ),
        HostedLlmProviderSpec(
            id = ZAI_ID,
            displayName = "Z.ai",
            baseUrl = "https://api.z.ai/api/paas/v4",
            defaultModel = "glm-4.7-flash",
        ),
        HostedLlmProviderSpec(
            id = META_ID,
            displayName = "Meta Muse",
            baseUrl = "https://api.meta.ai/v1",
            // Meta's recommended model for new work (dev.meta.ai/docs/models); 1.2 and 1.1 are also served.
            defaultModel = "muse-spark-1.3",
        ),
        HostedLlmProviderSpec(
            id = CLOUDFLARE_ID,
            displayName = "Cloudflare Workers AI",
            baseUrl = "https://api.cloudflare.com/client/v4/accounts/$ACCOUNT_PLACEHOLDER/ai/v1",
            defaultModel = "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
            accountScoped = true,
        ),
        // Keyless entries stay last: planning picks the first linked provider, and these are the
        // most rate-limited.
        HostedLlmProviderSpec(
            id = KILO_ID,
            displayName = "Kilo Gateway",
            baseUrl = "https://api.kilo.ai/api/gateway",
            defaultModel = "kilo-auto/free",
            keyOptional = true,
        ),
        HostedLlmProviderSpec(
            id = LLM7_ID,
            displayName = "LLM7",
            baseUrl = "https://api.llm7.io/v1",
            // LLM7's own alias for whatever it currently serves; named models come and go
            // (GLM-5.3-Flash answered HTTP 400 model_unavailable on 2026-09-29).
            defaultModel = "default",
            keyOptional = true,
        ),
        HostedLlmProviderSpec(
            id = OVHCLOUD_ID,
            displayName = "OVHcloud AI Endpoints",
            baseUrl = "https://oai.endpoints.kepler.ai.cloud.ovh.net/v1",
            // Qwen3-Coder-30B-A3B-Instruct was retired (HTTP 404 model_not_found on 2026-10-15);
            // gpt-oss-120b answers anonymously with tool calls.
            defaultModel = "gpt-oss-120b",
            keyOptional = true,
        ),
        HostedLlmProviderSpec(
            id = BLOCKRUN_ID,
            displayName = "BlockRun",
            baseUrl = "https://blockrun.ai/api/v1",
            // Free-tier model (billing_mode "free"; 131k context; tool calls answered on 2026-11-20). The gateway may route to another
            // free model and says which in the response's model field.
            defaultModel = "nvidia/nemotron-3-super-120b",
            keyOptional = true,
        ),
    )

    private val builtInById = builtInEntries.associateBy(HostedLlmProviderSpec::id)

    /**
     * Built-in providers, then the language models installed from the Azphalt store
     * ([StoreLlmProviders]), which Aive calls directly over the same wire format. Store models come
     * last, after the keyless built-ins, for the same reason those do.
     */
    val entries: List<HostedLlmProviderSpec>
        get() = builtInEntries + storeEntries() + localEntries() + endpointEntries() + a2aEntries() + browserEntries() + webSessionEntries() + guestEntries() + antigravityEntry

    fun entry(id: String): HostedLlmProviderSpec? =
        builtInById[id] ?: storeEntries().firstOrNull { it.id == id } ?: localEntries().firstOrNull { it.id == id } ?: endpointEntries().firstOrNull { it.id == id } ?: a2aEntries().firstOrNull { it.id == id } ?: browserEntries().firstOrNull { it.id == id } ?: webSessionEntries().firstOrNull { it.id == id } ?: guestEntries().firstOrNull { it.id == id } ?: antigravityEntry.takeIf { it.id == id }

    /** The keeper's own OpenAI-compatible endpoints ([com.hereliesaz.geministrator.providers.MyEndpoints]). */
    private fun endpointEntries(): List<HostedLlmProviderSpec> = com.hereliesaz.geministrator.providers.MyEndpoints.all().map { endpoint ->
        HostedLlmProviderSpec(
            id = endpoint.providerId,
            displayName = endpoint.name,
            baseUrl = endpoint.baseUrl,
            defaultModel = endpoint.model,
            protocols = listOf("openai-chat"),
            keyOptional = true,
        )
    }

    /** Remote A2A agents connected by Agent Card; [baseUrl] is the card's URL (docs/A2A.md). */
    private fun a2aEntries(): List<HostedLlmProviderSpec> = A2aAgentConnections.all().map { agent ->
        HostedLlmProviderSpec(
            id = agent.providerId,
            displayName = agent.name,
            baseUrl = agent.cardUrl,
            defaultModel = "",
            protocols = listOf(A2A_PROTOCOL),
            keyOptional = true,
        )
    }

    const val A2A_PROTOCOL = "a2a"

    /** A model installed from the store and run on this device through LiteRT-LM; [HostedLlmProviderSpec.baseUrl] is its file. */
    const val LOCAL_MODEL_PROTOCOL = "litertlm"

    private fun localEntries(): List<HostedLlmProviderSpec> = InstalledLocalLlms.all().map { model ->
        HostedLlmProviderSpec(
            id = model.providerId,
            displayName = model.name,
            baseUrl = model.artifactPath,
            defaultModel = model.profile.format.chatFormat,
            protocols = listOf(LOCAL_MODEL_PROTOCOL),
            keyOptional = true,
        )
    }

    /** Gemini in Google Search through a browser view on the keeper's device ([GoogleAiMode]); chat only, never chosen automatically. */
    const val GOOGLE_AI_MODE_PROTOCOL = "google-ai-mode"

    /** Present only where the platform provides a browser view ([GoogleAiModeHost]). */
    private fun browserEntries(): List<HostedLlmProviderSpec> =
        if (GoogleAiModeHost.browser == null) emptyList() else listOf(
            HostedLlmProviderSpec(
                id = GoogleAiMode.ID,
                displayName = "Google AI Mode",
                baseUrl = "https://www.google.com/search",
                defaultModel = "",
                protocols = listOf(GOOGLE_AI_MODE_PROTOCOL),
                keyOptional = true,
            ),
        )

    /** A chat site reached through the keeper's own signed-in account ([WebSessionApi]); chat only, never chosen automatically. */
    const val WEB_SESSION_PROTOCOL = "web-session"

    /** Present only where the platform can keep a session ([WebSessionHost]). */
    private fun webSessionEntries(): List<HostedLlmProviderSpec> =
        if (WebSessionHost.platform == null) emptyList() else WebVendor.entries.map { vendor ->
            HostedLlmProviderSpec(
                id = vendor.providerId,
                displayName = vendor.displayName + " (your account)",
                baseUrl = vendor.chatUrl,
                defaultModel = "",
                protocols = listOf(WEB_SESSION_PROTOCOL),
                keyOptional = true,
            )
        }

    /** Google's Antigravity agent on the Gemini key ([AntigravityAgentApi]). */
    const val ANTIGRAVITY_AGENT_PROTOCOL = "antigravity-agent"

    private val antigravityEntry = HostedLlmProviderSpec(
        id = ProviderCatalog.ANTIGRAVITY_AGENT_ID,
        displayName = "Antigravity agent",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = "",
        protocols = listOf(ANTIGRAVITY_AGENT_PROTOCOL),
        keyOptional = true,
    )

    /** A chat site visited with no account ([GuestChatApi]). */
    const val GUEST_CHAT_PROTOCOL = "guest-chat"

    private fun guestEntries(): List<HostedLlmProviderSpec> =
        if (WebSessionHost.platform == null) emptyList() else ProviderCatalog.GUEST_CHATS.map { (id, vendor) ->
            HostedLlmProviderSpec(
                id = id,
                displayName = vendor.displayName + " (guest)",
                baseUrl = vendor.chatUrl,
                defaultModel = "",
                protocols = listOf(GUEST_CHAT_PROTOCOL),
                keyOptional = true,
            )
        }

    private fun storeEntries(): List<HostedLlmProviderSpec> = StoreLlmProviders.all().map { llm ->
        HostedLlmProviderSpec(
            id = llm.providerId,
            displayName = llm.name,
            baseUrl = llm.baseUrl,
            defaultModel = llm.defaultModel,
            protocols = llm.protocols,
            keyOptional = llm.keyOptional,
        )
    }

    fun create(
        spec: HostedLlmProviderSpec,
        credential: String,
        /** Null for the keeper's choice; see [textApi]. */
        model: String? = null,
        /** MCP tools for runs on this provider (docs/architecture/MCP_HOST.md); null offers none. */
        tools: McpToolSource? = null,
        /** The keeper's secrets a remote agent may be given; null gives none. */
        secrets: AgentSecrets? = null,
    ): AgentProvider = when {
        A2A_PROTOCOL in spec.protocols -> A2aAgentProvider(
            id = AgentProviderId(spec.id),
            displayName = spec.displayName,
            cardUrl = spec.baseUrl,
            bearerToken = credential.trim().takeUnless {
                it.isEmpty() || it == ProviderCatalog.ANONYMOUS_CREDENTIAL
            },
            secrets = secrets,
        )
        LOCAL_MODEL_PROTOCOL in spec.protocols -> TextLlmProvider(
            id = AgentProviderId(spec.id),
            displayName = spec.displayName,
            api = LocalLfmModels.api(checkNotNull(InstalledLocalLlms.byProviderId(spec.id)) { "${spec.displayName} is no longer installed" }),
            tools = tools,
        )
        GOOGLE_AI_MODE_PROTOCOL in spec.protocols -> {
            val browser = checkNotNull(GoogleAiModeHost.browser) { "Google AI Mode needs a browser view, which this device does not provide" }
            val started = kotlin.time.TimeSource.Monotonic.markNow()
            TextLlmProvider(
                id = AgentProviderId(spec.id),
                displayName = spec.displayName,
                api = GoogleAiModeApi(browser, now = { started.elapsedNow().inWholeMilliseconds }),
                tools = null,
            )
        }
        WEB_SESSION_PROTOCOL in spec.protocols -> {
            val platform = checkNotNull(WebSessionHost.platform) { "${spec.displayName} needs a place to keep a session, which this device does not provide" }
            val vendor = checkNotNull(WebVendor.byProviderId(spec.id)) { "${spec.displayName} is not a known chat site" }
            val started = kotlin.time.TimeSource.Monotonic.markNow()
            TextLlmProvider(
                id = AgentProviderId(spec.id),
                displayName = spec.displayName,
                api = WebSessionApi(vendor, platform, now = { started.elapsedNow().inWholeMilliseconds }),
                tools = null,
                // The subscription pays: nothing per call, and no free gateway either.
                billingOverride = com.hereliesaz.geministrator.providers.ProviderBilling.Subscription,
                keylessOverride = false,
            )
        }
        GUEST_CHAT_PROTOCOL in spec.protocols -> {
            val platform = checkNotNull(WebSessionHost.platform) { "${spec.displayName} needs a browser view, which this device does not provide" }
            val vendor = checkNotNull(ProviderCatalog.GUEST_CHATS[spec.id]) { "${spec.displayName} is not a known guest chat" }
            val started = kotlin.time.TimeSource.Monotonic.markNow()
            TextLlmProvider(
                id = AgentProviderId(spec.id),
                displayName = spec.displayName,
                api = GuestChatApi(vendor, platform, now = { started.elapsedNow().inWholeMilliseconds }),
                tools = null,
            )
        }
        ANTIGRAVITY_AGENT_PROTOCOL in spec.protocols -> {
            val key = credential.trim().takeUnless { it == ProviderCatalog.ANONYMOUS_CREDENTIAL }.orEmpty()
            TextLlmProvider(
                id = AgentProviderId(spec.id),
                displayName = spec.displayName,
                api = AntigravityAgentApi({ key }, spec.baseUrl),
                tools = null,
            )
        }
        "moyai-session" in spec.protocols -> MoyaiProvider(
            id = AgentProviderId(spec.id),
            displayName = spec.displayName,
            baseUrl = spec.baseUrl,
            workspacePassword = credential.takeUnless {
                it.isBlank() || it == ProviderCatalog.ANONYMOUS_CREDENTIAL
            },
        )
        "openai-chat" in spec.protocols -> TextLlmProvider(
            id = AgentProviderId(spec.id),
            displayName = spec.displayName,
            api = textApi(spec, credential, model),
            tools = tools,
            // An endpoint on this computer or the keeper's own network costs nothing per call, so it counts as free, not as a gateway.
            billingOverride = if (com.hereliesaz.geministrator.providers.MyEndpoints.isMyEndpoint(spec.id) &&
                com.hereliesaz.geministrator.providers.MyEndpoints.isLocal(spec.baseUrl)
            ) com.hereliesaz.geministrator.providers.ProviderBilling.Free else null,
        )
        else -> error("${spec.displayName} has no supported direct LLM protocol")
    }

    /**
     * The raw chat API behind a hosted provider, for callers that need text generation only.
     * [credential] is the stored value: an API key, `ACCOUNT_ID:API_TOKEN` for account-scoped
     * providers, or [ProviderCatalog.ANONYMOUS_CREDENTIAL] for keyless use. With no [model], the model and thinking are the
     * ones the keeper chose for the Source; a named one is used as it is.
     */
    fun textApi(
        spec: HostedLlmProviderSpec,
        credential: String,
        model: String? = null,
    ): TextGenerationApi {
        val endpoint = endpoint(spec, credential)
        fun api(choice: ModelChoice) = OpenAiCompatibleChatApi(
            apiKeyProvider = LlmApiKeyProvider { endpoint.key },
            model = choice.model ?: spec.defaultModel,
            baseUrl = endpoint.baseUrl,
            extraHeaders = spec.extraHeaders,
            requireApiKey = !spec.keyOptional,
            maxOutputTokenCap = spec.maxOutputTokens,
            // Used without a key, a free tier cannot bill.
            freeOfCharge = endpoint.anonymous && spec.keyOptional,
            thinking = choice.amount,
            thinkingWire = ThinkingWire.of(spec.id),
            onThinkingRefused = thinkingRefused(spec.id),
        )
        return if (model != null) api(ModelChoice(model)) else ChosenModelApi(spec.id, build = ::api)
    }

    /** Where a hosted provider is reached with a stored credential, and with which key (blank when [anonymous]). */
    internal class Endpoint(val baseUrl: String, val key: String, val anonymous: Boolean)

    internal fun endpoint(spec: HostedLlmProviderSpec, credential: String): Endpoint {
        require("openai-chat" in spec.protocols) { "${spec.displayName} does not expose OpenAI chat" }
        val clean = credential.trim()
        val anonymous = clean.isEmpty() || clean == ProviderCatalog.ANONYMOUS_CREDENTIAL
        require(!anonymous || spec.keyOptional) { "${spec.displayName} requires an API key" }
        val (baseUrl, key) = if (spec.accountScoped) {
            val accountId = clean.substringBefore(':', missingDelimiterValue = "").trim()
            val token = clean.substringAfter(':', missingDelimiterValue = "").trim()
            require(accountId.isNotEmpty() && token.isNotEmpty()) {
                "${spec.displayName} credential must be ACCOUNT_ID:API_TOKEN"
            }
            // The id is spliced into the URL path: a slash, dots, a query or an encoded separator would send the key
            // somewhere else on the host. Account ids are letters and digits.
            require(ACCOUNT_ID_PATTERN.matches(accountId)) {
                "${spec.displayName} account id may only contain letters, digits, dashes and underscores"
            }
            spec.baseUrl.replace(ACCOUNT_PLACEHOLDER, accountId) to token
        } else {
            spec.baseUrl to if (anonymous) "" else clean
        }
        return Endpoint(baseUrl, key, anonymous)
    }

    /** Build every hosted provider whose credential is currently configured. */
    fun configured(
        credentials: Map<String, String>,
        tools: McpToolSource? = null,
        secrets: AgentSecrets? = null,
    ): List<AgentProvider> = entries.mapNotNull { spec ->
        val connected = credentials[spec.id]?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
        // The Antigravity agent has no key of its own: once connected it runs on Gemini's.
        val credential = if (spec.id == ProviderCatalog.ANTIGRAVITY_AGENT_ID) credentials[ProviderCatalog.GEMINI_ID]?.trim()?.takeIf(String::isNotEmpty) ?: connected else connected
        runCatching { create(spec, credential, tools = tools, secrets = secrets) }.getOrNull()
    }
}
