package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.catalog_endpoint_remote_description
import com.hereliesaz.geministrator.resources.catalog_endpoint_local_description
import com.hereliesaz.geministrator.resources.catalog_local_model_description
import com.hereliesaz.geministrator.resources.catalog_a2a_description
import com.hereliesaz.geministrator.resources.catalog_cli_description
import com.hereliesaz.geministrator.resources.catalog_external_session_description
import com.hereliesaz.geministrator.resources.catalog_web_description
import com.hereliesaz.geministrator.resources.catalog_guest_description
import com.hereliesaz.geministrator.resources.catalog_antigravity_agent_description
import com.hereliesaz.geministrator.resources.catalog_endpoint_credential
import com.hereliesaz.geministrator.resources.catalog_a2a_credential
import com.hereliesaz.geministrator.resources.catalog_ai_horde_id_credential
import com.hereliesaz.geministrator.resources.catalog_ai_horde_id_description
import com.hereliesaz.geministrator.resources.catalog_anthropic_id_credential
import com.hereliesaz.geministrator.resources.catalog_anthropic_id_description
import com.hereliesaz.geministrator.resources.catalog_blockrun_id_credential
import com.hereliesaz.geministrator.resources.catalog_blockrun_id_description
import com.hereliesaz.geministrator.resources.catalog_cerebras_id_credential
import com.hereliesaz.geministrator.resources.catalog_cerebras_id_description
import com.hereliesaz.geministrator.resources.catalog_cloudflare_id_credential
import com.hereliesaz.geministrator.resources.catalog_cloudflare_id_description
import com.hereliesaz.geministrator.resources.catalog_cohere_id_credential
import com.hereliesaz.geministrator.resources.catalog_cohere_id_description
import com.hereliesaz.geministrator.resources.catalog_deepseek_id_credential
import com.hereliesaz.geministrator.resources.catalog_deepseek_id_description
import com.hereliesaz.geministrator.resources.catalog_fal_id_credential
import com.hereliesaz.geministrator.resources.catalog_fal_id_description
import com.hereliesaz.geministrator.resources.catalog_fireworks_id_credential
import com.hereliesaz.geministrator.resources.catalog_fireworks_id_description
import com.hereliesaz.geministrator.resources.catalog_gemini_id_credential
import com.hereliesaz.geministrator.resources.catalog_gemini_id_description
import com.hereliesaz.geministrator.resources.catalog_google_ai_mode_id_description
import com.hereliesaz.geministrator.resources.catalog_groq_id_credential
import com.hereliesaz.geministrator.resources.catalog_groq_id_description
import com.hereliesaz.geministrator.resources.catalog_hugging_face_id_credential
import com.hereliesaz.geministrator.resources.catalog_hugging_face_id_description
import com.hereliesaz.geministrator.resources.catalog_kilo_id_credential
import com.hereliesaz.geministrator.resources.catalog_kilo_id_description
import com.hereliesaz.geministrator.resources.catalog_liquid_id_credential
import com.hereliesaz.geministrator.resources.catalog_liquid_id_description
import com.hereliesaz.geministrator.resources.catalog_llm7_id_credential
import com.hereliesaz.geministrator.resources.catalog_llm7_id_description
import com.hereliesaz.geministrator.resources.catalog_meta_id_credential
import com.hereliesaz.geministrator.resources.catalog_meta_id_description
import com.hereliesaz.geministrator.resources.catalog_mistral_id_credential
import com.hereliesaz.geministrator.resources.catalog_mistral_id_description
import com.hereliesaz.geministrator.resources.catalog_nvidia_id_credential
import com.hereliesaz.geministrator.resources.catalog_nvidia_id_description
import com.hereliesaz.geministrator.resources.catalog_ollama_cloud_id_credential
import com.hereliesaz.geministrator.resources.catalog_ollama_cloud_id_description
import com.hereliesaz.geministrator.resources.catalog_openai_id_credential
import com.hereliesaz.geministrator.resources.catalog_openai_id_description
import com.hereliesaz.geministrator.resources.catalog_openrouter_id_credential
import com.hereliesaz.geministrator.resources.catalog_openrouter_id_description
import com.hereliesaz.geministrator.resources.catalog_ovhcloud_id_credential
import com.hereliesaz.geministrator.resources.catalog_ovhcloud_id_description
import com.hereliesaz.geministrator.resources.catalog_perplexity_id_credential
import com.hereliesaz.geministrator.resources.catalog_perplexity_id_description
import com.hereliesaz.geministrator.resources.catalog_pollinations_id_credential
import com.hereliesaz.geministrator.resources.catalog_pollinations_id_description
import com.hereliesaz.geministrator.resources.catalog_sambanova_id_credential
import com.hereliesaz.geministrator.resources.catalog_sambanova_id_description
import com.hereliesaz.geministrator.resources.catalog_together_id_credential
import com.hereliesaz.geministrator.resources.catalog_together_id_description
import com.hereliesaz.geministrator.resources.catalog_xai_id_credential
import com.hereliesaz.geministrator.resources.catalog_xai_id_description
import com.hereliesaz.geministrator.resources.catalog_zai_id_credential
import com.hereliesaz.geministrator.resources.catalog_zai_id_description
import com.hereliesaz.geministrator.a2a.A2aAgentConnection
import com.hereliesaz.geministrator.a2a.A2aAgentConnections
import com.hereliesaz.geministrator.azphalt.InstalledStoreLlm
import com.hereliesaz.geministrator.azphalt.StoreLlmProviders
import com.hereliesaz.geministrator.providers.lfm.InstalledLocalLlm
import com.hereliesaz.geministrator.providers.lfm.InstalledLocalLlms
import com.hereliesaz.geministrator.providers.cli.CliAgentSpec
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs

data class ProviderCatalogEntry(
    val id: String,
    val displayName: String,
    val apiKeyUrl: String,
    val credentialLabel: String,
    val description: String,
    /** Serves free models without a key; the credential field may be left blank. */
    val keyOptional: Boolean = false,
    /** The same words as [description], as a string resource in the person's language; the screen reads this one when it is set. */
    val descriptionRes: org.jetbrains.compose.resources.StringResource? = null,
    /** The same words as [credentialLabel], as a string resource. */
    val credentialLabelRes: org.jetbrains.compose.resources.StringResource? = null,
    /** What [descriptionRes] formats in (its %1$s, %2$s...). */
    val descriptionArgs: List<Any> = emptyList(),
)

/** [ProviderCatalogEntry.description] in the person's language where the entry has a resource for it. */
@androidx.compose.runtime.Composable
internal fun ProviderCatalogEntry.descriptionText(): String =
    descriptionRes?.let { org.jetbrains.compose.resources.stringResource(it, *descriptionArgs.toTypedArray()) } ?: description

/** [ProviderCatalogEntry.credentialLabel] in the person's language where the entry has a resource for it. */
@androidx.compose.runtime.Composable
internal fun ProviderCatalogEntry.credentialLabelText(): String =
    credentialLabelRes?.let { org.jetbrains.compose.resources.stringResource(it) } ?: credentialLabel

object ProviderCatalog {
    const val OPENAI_ID = "openai"
    const val AI_HORDE_ID = "aihorde"
    const val FAL_ID = "fal"
    const val ANTHROPIC_ID = "anthropic"
    const val GEMINI_ID = "gemini"
    const val XAI_ID = "xai"
    const val DEEPSEEK_ID = "deepseek"
    const val GROQ_ID = "groq"
    const val CEREBRAS_ID = "cerebras"
    const val MISTRAL_ID = "mistral"
    const val HUGGING_FACE_ID = "huggingface"
    const val POLLINATIONS_ID = "pollinations"
    const val OPENROUTER_ID = "openrouter"
    const val TOGETHER_ID = "together"
    const val FIREWORKS_ID = "fireworks"
    const val PERPLEXITY_ID = "perplexity"
    const val COHERE_ID = "cohere"
    const val NVIDIA_ID = "nvidia"
    const val SAMBANOVA_ID = "sambanova"
    const val LIQUID_ID = "liquid"
    const val OLLAMA_CLOUD_ID = "ollama-cloud"
    const val ZAI_ID = "zai"
    const val META_ID = "meta"
    const val CLOUDFLARE_ID = "cloudflare"
    const val KILO_ID = "kilo"
    const val LLM7_ID = "llm7"
    const val OVHCLOUD_ID = "ovhcloud"
    const val BLOCKRUN_ID = "blockrun"

    /** Gemini in Google Search through a browser view on the device (providers/llm GoogleAiMode); not a built-in entry: see [browserEntries]. */
    const val GOOGLE_AI_MODE_ID = "google-ai-mode"

    /** Set once at start-up by a platform that provides a browser view; the Source is listed only then. */
    @kotlin.concurrent.Volatile
    var googleAiModeAvailable: Boolean = false

    /**
     * The consumer chat apps reached through the keeper's own signed-in session (providers/llm WebSession): one per
     * [WebVendor]. Not built-in entries: see [webSessionEntries]. Their use is covered by the keeper's subscription, not billed per call.
     */
    const val CLAUDE_WEB_ID = "claude-web"
    const val CHATGPT_WEB_ID = "chatgpt-web"
    const val GEMINI_WEB_ID = "gemini-web"

    const val GROK_WEB_ID = "grok-web"
    const val PERPLEXITY_WEB_ID = "perplexity-web"
    const val MISTRAL_WEB_ID = "mistral-web"
    const val KIMI_WEB_ID = "kimi-web"

    /** Ids of the web-session Sources, in the order they are listed ([WebVendor]). */
    val WEB_SESSION_IDS: List<String> get() = WebVendor.entries.map { it.providerId }

    /** True for a web-session Source's id. */
    fun isWebSession(id: String): Boolean = id in WEB_SESSION_IDS

    /** Set once at start-up by a platform that can sign in to a chat site and keep the session; the web-session Sources are listed only then. */
    @kotlin.concurrent.Volatile
    var webSessionsAvailable: Boolean = false

    /** Google's Antigravity agent through the Gemini API, on the Gemini key (providers/llm AntigravityAgentApi). */
    const val ANTIGRAVITY_AGENT_ID = "antigravity-agent"

    /** Chat sites that answer a visitor with no account, driven unseen with no session at all (providers/llm GuestChatApi). */
    const val CHATGPT_GUEST_ID = "chatgpt-guest"
    const val PERPLEXITY_GUEST_ID = "perplexity-guest"

    /** Each guest Source and the site it visits. */
    val GUEST_CHATS: Map<String, WebVendor> get() = mapOf(CHATGPT_GUEST_ID to WebVendor.ChatGpt, PERPLEXITY_GUEST_ID to WebVendor.Perplexity)

    /** Stored for a [ProviderCatalogEntry.keyOptional] provider linked without a key. */
    const val ANONYMOUS_CREDENTIAL = "anonymous"

    /** Built-in providers that make pictures, not text: never the first thing a new keeper is given to think with. */
    private val IMAGE_ONLY_IDS = setOf(AI_HORDE_ID, FAL_ID)

    /** Most generous free limits first (Kilo: 200 requests an hour; LLM7: tight; OVHcloud: 2 a minute). */
    private val FREE_RELIABILITY_ORDER = listOf(KILO_ID, LLM7_ID, OVHCLOUD_ID, BLOCKRUN_ID)

    /** True for a built-in Source that makes pictures, not text. */
    fun isImageOnly(id: String): Boolean = id in IMAGE_ONLY_IDS

    /**
     * The image-only Sources [credentials] has linked (a key, or [ANONYMOUS_CREDENTIAL] for a keyless one). An image generator is run by an
     * executor, not a provider, so it never appears among the providers a platform builds: this is how the Sources screen learns it is
     * connected (without it, AI Horde and fal stayed on "Connect" however often a key was saved).
     */
    fun linkedImageProviderIds(credentials: Map<String, String>): Set<String> =
        IMAGE_ONLY_IDS.filterTo(linkedSetOf()) { credentials[it]?.isNotBlank() == true }

    /** Position of [id] among the free gateways, best limits first; the rest sort after. */
    fun freeReliabilityRank(id: String): Int = FREE_RELIABILITY_ORDER.indexOf(id).let { if (it < 0) Int.MAX_VALUE else it }

    /**
     * The request limits the catalog text states for a keyless Source: at most [requests] in [windowMillis] per
     * IP address. Sources whose text gives no number (BlockRun) have none here, and are paced only by the
     * rate-limit answers they send back.
     */
    data class KeylessRateLimit(val requests: Int, val windowMillis: Long)

    /** Stated once, in Rust (`aive_rules::pacing::keyless_rate_limit`), beside the rule that keeps it. */
    fun keylessRateLimit(id: String): KeylessRateLimit? = com.hereliesaz.geministrator.workflow.sourceRateLimit(id)

    /**
     * The free gateways a first hive offers in one tap: keyless, able to write text, best limits first,
     * at most three. (The Keeper's room lists the rest.)
     */
    fun firstRunFreeEntries(): List<ProviderCatalogEntry> =
        builtInEntries
            .filter { it.keyOptional && it.id !in IMAGE_ONLY_IDS }
            .sortedBy { freeReliabilityRank(it.id) }
            .take(3)

    /**
     * Every Source that is free and needs neither a key nor an account: on by default. The built-in keyless ones, and, where this
     * device has a browser view, Google AI Mode and the guest chats.
     */
    val freeKeylessEntries: List<ProviderCatalogEntry>
        get() = builtInEntries.filter { it.keyOptional } + browserEntries() + guestEntries()

    /** The providers built into Aive. */
    val builtInEntries: List<ProviderCatalogEntry> = listOf(
        ProviderCatalogEntry(
            id = AI_HORDE_ID,
            displayName = "AI Horde Images",
            apiKeyUrl = "https://aihorde.net/",
            credentialLabel = "AI Horde key (optional)",
            credentialLabelRes = Res.string.catalog_ai_horde_id_credential,
            description = "Community-hosted text-to-image generation. Anonymous requests need no key, have lowest queue priority, and are shared with volunteer workers. No guaranteed editing or transparency.",
            descriptionRes = Res.string.catalog_ai_horde_id_description,
            keyOptional = true,
        ),
        ProviderCatalogEntry(
            id = FAL_ID,
            displayName = "fal Images",
            apiKeyUrl = "https://fal.ai/dashboard/keys",
            credentialLabel = "fal API key",
            credentialLabelRes = Res.string.catalog_fal_id_credential,
            description = "Hosted FLUX image generation. Requires an API key; usage can incur charges. The Schnell model does not promise image editing or transparency.",
            descriptionRes = Res.string.catalog_fal_id_description,
        ),
        ProviderCatalogEntry(
            id = OPENAI_ID,
            displayName = "OpenAI / Codex",
            apiKeyUrl = "https://platform.openai.com/api-keys",
            credentialLabel = "OpenAI API key",
            credentialLabelRes = Res.string.catalog_openai_id_credential,
            description = "OpenAI's GPT models. Needs an API key.",
            descriptionRes = Res.string.catalog_openai_id_description,
        ),
        ProviderCatalogEntry(
            id = ANTHROPIC_ID,
            displayName = "Claude",
            apiKeyUrl = "https://platform.claude.com/settings/keys",
            credentialLabel = "Anthropic API key",
            credentialLabelRes = Res.string.catalog_anthropic_id_credential,
            description = "Anthropic's Claude models. Needs an API key.",
            descriptionRes = Res.string.catalog_anthropic_id_description,
        ),
        ProviderCatalogEntry(
            id = GEMINI_ID,
            displayName = "Gemini",
            apiKeyUrl = "https://aistudio.google.com/apikey",
            credentialLabel = "Gemini API key",
            credentialLabelRes = Res.string.catalog_gemini_id_credential,
            description = "Google's Gemini models. Needs an API key. On Android you can also use the Gemini app if it is installed.",
            descriptionRes = Res.string.catalog_gemini_id_description,
        ),
        ProviderCatalogEntry(
            id = XAI_ID,
            displayName = "Grok",
            apiKeyUrl = "https://console.x.ai/team/default/api-keys",
            credentialLabel = "xAI API key",
            credentialLabelRes = Res.string.catalog_xai_id_credential,
            description = "xAI's Grok models. Needs an API key.",
            descriptionRes = Res.string.catalog_xai_id_description,
        ),
        ProviderCatalogEntry(
            id = DEEPSEEK_ID,
            displayName = "DeepSeek",
            apiKeyUrl = "https://platform.deepseek.com/api_keys",
            credentialLabel = "DeepSeek API key",
            credentialLabelRes = Res.string.catalog_deepseek_id_credential,
            description = "DeepSeek's reasoning and coding models. Needs an API key.",
            descriptionRes = Res.string.catalog_deepseek_id_description,
        ),
        ProviderCatalogEntry(
            id = GROQ_ID,
            displayName = "Groq",
            apiKeyUrl = "https://console.groq.com/keys",
            credentialLabel = "Groq API key",
            credentialLabelRes = Res.string.catalog_groq_id_credential,
            description = "Fast hosted models from Groq. Needs an API key.",
            descriptionRes = Res.string.catalog_groq_id_description,
        ),
        ProviderCatalogEntry(
            id = CEREBRAS_ID,
            displayName = "Cerebras",
            apiKeyUrl = "https://cloud.cerebras.ai/",
            credentialLabel = "Cerebras API key",
            credentialLabelRes = Res.string.catalog_cerebras_id_credential,
            description = "Fast hosted open models from Cerebras. Needs an API key.",
            descriptionRes = Res.string.catalog_cerebras_id_description,
        ),
        ProviderCatalogEntry(
            id = MISTRAL_ID,
            displayName = "Mistral",
            apiKeyUrl = "https://console.mistral.ai/api-keys",
            credentialLabel = "Mistral API key",
            credentialLabelRes = Res.string.catalog_mistral_id_credential,
            description = "Mistral's models. Needs an API key.",
            descriptionRes = Res.string.catalog_mistral_id_description,
        ),
        ProviderCatalogEntry(
            id = POLLINATIONS_ID,
            displayName = "Pollinations",
            apiKeyUrl = "https://enter.pollinations.ai/",
            credentialLabel = "Pollinations secret key",
            credentialLabelRes = Res.string.catalog_pollinations_id_credential,
            description = "Hosted multimodal models. Requires a scoped user-authorized key. Account sign-in is available when Aive's public Pollinations App Key is configured. The approved expiry and spending budget are enforced by Pollinations.",
            descriptionRes = Res.string.catalog_pollinations_id_description,
        ),
        ProviderCatalogEntry(
            id = HUGGING_FACE_ID,
            displayName = "Hugging Face Inference",
            apiKeyUrl = "https://huggingface.co/settings/tokens",
            credentialLabel = "Hugging Face token",
            credentialLabelRes = Res.string.catalog_hugging_face_id_credential,
            description = "Hosted open models through Hugging Face. Needs an access token.",
            descriptionRes = Res.string.catalog_hugging_face_id_description,
        ),
        ProviderCatalogEntry(
            id = OPENROUTER_ID,
            displayName = "OpenRouter",
            apiKeyUrl = "https://openrouter.ai/settings/keys",
            credentialLabel = "OpenRouter API key",
            credentialLabelRes = Res.string.catalog_openrouter_id_credential,
            description = "One account for hundreds of models from many sources. Needs an API key.",
            descriptionRes = Res.string.catalog_openrouter_id_description,
        ),
        ProviderCatalogEntry(
            id = TOGETHER_ID,
            displayName = "Together AI",
            apiKeyUrl = "https://api.together.ai/settings/api-keys",
            credentialLabel = "Together API key",
            credentialLabelRes = Res.string.catalog_together_id_credential,
            description = "Hosted open models from Together AI. Needs an API key.",
            descriptionRes = Res.string.catalog_together_id_description,
        ),
        ProviderCatalogEntry(
            id = FIREWORKS_ID,
            displayName = "Fireworks AI",
            apiKeyUrl = "https://app.fireworks.ai/settings/users/api-keys",
            credentialLabel = "Fireworks API key",
            credentialLabelRes = Res.string.catalog_fireworks_id_credential,
            description = "Hosted reasoning and coding models from Fireworks. Needs an API key.",
            descriptionRes = Res.string.catalog_fireworks_id_description,
        ),
        ProviderCatalogEntry(
            id = PERPLEXITY_ID,
            displayName = "Perplexity",
            apiKeyUrl = "https://www.perplexity.ai/account/api/keys",
            credentialLabel = "Perplexity API key",
            credentialLabelRes = Res.string.catalog_perplexity_id_credential,
            description = "Perplexity's Sonar models. Needs an API key.",
            descriptionRes = Res.string.catalog_perplexity_id_description,
        ),
        ProviderCatalogEntry(
            id = COHERE_ID,
            displayName = "Cohere",
            apiKeyUrl = "https://dashboard.cohere.com/api-keys",
            credentialLabel = "Cohere API key",
            credentialLabelRes = Res.string.catalog_cohere_id_credential,
            description = "Cohere's Command models. Needs an API key.",
            descriptionRes = Res.string.catalog_cohere_id_description,
        ),
        ProviderCatalogEntry(
            id = NVIDIA_ID,
            displayName = "NVIDIA NIM",
            apiKeyUrl = "https://build.nvidia.com/settings/api-keys",
            credentialLabel = "NVIDIA API key",
            credentialLabelRes = Res.string.catalog_nvidia_id_credential,
            description = "Models hosted by NVIDIA. Needs an API key.",
            descriptionRes = Res.string.catalog_nvidia_id_description,
        ),
        ProviderCatalogEntry(
            id = SAMBANOVA_ID,
            displayName = "SambaNova",
            apiKeyUrl = "https://cloud.sambanova.ai/apis",
            credentialLabel = "SambaNova API key",
            credentialLabelRes = Res.string.catalog_sambanova_id_credential,
            description = "Models hosted by SambaNova. Needs an API key.",
            descriptionRes = Res.string.catalog_sambanova_id_description,
        ),
        ProviderCatalogEntry(
            id = LIQUID_ID,
            displayName = "Liquid AI",
            apiKeyUrl = "https://console.liquid.ai/dashboard/api-keys",
            credentialLabel = "Liquid API key",
            credentialLabelRes = Res.string.catalog_liquid_id_credential,
            description = "Liquid's LFM3 models, small and cheap. Needs an API key. Standard endpoints may keep prompts and train on them, so keep confidential data out.",
            descriptionRes = Res.string.catalog_liquid_id_description,
        ),
        ProviderCatalogEntry(
            id = OLLAMA_CLOUD_ID,
            displayName = "Ollama Cloud",
            apiKeyUrl = "https://ollama.com/settings/keys",
            credentialLabel = "Ollama API key",
            credentialLabelRes = Res.string.catalog_ollama_cloud_id_credential,
            description = "Large open models (DeepSeek, Kimi, GLM, gpt-oss) hosted by Ollama. Needs an API key. A free plan has starter usage with limits; from 2026-11-09 gemma4:31b, gpt-oss:120b, gpt-oss:20b, nemotron-3-super and nemotron-3-ultra need credits added to the account.",
            descriptionRes = Res.string.catalog_ollama_cloud_id_description,
        ),
        ProviderCatalogEntry(
            id = ZAI_ID,
            displayName = "Z.ai",
            apiKeyUrl = "https://z.ai/manage-apikey/apikey-list",
            credentialLabel = "Z.ai API key",
            credentialLabelRes = Res.string.catalog_zai_id_credential,
            description = "GLM models. Needs an API key. GLM-4.7-Flash is free, one request at a time.",
            descriptionRes = Res.string.catalog_zai_id_description,
        ),
        ProviderCatalogEntry(
            id = META_ID,
            displayName = "Meta Muse",
            apiKeyUrl = "https://dev.meta.ai",
            credentialLabel = "Meta Model API key",
            credentialLabelRes = Res.string.catalog_meta_id_credential,
            description = "Meta's Muse models (Muse Spark; the default is muse-spark-1.3) over the Meta Model API. Needs an API key from the Model API dashboard, and bills every " +
                "call by the token. Availability varies by country (the United States at its public preview). A Muse Code subscription is used through Evolve › Local agents instead, with no per-call charge.",
            descriptionRes = Res.string.catalog_meta_id_description,
        ),
        ProviderCatalogEntry(
            id = CLOUDFLARE_ID,
            displayName = "Cloudflare Workers AI",
            apiKeyUrl = "https://dash.cloudflare.com/profile/api-tokens",
            credentialLabel = "Cloudflare account ID and API token (ACCOUNT_ID:API_TOKEN)",
            credentialLabelRes = Res.string.catalog_cloudflare_id_credential,
            description = "Open models run by Cloudflare. Needs your account ID (on the Cloudflare dashboard home) and a Workers AI " +
                "API token, joined by a colon. Free up to 10,000 neurons a day (Cloudflare's usage unit).",
            descriptionRes = Res.string.catalog_cloudflare_id_description,
        ),
        ProviderCatalogEntry(
            id = KILO_ID,
            displayName = "Kilo Gateway",
            apiKeyUrl = "https://app.kilo.ai/profile",
            credentialLabel = "Kilo API key (optional)",
            credentialLabelRes = Res.string.catalog_kilo_id_credential,
            description = "Free models. No key needed. Limited to 200 requests an hour per IP address. Free routing may use " +
                "sources that log prompts, so keep confidential data out.",
            descriptionRes = Res.string.catalog_kilo_id_description,
            keyOptional = true,
        ),
        ProviderCatalogEntry(
            id = LLM7_ID,
            displayName = "LLM7",
            apiKeyUrl = "https://token.llm7.io/",
            credentialLabel = "LLM7 token (optional)",
            credentialLabelRes = Res.string.catalog_llm7_id_credential,
            description = "Free models. No key needed, but the limits are tight; a free token raises them.",
            descriptionRes = Res.string.catalog_llm7_id_description,
            keyOptional = true,
        ),
        ProviderCatalogEntry(
            id = OVHCLOUD_ID,
            displayName = "OVHcloud AI Endpoints",
            apiKeyUrl = "https://www.ovhcloud.com/en/public-cloud/ai-endpoints/",
            credentialLabel = "OVHcloud AI token (optional)",
            credentialLabelRes = Res.string.catalog_ovhcloud_id_credential,
            description = "Qwen, Llama, Mistral and gpt-oss models. No key needed, but limited to 2 requests a minute per IP address.",
            descriptionRes = Res.string.catalog_ovhcloud_id_description,
            keyOptional = true,
        ),
        ProviderCatalogEntry(
            id = BLOCKRUN_ID,
            displayName = "BlockRun",
            apiKeyUrl = "https://blockrun.ai/",
            credentialLabel = "BlockRun key (optional)",
            credentialLabelRes = Res.string.catalog_blockrun_id_credential,
            description = "Free Nvidia, Poolside and Cohere models with long context. No key needed, limited per IP address with no number stated. " +
                "It may answer with a different model than the one named, and says nothing about logging, so keep confidential data out. " +
                "Desktop and Android only.",
            descriptionRes = Res.string.catalog_blockrun_id_description,
            keyOptional = true,
        ),
    )

    /**
     * Built-in providers, then the language models installed from the Azphalt store, which come last
     * so that planning, which takes the first linked provider, prefers a built-in one, then the
     * remote A2A agents connected by Agent Card (docs/A2A.md), which are never chosen automatically.
     */
    val entries: List<ProviderCatalogEntry>
        get() = builtInEntries + StoreLlmProviders.all().map(::storeEntry) + InstalledLocalLlms.all().map(::localEntry) + com.hereliesaz.geministrator.providers.MyEndpoints.all().map(::endpointEntry) + A2aAgentConnections.all().map(::a2aEntry) + browserEntries() + webSessionEntries() + guestEntries() + antigravityEntry()

    /** True for a remote A2A agent's id ([A2aAgentConnection.providerId]). */
    fun isA2aAgent(id: String): Boolean = id.startsWith(A2aAgentConnection.PROVIDER_ID_PREFIX)

    fun entry(id: String): ProviderCatalogEntry? =
        entries.firstOrNull { it.id == id } ?: CliAgentSpecs.byId(id)?.let(::cliEntry) ?: if (id == EXTERNAL_SESSION_ID) externalSessionEntry() else null

    /** The id of the Source that hands a role's steps to a program you allowed to work in that role (`hostbridge/ExternalSessionAgentProvider`). */
    const val EXTERNAL_SESSION_ID = "external-session"

    /**
     * Another program (Claude Code, Codex, Gemini or the like) that joined The Aive as this role. Not a Source you connect with a key, so it is not
     * in [entries]; it is named here so a role's Source list says what it is instead of its id.
     */
    private fun externalSessionEntry() = ProviderCatalogEntry(
        id = EXTERNAL_SESSION_ID,
        displayName = "A program you let join (Claude Code, Codex, Gemini...)",
        apiKeyUrl = "",
        credentialLabel = "",
        description = "Hands this role's steps to a program on your computer, or another one you allowed, that joined The Aive as this role. " +
            "You approve the plan first, and what it sends back is untrusted text that is checked like any other result. " +
            "It never touches your files or runs commands for The Aive. Used only by roles that prefer it.",
        descriptionRes = Res.string.catalog_external_session_description,
        keyOptional = true,
    )

    /** True for a vendor CLI the app drives on this computer ([CliAgentSpecs]). */
    fun isCliAgent(id: String): Boolean = CliAgentSpecs.byId(id) != null

    /**
     * Gemini in Google Search, through a browser view on this device: no key, no login. Only where the platform provides the view;
     * on by default with the other free keyless Sources (docs/Keepers-Room.md).
     */
    private fun browserEntries(): List<ProviderCatalogEntry> =
        if (!googleAiModeAvailable) emptyList() else listOf(
            ProviderCatalogEntry(
                id = GOOGLE_AI_MODE_ID,
                displayName = "Google AI Mode",
                apiKeyUrl = "https://www.google.com/search?udm=50",
                credentialLabel = "",
                description = "Gemini in Google Search, asked through a hidden browser on this device. No key and no login. " +
                    "It answers one question at a time: no instructions, no tools, no structured output, so it suits a role that " +
                    "researches or explains, not one that must return a form. Google sees the question and this device's address, " +
                    "and may ask for a human check.",
                descriptionRes = Res.string.catalog_google_ai_mode_id_description,
                keyOptional = true,
            ),
        )

    /**
     * Each [WebVendor] as the keeper's own signed-in web account: the way the unofficial desktop and phone apps for them work.
     * Aive signs in to the site once (in a browser window the keeper types their password into; Aive never sees it), keeps the session in
     * the device's secure store, and talks to the site's own chat service the way its web page does, falling back to a page it drives
     * unseen. Only where the platform can keep a session, never connected by default.
     */
    private fun webSessionEntries(): List<ProviderCatalogEntry> =
        if (!webSessionsAvailable) emptyList() else WebVendor.entries.map {
            webEntry(it.providerId, it.displayName + " (your account)", it.cookieUrls.first(), it.who)
        }

    /** Each [GUEST_CHATS] site with no account: free, on the site's own terms. Only where the platform has a page to drive. */
    private fun guestEntries(): List<ProviderCatalogEntry> =
        if (!webSessionsAvailable) emptyList() else GUEST_CHATS.map { (id, vendor) ->
            ProviderCatalogEntry(
                id = id,
                displayName = vendor.displayName + " (guest)",
                apiKeyUrl = vendor.cookieUrls.first(),
                credentialLabel = "",
                description = "${vendor.who} on its website as a visitor: no key and no account. It answers one question at a time: no tools, " +
                    "no structured output, and the site caps how much a visitor may ask. The site may ask for a check or a sign-in instead.",
                descriptionRes = Res.string.catalog_guest_description,
                descriptionArgs = listOf(vendor.who),
                keyOptional = true,
            )
        }

    /** Never connected by default: the keeper adds it, and it spends the Gemini key's quota. */
    private fun antigravityEntry() = ProviderCatalogEntry(
        id = ANTIGRAVITY_AGENT_ID,
        displayName = "Antigravity agent (your Gemini key)",
        apiKeyUrl = "https://aistudio.google.com/apikey",
        credentialLabel = "",
        description = "Google's Antigravity agent working in a cloud sandbox of its own, on your Gemini API key: connect it here after adding " +
            "that key. Google offers a free allowance while it is in preview; a key with billing turned on may be charged.",
        descriptionRes = Res.string.catalog_antigravity_agent_description,
        keyOptional = true,
    )

    private fun webEntry(id: String, name: String, site: String, who: String) = ProviderCatalogEntry(
        id = id,
        displayName = name,
        apiKeyUrl = site,
        credentialLabel = "",
        description = "$who, through your own signed-in account on its website, so it uses your subscription and nothing is billed per call. " +
            "Sign in once; the session is kept in this device's secure store and can be signed out at any time. It answers like the chat page does: " +
            "no tools, no structured output, and its usage is limited by your plan. This is not an official API: the site may change, ask for a " +
            "check, or object to automated use of an account. Once signed in, it takes the place of the same company's API key for every step " +
            "it can do; the key stays as the fallback.",
        descriptionRes = Res.string.catalog_web_description,
        descriptionArgs = listOf(who),
        keyOptional = true,
    )

    private fun cliEntry(spec: CliAgentSpec) = ProviderCatalogEntry(
        id = spec.id,
        displayName = spec.displayName + " (CLI)",
        apiKeyUrl = "",
        credentialLabel = "",
        description = "The ${spec.displayName} command-line tool, run headless on this device under its own sign-in. Used only by roles that prefer it.",
        descriptionRes = Res.string.catalog_cli_description,
        descriptionArgs = listOf(spec.displayName),
        keyOptional = true,
    )

    private fun a2aEntry(agent: A2aAgentConnection) = ProviderCatalogEntry(
        id = agent.providerId,
        displayName = agent.name,
        apiKeyUrl = agent.cardUrl,
        credentialLabel = "Bearer token (optional)",
        credentialLabelRes = Res.string.catalog_a2a_credential,
        description = "A remote agent spoken to over A2A (Agent Card ${agent.cardUrl}). It receives the task, " +
            "its role instructions and approved context. Used only by roles that prefer it.",
        descriptionRes = Res.string.catalog_a2a_description,
        descriptionArgs = listOf(agent.cardUrl),
        keyOptional = true,
    )

    private fun localEntry(model: InstalledLocalLlm) = ProviderCatalogEntry(
        id = model.providerId,
        displayName = model.name + " (on this device)",
        apiKeyUrl = "",
        credentialLabel = "",
        description = "Runs on this device, installed from the Store: no key, no network, nothing leaves the device. " +
            "Small and slow next to a hosted model, and it needs about ${(model.profile.minRamMegabytes + 1023) / 1024} GB of free memory while it works. " +
            "Used only by roles that prefer it.",
        descriptionRes = Res.string.catalog_local_model_description,
        descriptionArgs = listOf((model.profile.minRamMegabytes + 1023) / 1024),
        keyOptional = true,
    )

    private fun endpointEntry(endpoint: com.hereliesaz.geministrator.providers.MyEndpoint) = ProviderCatalogEntry(
        id = endpoint.providerId,
        displayName = endpoint.name,
        apiKeyUrl = endpoint.baseUrl,
        credentialLabel = "API key (optional)",
        credentialLabelRes = Res.string.catalog_endpoint_credential,
        description = if (endpoint.local) {
            "Your own model at ${endpoint.baseUrl} (${endpoint.model}), on this computer or your network: nothing is billed per call and nothing leaves your network. Used first when you choose to use your subscriptions first."
        } else {
            "Your own endpoint at ${endpoint.baseUrl} (${endpoint.model}). What it is sent goes to that service, and it may bill you for every call."
        },
        descriptionRes = if (endpoint.local) Res.string.catalog_endpoint_local_description else Res.string.catalog_endpoint_remote_description,
        descriptionArgs = listOf(endpoint.baseUrl, endpoint.model),
        keyOptional = true,
    )

    /** True for an on-device model installed from the store ([InstalledLocalLlm.providerId]). */
    fun isLocalModel(id: String): Boolean = id.startsWith("local:")

    private fun storeEntry(llm: InstalledStoreLlm) = ProviderCatalogEntry(
        id = llm.providerId,
        displayName = llm.name,
        apiKeyUrl = llm.terms?.takeIf(String::isNotBlank) ?: llm.repositoryUrl,
        credentialLabel = llm.keyLabel?.takeIf(String::isNotBlank)
            ?: if (llm.keyOptional) "API key (optional)" else "API key",
        description = listOfNotNull(
            llm.description?.takeIf(String::isNotBlank),
            llm.promptHandling,
            "Installed from the Shop (${llm.packageId} ${llm.version}).",
        ).joinToString(" "),
        keyOptional = llm.keyOptional,
    )
}
